/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.service.editor.query;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

import com.clougence.schema.umi.struts.UmiTypes;

/**
 * Pins the two guards added after the PG PRE findings:
 * <ul>
 *   <li>pair lookup must use the database name (PG Catalog), never the schema — otherwise a
 *       four-level PG request resolves "public" and the governed PRE DDL intercept never fires;</li>
 *   <li>a literal EXPLAIN sent as RequestQuery is rejected with a usable message instead of NPE.</li>
 * </ul>
 */
public class ConsoleQueryServiceGuardTest {

    @Test
    public void resolvePairDbName_pgFourLevels_usesCatalogNotSchema() {
        Map<UmiTypes, Object> levels = new HashMap<>();
        levels.put(UmiTypes.Catalog, "appdb");
        levels.put(UmiTypes.Schema, "public");
        assertEquals("appdb", ConsoleQueryService.resolvePairDbName(levels));
    }

    @Test
    public void resolvePairDbName_pgThreeLevels_usesCatalog() {
        Map<UmiTypes, Object> levels = new HashMap<>();
        levels.put(UmiTypes.Catalog, "appdb");
        assertEquals("appdb", ConsoleQueryService.resolvePairDbName(levels));
    }

    @Test
    public void resolvePairDbName_mysqlThreeLevels_usesSchema() {
        Map<UmiTypes, Object> levels = new HashMap<>();
        levels.put(UmiTypes.Schema, "orders_db");
        assertEquals("orders_db", ConsoleQueryService.resolvePairDbName(levels));
    }

    @Test
    public void resolvePairDbName_missingOrBlank_returnsNull() {
        assertNull(ConsoleQueryService.resolvePairDbName(null));
        Map<UmiTypes, Object> levels = new HashMap<>();
        levels.put(UmiTypes.Catalog, "  ");
        assertNull(ConsoleQueryService.resolvePairDbName(levels));
    }

    @Test
    public void startsWithExplain_detectsKeywordAfterCommentsAndWhitespace() {
        assertTrue(ConsoleQueryService.startsWithExplain("EXPLAIN SELECT 1"));
        assertTrue(ConsoleQueryService.startsWithExplain("  explain analyze select 1"));
        assertTrue(ConsoleQueryService.startsWithExplain("/* note */ EXPLAIN (FORMAT JSON) SELECT 1"));
        assertTrue(ConsoleQueryService.startsWithExplain("-- note\nEXPLAIN SELECT 1"));
    }

    @Test
    public void startsWithExplain_doesNotMatchOtherStatements() {
        assertFalse(ConsoleQueryService.startsWithExplain("SELECT 'EXPLAIN SELECT 1'"));
        assertFalse(ConsoleQueryService.startsWithExplain("EXPLAINABLE_TABLE"));
        assertFalse(ConsoleQueryService.startsWithExplain("SELECT 1"));
        assertFalse(ConsoleQueryService.startsWithExplain(null));
    }
}