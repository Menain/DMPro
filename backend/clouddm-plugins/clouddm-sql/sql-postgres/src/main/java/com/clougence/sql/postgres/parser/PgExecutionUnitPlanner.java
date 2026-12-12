/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.sql.postgres.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Lexer;
import org.antlr.v4.runtime.Token;

import com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionStatement;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.sql.postgres.parser.antlr.PgSqlLexer;

/**
 * Groups parser-split PostgreSQL SQL into execution units without changing the applicant's SQL.
 *
 * <p>PG differs from MySQL in two material ways: explicit transactions may contain DDL (DDL is
 * transactional), so the transaction body is not restricted to DML; and a handful of commands
 * (VACUUM, CONCURRENTLY variants, CREATE/DROP DATABASE|TABLESPACE) are forbidden inside a
 * transaction block. Session-dependent statements are rejected for the same reason as MySQL:
 * each standalone unit may be retried on a fresh connection, so SET/COPY/LISTEN or lastval()/
 * currval() cannot be replayed deterministically.</p>
 */
public final class PgExecutionUnitPlanner {

    private static final Set<SplitQueryType> PROCEDURAL_TYPES = Set.of(
        SplitQueryType.BLOCK, SplitQueryType.PROGRAM_CONTROL, SplitQueryType.CREATE_PROG_OBJ,
        SplitQueryType.ALTER_PROG_OBJ, SplitQueryType.DROP_PROG_OBJ, SplitQueryType.RENAME_PROG_OBJ,
        SplitQueryType.COMMENT_PROG_OBJ, SplitQueryType.CALL_PROG_OBJ, SplitQueryType.ADMIN_PROG_OBJ,
        SplitQueryType.CREATE_TRIGGER, SplitQueryType.ALTER_TRIGGER, SplitQueryType.DROP_TRIGGER,
        SplitQueryType.RENAME_TRIGGER, SplitQueryType.COMMENT_TRIGGER, SplitQueryType.CREATE_EVENT,
        SplitQueryType.ALTER_EVENT, SplitQueryType.DROP_EVENT, SplitQueryType.RENAME_EVENT,
        SplitQueryType.COMMENT_EVENT);

    private static final Set<SplitQueryType> SESSION_TYPES = Set.of(
        SplitQueryType.SESSION_VARIABLE_RW, SplitQueryType.SESSION_SETTING_WRITE,
        SplitQueryType.SYSTEM_SETTING_WRITE, SplitQueryType.SWITCH_CATALOG,
        SplitQueryType.SWITCH_SCHEMA, SplitQueryType.SWITCH_USER, SplitQueryType.SWITCH_ROLE,
        SplitQueryType.DATA_IMPORT, SplitQueryType.DATA_EXPORT);

    /** Leading keywords that bind a statement to the current session; a unit retry gets a new one. */
    private static final Set<Integer> SESSION_LEADING_TOKENS = Set.of(
        PgSqlLexer.SET, PgSqlLexer.RESET, PgSqlLexer.DISCARD, PgSqlLexer.LISTEN,
        PgSqlLexer.UNLISTEN, PgSqlLexer.NOTIFY, PgSqlLexer.PREPARE, PgSqlLexer.EXECUTE,
        PgSqlLexer.DEALLOCATE, PgSqlLexer.COPY, PgSqlLexer.LOAD);

    /** LOCK TABLE is transaction-scoped; standalone it would bind an arbitrary retry session. */
    private static final Set<Integer> STANDALONE_ONLY_TOKENS = Set.of(PgSqlLexer.LOCK_P);

    /** BEGIN / START TRANSACTION modes accepted verbatim (ISOLATION LEVEL ..., READ WRITE, ...). */
    private static final Set<Integer> TRANSACTION_MODE_TOKENS = Set.of(
        PgSqlLexer.WORK, PgSqlLexer.TRANSACTION, PgSqlLexer.ISOLATION, PgSqlLexer.LEVEL,
        PgSqlLexer.READ, PgSqlLexer.WRITE, PgSqlLexer.ONLY, PgSqlLexer.REPEATABLE,
        PgSqlLexer.COMMITTED, PgSqlLexer.UNCOMMITTED, PgSqlLexer.SERIALIZABLE,
        PgSqlLexer.DEFERRABLE, PgSqlLexer.NOT, PgSqlLexer.COMMA);

