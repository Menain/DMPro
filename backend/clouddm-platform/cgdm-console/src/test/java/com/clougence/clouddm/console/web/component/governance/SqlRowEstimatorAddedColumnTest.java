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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorObject;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.analysis.behavior.TargetType;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

/**
 * The added-column DML exemption of the ticket precheck: a DML naming a column an EARLIER ALTER
 * TABLE of the same SQL adds cannot be checked against the current schema yet, so the database's
 * column-not-found rejection is a timing artifact, not proof the statement cannot execute.
 */
public class SqlRowEstimatorAddedColumnTest {

    @Test
    public void addedColumnNames_readsPlainBacktickedAndMultiAdd() {
        assertEquals(Set.of("note"), SqlRowEstimator.addedColumnNames("ALTER TABLE `orders` ADD COLUMN `note` VARCHAR(255)"));
        assertEquals(Set.of("a", "b"), SqlRowEstimator.addedColumnNames("ALTER TABLE orders ADD a INT, ADD COLUMN IF NOT EXISTS b TEXT"));
        assertEquals(Set.of("db_name"), SqlRowEstimator.addedColumnNames("ALTER TABLE `s`.`orders` ADD COLUMN `db_name` VARCHAR(64)"));
    }

    @Test
    public void addedColumnNames_readsParenthesizedListAndQuotedKeywords() {
        assertEquals(Set.of("a", "b", "unique_col"),
            SqlRowEstimator.addedColumnNames("ALTER TABLE orders ADD (a INT, b DECIMAL(10,2), `unique_col` INT)"));
        assertEquals(Set.of("a"), SqlRowEstimator.addedColumnNames("ALTER TABLE orders ADD COLUMN (a INT)"));
        // backtick-quoted keywords are legal column names and must not be filtered as clauses
        assertEquals(Set.of("key", "index"), SqlRowEstimator.addedColumnNames(
            "ALTER TABLE orders ADD COLUMN `key` INT, ADD COLUMN `index` INT"));
        // a parenthesized list may carry index clauses; those are not columns
        assertEquals(Set.of("c1"), SqlRowEstimator.addedColumnNames(
            "ALTER TABLE orders ADD (c1 INT, INDEX idx_c1 (c1))"));
    }

    @Test
    public void renamedTableName_readsAlterRenameFormsOnly() {
        assertEquals("orders_v2", SqlRowEstimator.renamedTableName("ALTER TABLE orders RENAME TO orders_v2"));
        assertEquals("orders_v2", SqlRowEstimator.renamedTableName("ALTER TABLE `s`.`orders` RENAME AS `orders_v2`"));
        assertEquals("orders_v2", SqlRowEstimator.renamedTableName("ALTER TABLE orders RENAME orders_v2"));
        // column / index renames are not table renames
        assertEquals(null, SqlRowEstimator.renamedTableName("ALTER TABLE orders RENAME COLUMN a TO b"));
        assertEquals(null, SqlRowEstimator.renamedTableName("ALTER TABLE orders RENAME INDEX i TO j"));
        // the multi-table form carries no ALTER TABLE head (relations cover it instead)
        assertEquals(null, SqlRowEstimator.renamedTableName("RENAME TABLE a TO b"));
    }

    @Test
    public void moveTrackedTable_followsRenameToTheNewName() {
        Map<String, Integer> created = new LinkedHashMap<>();
        created.put("db/orders", 1);
        Map<String, List<SqlRowEstimator.AddedColumns>> added = new LinkedHashMap<>();
        List<SqlRowEstimator.AddedColumns> additions = new ArrayList<>();
        additions.add(new SqlRowEstimator.AddedColumns(2, new LinkedHashSet<>(List.of("note"))));
        added.put("orders", additions);

        SqlRowEstimator.moveTrackedTable(created, added, "/db/orders/", "/db/orders_v2/");

        assertEquals(Integer.valueOf(1), created.get("db/orders_v2"));
        assertEquals(null, created.get("db/orders"));
        assertTrue(added.containsKey("orders_v2"));
        assertFalse(added.containsKey("orders"));
    }

    @Test
    public void rejectionNamingAnEarlierAddedColumnOfAReadSourceIsNotAFailure() {
        Map<String, List<SqlRowEstimator.AddedColumns>> added = added(1, "orders", "note");

        // INSERT INTO other SELECT note FROM orders — "orders" is a READ target, not the subject
        assertTrue(SqlRowEstimator.namesColumnAddedEarlier(
            "Unknown column 'note' in 'field list'", request(BehaviorAction.INSERT, "/db/other/", "/db/orders/"), 2, added));
    }

    @Test
    public void addedColumnNames_ignoresNonColumnClausesAndNoise() {
        String sql = "ALTER TABLE orders ADD KEY idx_note (`note`), ADD CONSTRAINT fk_x FOREIGN KEY (id) REFERENCES p (id)";
        assertTrue(SqlRowEstimator.addedColumnNames(sql).isEmpty());

        String withText = "ALTER TABLE orders ADD COLUMN note TEXT DEFAULT 'ADD COLUMN fake'";
        assertEquals(Set.of("note"), SqlRowEstimator.addedColumnNames(withText));

        String withComment = "ALTER TABLE orders ADD COLUMN note TEXT -- ADD COLUMN fake\n";
        assertEquals(Set.of("note"), SqlRowEstimator.addedColumnNames(withComment));
    }

