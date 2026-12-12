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
package com.clougence.clouddm.console.web.component.patrol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.LocalDateTime;

import org.junit.Test;

public class GhostOldTableNamesTest {

    @Test
    public void recognisesGhOstOldTable() {
        String name = "_atomicity_docparsing_test_20261117130711_del";
        assertTrue(GhostOldTableNames.isGhostOldTable(name));
        assertEquals(LocalDateTime.of(2026, 11, 17, 13, 7, 11), GhostOldTableNames.cutOverAt(name));
    }

    @Test
    public void recognisesBusinessDeprecationRename() {
        String name = "atomicity_docparsing_test_20261117130711_del";
        assertTrue(GhostOldTableNames.isGhostOldTable(name));
        assertEquals(LocalDateTime.of(2026, 11, 17, 13, 7, 11), GhostOldTableNames.cutOverAt(name));
    }

    @Test
    public void rejectsOrdinaryDelSuffixTables() {
        assertFalse(GhostOldTableNames.isGhostOldTable("orders_del"));
        assertFalse(GhostOldTableNames.isGhostOldTable("_orders_del"));
        assertFalse(GhostOldTableNames.isGhostOldTable("_orders_2026111713071_del"));
        assertFalse(GhostOldTableNames.isGhostOldTable("_orders_20261399000000_del"));
        assertNull(GhostOldTableNames.cutOverAt("orders"));
    }

    @Test
    public void expiresOnlyAfterRetentionWindow() {
        String name = "_orders_20261117130711_del";
        // 19 days later — still inside the 30-day window.
        assertFalse(GhostOldTableNames.isExpired(name, LocalDateTime.of(2026, 12, 6, 0, 0), 30));
        // Exactly 30 days — not yet older than the window.
        assertFalse(GhostOldTableNames.isExpired(name, LocalDateTime.of(2026, 12, 17, 13, 7, 11), 30));
        // One second past 30 days — eligible.
        assertTrue(GhostOldTableNames.isExpired(name, LocalDateTime.of(2026, 12, 17, 13, 7, 12), 30));
    }
}