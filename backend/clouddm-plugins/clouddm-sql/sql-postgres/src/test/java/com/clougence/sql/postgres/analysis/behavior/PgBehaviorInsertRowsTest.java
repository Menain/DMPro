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
package com.clougence.sql.postgres.analysis.behavior;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.Test;

import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.analysis.behavior.StatementBehavior;
import com.clougence.sql.postgres.parser.PostgresVersion;

/**
 * Pins PG's local literal-INSERT row count: the console precheck uses it to estimate INSERT
 * batches without opening a database session, so a regression here would silently push every
 * literal INSERT onto the (unsupported for INSERT/MERGE) native EXPLAIN path.
 */
public class PgBehaviorInsertRowsTest {

    private static Long insertRows(String sql) {
        PgBehaviorAnalysisSpi spi = new PgBehaviorAnalysisSpi(PostgresVersion.POSTGRES_16);
        List<StatementBehavior> behaviors = spi.analysisBehaviorStream(new StringReader(sql), Map.of(), 1, 0).toList();
        return behaviors.stream()
            .filter(Objects::nonNull)
            .flatMap(behavior -> behavior.getRelations().stream())
            .filter(Objects::nonNull)
            .filter(relation -> relation.getAction() == BehaviorAction.INSERT
                || relation.getAction() == BehaviorAction.MERGE
                || relation.getAction() == BehaviorAction.REPLACE)
            .map(BehaviorRelation::getInsertRows)
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    }

    @Test
    public void multiRowValues_countsEveryTuple() {
        assertEquals(Long.valueOf(3), insertRows("INSERT INTO t (a, b) VALUES (1, 2), (3, 4), (5, 6)"));
        assertEquals(Long.valueOf(2), insertRows("INSERT INTO t (a, b) VALUES (1, 2), (3, 4)"));
    }

    @Test
    public void singleRowValues_isOne() {
        assertEquals(Long.valueOf(1), insertRows("INSERT INTO t (a) VALUES (1)"));
        assertEquals(Long.valueOf(1), insertRows("INSERT INTO t VALUES (1, 'x')"));
    }

    @Test
    public void insertColumnListWithValues_stillCountsRows() {
        assertEquals(Long.valueOf(2), insertRows("INSERT INTO t (a, b) VALUES (1, 2), (3, 4)"));
    }

    @Test
    public void defaultValues_isOne() {
        assertEquals(Long.valueOf(1), insertRows("INSERT INTO t DEFAULT VALUES"));
    }

    @Test
    public void insertSelect_hasNoLiteralRowCount() {
        assertNull(insertRows("INSERT INTO t (a) SELECT a FROM s WHERE a > 0"));
    }

    @Test
    public void upsertOnConflict_keepsTheLiteralRowCount() {
        assertEquals(Long.valueOf(2), insertRows(
            "INSERT INTO t (a, b) VALUES (1, 2), (3, 4) ON CONFLICT (a) DO UPDATE SET b = EXCLUDED.b"));
    }
}