    @Test
    public void alterTargetTable_readsQualifiedAndQuotedNames() {
        assertEquals("orders", SqlRowEstimator.alterTargetTable("ALTER TABLE `s`.`orders` ADD COLUMN note TEXT"));
        assertEquals("orders", SqlRowEstimator.alterTargetTable("  alter table orders add column note text"));
        assertEquals(null, SqlRowEstimator.alterTargetTable("UPDATE orders SET note = 1"));
    }

    @Test
    public void trackAddedColumns_windowsFollowAddDropAndRename() {
        Map<String, List<SqlRowEstimator.AddedColumns>> added = new LinkedHashMap<>();
        SqlRowEstimator.trackAddedColumns(alter(0, "ALTER TABLE orders ADD COLUMN note TEXT"), added);
        assertTrue(added.containsKey("orders"));
        assertEquals(Set.of("note"), added.get("orders").get(0).columns());

        SqlRowEstimator.trackAddedColumns(alter(1, "ALTER TABLE orders DROP COLUMN note"), added);
        assertTrue(added.isEmpty());

        SqlRowEstimator.trackAddedColumns(alter(2, "ALTER TABLE orders ADD COLUMN old_name TEXT"), added);
        SqlRowEstimator.trackAddedColumns(alter(3, "ALTER TABLE orders CHANGE COLUMN old_name new_name TEXT"), added);
        Set<String> remaining = new LinkedHashSet<>();
        added.get("orders").forEach(entry -> remaining.addAll(entry.columns()));
        assertEquals(Set.of("new_name"), remaining);
    }

    @Test
    public void rejectionNamingAnEarlierAddedColumnIsNotAFailure() {
        Map<String, List<SqlRowEstimator.AddedColumns>> added = added(1, "orders", "note");

        assertTrue(SqlRowEstimator.namesColumnAddedEarlier(
            "Unknown column 'note' in 'field list'", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
        assertTrue(SqlRowEstimator.namesColumnAddedEarlier(
            "column \"note\" of relation \"orders\" does not exist", request(BehaviorAction.UPDATE, "/db/orders/"), 2, added));
        assertTrue(SqlRowEstimator.namesColumnAddedEarlier(
            "ORA-00904: \"ORDERS\".\"NOTE\": invalid identifier", request(BehaviorAction.DELETE, "/db/orders/"), 2, added));
        assertTrue(SqlRowEstimator.namesColumnAddedEarlier(
            "Invalid column name 'note'.", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
    }

    @Test
    public void otherRejectionsKeepTheHardFailure() {
        Map<String, List<SqlRowEstimator.AddedColumns>> added = added(1, "orders", "note");

        // the column exists already or is a different column: genuinely invalid
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "Unknown column 'nope_col' in 'field list'", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
        // not the table this ticket alters
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "Unknown column 'note' in 'field list'", request(BehaviorAction.INSERT, "/db/other/"), 2, added));
        // the ALTER comes later than the DML
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "Unknown column 'note' in 'field list'", request(BehaviorAction.INSERT, "/db/orders/"), 1, added));
        // not a statement verdict
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "Table 'db.orders' doesn't exist", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "You have an error in your SQL syntax; check the manual", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(
            "UPDATE command denied to user 'app'@'%' for table 'orders'", request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
        assertFalse(SqlRowEstimator.namesColumnAddedEarlier(null, request(BehaviorAction.INSERT, "/db/orders/"), 2, added));
    }

    private static SplitScript alter(int index, String sql) {
        SplitScript script = new SplitScript(Set.of(SplitQueryType.ALTER_TABLE), sql, Collections.emptyList());
        script.setIndex(index);
        return script;
    }

    private static Map<String, List<SqlRowEstimator.AddedColumns>> added(int index, String table, String... columns) {
        Map<String, List<SqlRowEstimator.AddedColumns>> added = new LinkedHashMap<>();
        List<SqlRowEstimator.AddedColumns> additions = new ArrayList<>();
        additions.add(new SqlRowEstimator.AddedColumns(index, new LinkedHashSet<>(List.of(columns))));
        added.put(table, additions);
        return added;
    }

    private static QueryRequest request(BehaviorAction action, String path, String... targetPaths) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(path);
        subject.setObjectType(TargetType.Table);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(action);
        for (String targetPath : targetPaths) {
            BehaviorObject target = new BehaviorObject();
            target.setObjectPath(targetPath);
            target.setObjectType(TargetType.Table);
            relation.getTarget().add(target);
        }
        QueryRequest request = new QueryRequest();
        request.setRelations(new ArrayList<>(List.of(relation)));
        return request;
    }
}