    private final PgDslProvider provider;

    public PgExecutionUnitPlanner(PgDslProvider provider) {
        this.provider = provider;
    }

    public SqlExecutionUnitPlan plan(List<SplitScript> scripts) {
        List<SqlExecutionUnit> units = new ArrayList<>();
        SqlExecutionUnit transaction = null;
        int order = 0;
        for (SplitScript script : scripts) {
            order++;
            List<Token> tokens = tokens(script, order);
            List<Integer> types = tokenTypes(tokens);
            String control = transactionControl(types, script, order);
            validateStatement(script, types, tokens, control, order, transaction != null);
            if ("BEGIN".equals(control)) {
                if (transaction != null) {
                    throw rejection("NESTED_TRANSACTION", script, order);
                }
                transaction = unit(units.size() + 1, "TRANSACTION");
            } else if (control != null && transaction == null) {
                throw rejection("ORPHAN_TRANSACTION_END", script, order);
            }

            if (transaction == null) {
                SqlExecutionUnit ordinary = unit(units.size() + 1, "STATEMENT");
                ordinary.getStatements().add(statement(script, order, null));
                units.add(ordinary);
            } else {
                transaction.getStatements().add(statement(script, order, control));
                if ("COMMIT".equals(control) || "ROLLBACK".equals(control)) {
                    units.add(transaction);
                    transaction = null;
                }
            }
        }
        if (transaction != null) {
            SqlExecutionStatement start = transaction.getStatements().get(0);
            throw new SqlExecutionPlanException("UNCLOSED_TRANSACTION", start.getStatementOrder(),
                start.getBodyStartCodeLine(), start.getBodyStartCodeColumn());
        }
        SqlExecutionUnitPlan plan = new SqlExecutionUnitPlan();
        plan.setUnits(units);
        return plan;
    }

