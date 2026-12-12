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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.StringReader;
import java.util.List;

import org.junit.Test;

import com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.sql.postgres.PgSqlEngineSpi;

/** PG-specific execution unit boundaries: transactional DDL, forbidden-in-transaction commands. */
public class PgExecutionUnitPlannerTest {

    @Test
    public void separatesStatementsAndCompleteTransactions() {
        SqlExecutionUnitPlan plan = executionPlan("UPDATE a SET n=1; BEGIN; UPDATE b SET n=2; DELETE FROM c; COMMIT; "
            + "DELETE FROM d; START TRANSACTION; INSERT INTO e VALUES (1); ROLLBACK;");
        assertEquals(2, plan.getModelVersion().intValue());
        assertEquals(List.of("STATEMENT", "TRANSACTION", "STATEMENT", "TRANSACTION"),
            plan.getUnits().stream().map(unit -> unit.getKind()).toList());
        assertEquals(List.of(1, 2, 3, 4), plan.getUnits().stream().map(unit -> unit.getUnitOrder()).toList());
        assertEquals(4, plan.getUnits().get(1).getStatements().size());
        assertEquals("BEGIN", plan.getUnits().get(1).getStatements().get(0).getControl());
        assertEquals("COMMIT", plan.getUnits().get(1).getStatements().get(3).getControl());
        assertEquals("ROLLBACK", plan.getUnits().get(3).getStatements().get(2).getControl());
        assertEquals(9, plan.getUnits().get(3).getStatements().get(2).getStatementOrder());
    }

    @Test
    public void acceptsTransactionModesAndEndAliases() {
        for (String sql : List.of("BEGIN WORK; UPDATE t SET n=1; END;",
            "START TRANSACTION ISOLATION LEVEL REPEATABLE READ; UPDATE t SET n=1; ABORT;",
            "BEGIN TRANSACTION READ WRITE; UPDATE t SET n=1; COMMIT WORK;")) {
            SqlExecutionUnitPlan plan = executionPlan(sql);
            assertEquals(sql, 1, plan.getUnits().size());
            assertEquals(sql, "TRANSACTION", plan.getUnits().get(0).getKind());
        }
    }

    @Test
    public void groupsDdlInsideTransactionsBecausePgDdlIsTransactional() {
        SqlExecutionUnitPlan plan = executionPlan(
            "BEGIN; ALTER TABLE t ADD COLUMN c INT; CREATE INDEX i ON t(c); INSERT INTO t VALUES (1); COMMIT;");
        assertEquals(1, plan.getUnits().size());
        assertEquals("TRANSACTION", plan.getUnits().get(0).getKind());
        assertEquals(5, plan.getUnits().get(0).getStatements().size());
    }

    @Test
    public void rejectsBrokenTransactionBoundaries() {
        assertEquals("NESTED_TRANSACTION", rejected("BEGIN; UPDATE t SET n=1; START TRANSACTION; COMMIT;").getReason());
        SqlExecutionPlanException unclosed = rejected("UPDATE t SET n=0;\nBEGIN; UPDATE t SET n=1;");
        assertEquals("UNCLOSED_TRANSACTION", unclosed.getReason());
        assertEquals(2, unclosed.getStatementOrder());
        assertTrue(unclosed.getLine() >= 2);
        assertEquals("ORPHAN_TRANSACTION_END", rejected("COMMIT;").getReason());
        assertEquals("ORPHAN_TRANSACTION_END", rejected("ROLLBACK;").getReason());
    }

    @Test
    public void rejectsExtendedTransactionControl() {
        for (String sql : List.of("BEGIN; COMMIT AND CHAIN;", "BEGIN; ROLLBACK TO SAVEPOINT point1;",
            "SAVEPOINT point1;", "RELEASE SAVEPOINT point1;", "PREPARE TRANSACTION 'tx1';")) {
            assertTrue(sql, rejected(sql) != null);
        }
    }

