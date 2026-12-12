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
package com.clougence.clouddm.console.web.component.governance;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A database-rejected EXPLAIN proves the statement cannot execute (unknown column/table, syntax
 * error) and the precheck turns it into a FAIL instead of degrading to the table-size route.
 * Everything that is NOT a verdict about the statement text (permissions, timeouts, connection
 * loss) must keep the degradation contract and never block submission.
 */
public class SqlRowEstimatorExecutionBlockingTest {

    @Test
    public void mysqlVerdictsBlock() {
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Unknown column 'nope_col' in 'field list'"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Table 'db.t' doesn't exist"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Unknown database 'nope'"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("You have an error in your SQL syntax; check the manual"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Column 'id' in field list is ambiguous"));
    }

    @Test
    public void postgresVerdictsBlock() {
        assertTrue(SqlRowEstimator.isExecutionBlockingError("column \"nope_col\" of relation \"t\" does not exist"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("relation \"t\" does not exist"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("syntax error at or near \"SET\""));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("column reference \"id\" is ambiguous"));
    }

    @Test
    public void otherDialectVerdictsBlock() {
        assertTrue(SqlRowEstimator.isExecutionBlockingError("ORA-00904: \"NOPE_COL\": invalid identifier"));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Invalid column name 'nope_col'."));
        assertTrue(SqlRowEstimator.isExecutionBlockingError("Incorrect syntax near 'SET'."));
    }

    @Test
    public void nonStatementFailuresKeepDegrading() {
        assertFalse(SqlRowEstimator.isExecutionBlockingError(null));
        assertFalse(SqlRowEstimator.isExecutionBlockingError(""));
        assertFalse(SqlRowEstimator.isExecutionBlockingError("UPDATE command denied to user 'app'@'%' for table 't'"));
        assertFalse(SqlRowEstimator.isExecutionBlockingError("Communications link failure"));
        assertFalse(SqlRowEstimator.isExecutionBlockingError("Lock wait timeout exceeded; try restarting transaction"));
        assertFalse(SqlRowEstimator.isExecutionBlockingError("Deadlock found when trying to get lock"));
    }
}