    private List<Token> tokens(SplitScript script, int order) {
        Lexer lexer = this.provider.createLexer(CharStreams.fromString(script.getScript()));
        List<Token> tokens = new ArrayList<>();
        for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
            if (token.getChannel() == Token.DEFAULT_CHANNEL) {
                if (token.getType() == PgSqlLexer.ErrorCharacter) {
                    throw rejection("UNKNOWN_STATEMENT", script, order);
                }
                tokens.add(token);
            }
        }
        if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).getType() == PgSqlLexer.SEMI) {
            tokens.remove(tokens.size() - 1);
        }
        if (tokens.isEmpty() || tokens.stream().anyMatch(token -> token.getType() == PgSqlLexer.SEMI)) {
            throw rejection("UNKNOWN_STATEMENT", script, order);
        }
        return tokens;
    }

    private List<Integer> tokenTypes(List<Token> tokens) {
        List<Integer> types = new ArrayList<>(tokens.size());
        for (Token token : tokens) {
            types.add(token.getType());
        }
        return types;
    }

    private String transactionControl(List<Integer> tokens, SplitScript script, int order) {
        int first = tokens.get(0);
        if (first == PgSqlLexer.BEGIN_P) {
            for (int i = 1; i < tokens.size(); i++) {
                if (!TRANSACTION_MODE_TOKENS.contains(tokens.get(i))) {
                    throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
                }
            }
            return "BEGIN";
        }
        if (first == PgSqlLexer.START) {
            if (tokens.size() < 2 || tokens.get(1) != PgSqlLexer.TRANSACTION) {
                throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
            }
            for (int i = 2; i < tokens.size(); i++) {
                if (!TRANSACTION_MODE_TOKENS.contains(tokens.get(i))) {
                    throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
                }
            }
            return "BEGIN";
        }
        if (first == PgSqlLexer.COMMIT || first == PgSqlLexer.END_P
            || first == PgSqlLexer.ROLLBACK || first == PgSqlLexer.ABORT_P) {
            if (tokens.size() == 1
                || (tokens.size() == 2 && (tokens.get(1) == PgSqlLexer.WORK || tokens.get(1) == PgSqlLexer.TRANSACTION))) {
                return first == PgSqlLexer.COMMIT ? "COMMIT" : "ROLLBACK";
            }
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        // SAVEPOINT / RELEASE SAVEPOINT / PREPARE TRANSACTION are not modelled as unit boundaries.
        if (first == PgSqlLexer.SAVEPOINT || first == PgSqlLexer.RELEASE) {
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        return null;
    }

    private void validateStatement(SplitScript script, List<Integer> types, List<Token> tokens, String control,
                                   int order, boolean insideTransaction) {
        Set<SplitQueryType> scriptTypes = script.getType();
        if (scriptTypes == null || scriptTypes.isEmpty() || scriptTypes.contains(SplitQueryType.UNKNOWN)) {
            throw rejection("UNKNOWN_STATEMENT", script, order);
        }
        if (scriptTypes.stream().anyMatch(PROCEDURAL_TYPES::contains)) {
            throw rejection("PROCEDURAL_STATEMENT", script, order);
        }
        if (scriptTypes.stream().anyMatch(SESSION_TYPES::contains)
            || SESSION_LEADING_TOKENS.contains(tokens.get(0).getType())) {
            throw rejection("SESSION_DEPENDENCY", script, order);
        }
        // A standalone unit may be retried on a fresh session; lastval()/currval() or a bare
        // LOCK TABLE would then observe a different state. Inside an explicit transaction the
        // unit keeps one session, and both are transactional there.
        if (!insideTransaction && (hasSessionFunction(tokens) || STANDALONE_ONLY_TOKENS.contains(tokens.get(0).getType()))) {
            throw rejection("SESSION_DEPENDENCY", script, order);
        }
        if (control == null && scriptTypes.contains(SplitQueryType.TRANSACTION)) {
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        if (insideTransaction) {
            if (types.contains(PgSqlLexer.CONCURRENTLY) || tokens.get(0).getType() == PgSqlLexer.VACUUM) {
                throw rejection("TRANSACTION_UNSUPPORTED_STATEMENT", script, order);
            }
            if ((tokens.get(0).getType() == PgSqlLexer.CREATE || tokens.get(0).getType() == PgSqlLexer.ALTER
                || tokens.get(0).getType() == PgSqlLexer.DROP)
                && tokens.size() > 1
                && (tokens.get(1).getType() == PgSqlLexer.DATABASE || tokens.get(1).getType() == PgSqlLexer.TABLESPACE)) {
                throw rejection("TRANSACTION_UNSUPPORTED_STATEMENT", script, order);
            }
        }
    }

    private static boolean hasSessionFunction(List<Token> tokens) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            Token current = tokens.get(i);
            if (current.getType() != PgSqlLexer.Identifier || tokens.get(i + 1).getType() != PgSqlLexer.OPEN_PAREN) {
                continue;
            }
            String text = current.getText();
            if ("lastval".equalsIgnoreCase(text) || "currval".equalsIgnoreCase(text)) {
                return true;
            }
        }
        return false;
    }

    private static SqlExecutionUnit unit(int order, String kind) {
        SqlExecutionUnit unit = new SqlExecutionUnit();
        unit.setUnitOrder(order);
        unit.setKind(kind);
        unit.setStatements(new ArrayList<>());
        return unit;
    }

    private static SqlExecutionStatement statement(SplitScript script, int order, String control) {
        SqlExecutionStatement statement = new SqlExecutionStatement();
        statement.setStatementOrder(order);
        statement.setSql(script.getScript());
        statement.setControl(control);
        statement.setBodyStartCodeLine(script.getBodyStartCodeLine());
        statement.setBodyStartCodeColumn(script.getBodyStartCodeColumn());
        statement.setBodyEndCodeLine(script.getBodyEndCodeLine());
        statement.setBodyEndCodeColumn(script.getBodyEndCodeColumn());
        return statement;
    }

    private static SqlExecutionPlanException rejection(String reason, SplitScript script, int order) {
        return new SqlExecutionPlanException(reason, order, script.getBodyStartCodeLine(), script.getBodyStartCodeColumn());
    }
}