    @Test
    public void rejectsSessionDependentStatementsStandalone() {
        for (String sql : List.of("SET search_path TO app;", "RESET search_path;", "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;",
            "LISTEN channel1;", "NOTIFY channel1;", "PREPARE p AS SELECT 1;", "EXECUTE p;", "DEALLOCATE p;",
            "COPY t FROM '/tmp/data.csv';", "LOCK TABLE t IN ACCESS EXCLUSIVE MODE;", "SELECT lastval();",
            "SELECT currval('s');")) {
            assertEquals(sql, "SESSION_DEPENDENCY", rejected(sql).getReason());
        }
    }

    @Test
    public void allowsSessionScopedStatementsInsideSelfContainedTransaction() {
        // Inside BEGIN..COMMIT the worker keeps one session, so lastval()/LOCK are deterministic.
        SqlExecutionUnitPlan plan = executionPlan(
            "BEGIN; INSERT INTO t(id) VALUES (1); SELECT lastval(); LOCK TABLE u IN SHARE MODE; COMMIT;");
        assertEquals(1, plan.getUnits().size());
        assertEquals(5, plan.getUnits().get(0).getStatements().size());
    }

    @Test
    public void rejectsCommandsThatCannotRunInsideTransactionBlock() {
        for (String sql : List.of("BEGIN; VACUUM t; COMMIT;", "BEGIN; CREATE INDEX CONCURRENTLY i ON t(c); COMMIT;",
            "BEGIN; CREATE DATABASE d; COMMIT;", "BEGIN; DROP DATABASE d; COMMIT;",
            "BEGIN; ALTER DATABASE d SET TABLESPACE ts; COMMIT;", "BEGIN; DROP TABLESPACE ts; COMMIT;")) {
            assertEquals(sql, "TRANSACTION_UNSUPPORTED_STATEMENT", rejected(sql).getReason());
        }
        // The same commands are fine as standalone units.
        assertEquals(2, executionPlan("VACUUM t; CREATE INDEX CONCURRENTLY i ON t(c);").getUnits().size());
    }

    @Test
    public void rejectsProceduralStatements() {
        assertEquals("PROCEDURAL_STATEMENT", rejected("CREATE FUNCTION f() RETURNS int AS $$ SELECT 1 $$ LANGUAGE sql;")
            .getReason());
        assertEquals("PROCEDURAL_STATEMENT", rejected("DO $$ BEGIN PERFORM 1; END $$;").getReason());
    }

    @Test
    public void doesNotTreatStringsOrCommentsAsBoundaries() {
        SqlExecutionUnitPlan plan = executionPlan("/* BEGIN; */ INSERT INTO t(v) VALUES ('COMMIT; BEGIN');\n"
            + "-- ROLLBACK;\nUPDATE t SET v='START TRANSACTION' WHERE id=1;");
        assertEquals(2, plan.getUnits().size());
        assertTrue(plan.getUnits().stream().allMatch(unit -> "STATEMENT".equals(unit.getKind())));
        assertTrue(plan.getUnits().get(0).getStatements().get(0).getSql().contains("'COMMIT; BEGIN'"));
    }

    @Test
    public void engineExposesExecutionUnitPlanning() {
        SplitAnalysisSpi spi = new PgSqlEngineSpi(null).splitAnalysisSpi(SqlParserParameters.empty());
        assertTrue(spi.supportsExecutionUnits());
        SqlExecutionUnitPlan plan = executionPlan("CREATE TABLE t (id INT); INSERT INTO t VALUES (1);");
        assertEquals(2, plan.getUnits().size());
    }

    private static SqlExecutionUnitPlan executionPlan(String sql) {
        SplitAnalysisSpi spi = new PgSqlEngineSpi(null).splitAnalysisSpi(SqlParserParameters.empty());
        try (StringReader reader = new StringReader(sql); var scripts = spi.splitScriptStream(reader, List.of(), 1, 0)) {
            return spi.planExecutionUnits(scripts.toList());
        }
    }

    private static SqlExecutionPlanException rejected(String sql) {
        try {
            executionPlan(sql);
        } catch (SqlExecutionPlanException e) {
            return e;
        }
        throw new AssertionError("expected SQLExecutionPlanException for: " + sql);
    }
}