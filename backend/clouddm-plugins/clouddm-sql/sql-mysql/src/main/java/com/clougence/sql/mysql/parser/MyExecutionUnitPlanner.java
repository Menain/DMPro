/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.sql.mysql.parser;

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
import com.clougence.sql.mysql.parser.antlr.MySqlLexer;

/** Groups parser-split SQL without changing or executing the applicant's SQL. */
public final class MyExecutionUnitPlanner {

    private static final Set<SplitQueryType> TRANSACTION_BODY_TYPES = Set.of(
        SplitQueryType.INSERT, SplitQueryType.UPDATE, SplitQueryType.DELETE, SplitQueryType.MERGE,
        SplitQueryType.SELECT, SplitQueryType.QUERY_LOCK);
    private static final Set<SplitQueryType> SESSION_TYPES = Set.of(
        SplitQueryType.SESSION_VARIABLE_RW, SplitQueryType.SESSION_SETTING_WRITE,
        SplitQueryType.SYSTEM_SETTING_WRITE, SplitQueryType.SWITCH_CATALOG,
        SplitQueryType.SWITCH_SCHEMA, SplitQueryType.SWITCH_USER, SplitQueryType.SWITCH_ROLE,
        SplitQueryType.SESSION_LOCK);
    private static final Set<SplitQueryType> PROCEDURAL_TYPES = Set.of(
        SplitQueryType.BLOCK, SplitQueryType.PROGRAM_CONTROL, SplitQueryType.CREATE_PROG_OBJ,
        SplitQueryType.ALTER_PROG_OBJ, SplitQueryType.DROP_PROG_OBJ, SplitQueryType.CALL_PROG_OBJ,
        SplitQueryType.CREATE_TRIGGER, SplitQueryType.ALTER_TRIGGER, SplitQueryType.CREATE_EVENT,
        SplitQueryType.ALTER_EVENT);

    private final MyDslProvider provider;

    public MyExecutionUnitPlanner(MyDslProvider provider) {
        this.provider = provider;
    }

    public SqlExecutionUnitPlan plan(List<SplitScript> scripts) {
        List<SqlExecutionUnit> units = new ArrayList<>();
        SqlExecutionUnit transaction = null;
        int order = 0;
        for (SplitScript script : scripts) {
            order++;
            List<Integer> tokens = tokenTypes(script, order);
            String control = transactionControl(tokens, script, order);
            // 已开启的事务单元内，语句由 Worker 在同一连接上顺序执行，读取会话状态是确定的。
            validateStatement(script, tokens, control, order, transaction != null);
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
                if (control == null && !TRANSACTION_BODY_TYPES.containsAll(script.getType())) {
                    throw rejection("TRANSACTION_NON_DML", script, order);
                }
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

    private List<Integer> tokenTypes(SplitScript script, int order) {
        Lexer lexer = this.provider.createLexer(CharStreams.fromString(script.getScript()));
        List<Integer> tokens = new ArrayList<>();
        for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
            if (token.getChannel() == MySqlLexer.ERRORCHANNEL) {
                throw rejection("UNKNOWN_STATEMENT", script, order);
            }
            if (token.getChannel() == Token.DEFAULT_CHANNEL) {
                tokens.add(token.getType());
            }
        }
        if (!tokens.isEmpty() && tokens.get(tokens.size() - 1) == MySqlLexer.SEMI) {
            tokens.remove(tokens.size() - 1);
        }
        if (tokens.isEmpty() || tokens.contains(MySqlLexer.SEMI)) {
            throw rejection("UNKNOWN_STATEMENT", script, order);
        }
        return tokens;
    }

    private String transactionControl(List<Integer> tokens, SplitScript script, int order) {
        int first = tokens.get(0);
        if (first == MySqlLexer.BEGIN) {
            if (tokens.equals(List.of(MySqlLexer.BEGIN)) || tokens.equals(List.of(MySqlLexer.BEGIN, MySqlLexer.WORK))) {
                return "BEGIN";
            }
            throw rejection("PROCEDURAL_STATEMENT", script, order);
        }
        if (first == MySqlLexer.START) {
            if (tokens.equals(List.of(MySqlLexer.START, MySqlLexer.TRANSACTION))) {
                return "BEGIN";
            }
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        if (first == MySqlLexer.COMMIT || first == MySqlLexer.ROLLBACK) {
            if (tokens.size() == 1 || tokens.equals(List.of(first, MySqlLexer.WORK))) {
                if (first == MySqlLexer.COMMIT) {
                    return "COMMIT";
                }
                return "ROLLBACK";
            }
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        if (first == MySqlLexer.SAVEPOINT || first == MySqlLexer.RELEASE || first == MySqlLexer.XA) {
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
        return null;
    }

    private void validateStatement(SplitScript script, List<Integer> tokens, String control, int order,
                                   boolean insideTransaction) {
        Set<SplitQueryType> types = script.getType();
        if (types == null || types.isEmpty() || types.contains(SplitQueryType.UNKNOWN)) {
            throw rejection("UNKNOWN_STATEMENT", script, order);
        }
        if (types.stream().anyMatch(PROCEDURAL_TYPES::contains)) {
            throw rejection("PROCEDURAL_STATEMENT", script, order);
        }
        if (types.stream().anyMatch(SESSION_TYPES::contains) || tokens.contains(MySqlLexer.SQL_CALC_FOUND_ROWS)
            || tokens.contains(MySqlLexer.LOCAL_ID) || tokens.contains(MySqlLexer.GLOBAL_ID)
            || tokens.get(0) == MySqlLexer.SET || tokens.get(0) == MySqlLexer.USE || tokens.get(0) == MySqlLexer.LOCK
            || tokens.get(0) == MySqlLexer.UNLOCK
            || (tokens.get(0) == MySqlLexer.CREATE || tokens.get(0) == MySqlLexer.DROP)
                && tokens.size() > 1 && tokens.get(1) == MySqlLexer.TEMPORARY) {
            throw rejection("SESSION_DEPENDENCY", script, order);
        }
        // 会话函数读的是同一连接上刚执行语句的副作用：事务单元内 BEGIN..COMMIT 与语句共享一个会话，
        // 其取值确定可复现；独立语句单元则可能在重试时换到新会话，值会变成 0/NULL，必须拒绝。
        if (!insideTransaction && hasSessionFunction(tokens)) {
            throw rejection("SESSION_DEPENDENCY", script, order);
        }
        if (control == null && types.contains(SplitQueryType.TRANSACTION)) {
            throw rejection("UNSUPPORTED_TRANSACTION_CONTROL", script, order);
        }
    }

    private static boolean hasSessionFunction(List<Integer> tokens) {
        for (int i = 0; i + 1 < tokens.size(); i++) {
            if (tokens.get(i + 1) == MySqlLexer.LR_BRACKET && switch (tokens.get(i)) {
                case MySqlLexer.LAST_INSERT_ID, MySqlLexer.FOUND_ROWS, MySqlLexer.ROW_COUNT,
                        MySqlLexer.CONNECTION_ID, MySqlLexer.GET_LOCK, MySqlLexer.RELEASE_LOCK -> true;
                default -> false;
            }) {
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
