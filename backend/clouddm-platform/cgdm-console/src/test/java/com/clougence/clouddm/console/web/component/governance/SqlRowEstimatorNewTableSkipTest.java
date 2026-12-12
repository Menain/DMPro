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
import java.util.LinkedHashMap;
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

/** The new-table DML skip decision of the ticket precheck (write target must be a table this SQL created earlier). */
public class SqlRowEstimatorNewTableSkipTest {

    private final SqlRowEstimator estimator = new SqlRowEstimator();

    @Test
    public void writesOnlyCreatedTables_matchesCanonicalPathCaseAndQuotes() {
        Map<String, Integer> created = created("db", "new_table", 1);

        assertTrue(estimator.writesOnlyCreatedTables(request(write("/DB/`new_table`/")), created, 2));
    }

    @Test
    public void writesOnlyCreatedTables_rejectsExistingOtherWriteTarget() {
        Map<String, Integer> created = created("db", "new_table", 1);
        QueryRequest request = request(write("/db/new_table/"), write("/db/existing_table/"));

        assertFalse(estimator.writesOnlyCreatedTables(request, created, 2));
    }

    @Test
    public void writesOnlyCreatedTables_rejectsCreationAfterTheStatement() {
        Map<String, Integer> created = created("db", "new_table", 3);

        assertFalse(estimator.writesOnlyCreatedTables(request(write("/db/new_table/")), created, 2));
    }

    @Test
    public void writesOnlyCreatedTables_existingTableIsNeverSkipped() {
        Map<String, Integer> created = created("db", "new_table", 1);
        Map<String, Boolean> existence = new LinkedHashMap<>();
        existence.put("db/new_table", true); // lazy probe memoized as "already exists"

        assertFalse(estimator.writesOnlyCreatedTables(request(write("/db/new_table/")), created, 2,
            new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO(), null, existence));
    }

    @Test
    public void writesOnlyCreatedTables_nonExistingTableIsSkipped() {
        Map<String, Integer> created = created("db", "new_table", 1);
        Map<String, Boolean> existence = new LinkedHashMap<>();
        existence.put("db/new_table", false); // lazy probe memoized as "does not exist yet"

        assertTrue(estimator.writesOnlyCreatedTables(request(write("/db/new_table/")), created, 2,
            new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO(), null, existence));
    }

    @Test
    public void writesOnlyCreatedTables_rejectsReadsOnly() {
        Map<String, Integer> created = created("db", "new_table", 1);
        QueryRequest request = request(relation(BehaviorAction.READ, "/db/new_table/"));

        assertFalse(estimator.writesOnlyCreatedTables(request, created, 2));
    }

    @Test
    public void normalizeTablePath_trimsQuotesAndCase() {
        assertEquals("db/new_table", SqlRowEstimator.normalizeTablePath("/DB/\"new_table\"/"));
        assertEquals("db.new_table", SqlRowEstimator.normalizeTablePath("[db].[new_table]"));
        assertEquals("new_table", SqlRowEstimator.leafName("db/new_table"));
        assertEquals("new_table", SqlRowEstimator.leafName("new_table"));
    }

    @Test
    public void isCreateTable_isTrueOnlyForCreateTableTypes() {
        assertTrue(SqlRowEstimator.isCreateTable(Set.of(SplitQueryType.CREATE_TABLE)));
        assertFalse(SqlRowEstimator.isCreateTable(Set.of(SplitQueryType.ALTER_TABLE)));
        assertFalse(SqlRowEstimator.isCreateTable(null));
    }

    // ==================== collectCreatedTablePaths ====================

    @Test
    public void collectCreatedTablePaths_primaryTableSubject() {
        List<BehaviorRelation> relations = List.of(relation(BehaviorAction.CREATE, "/db/new_table/"));

        assertEquals(List.of("db/new_table"), SqlRowEstimator.collectCreatedTablePaths(relations));
    }

    @Test
    public void collectCreatedTablePaths_primaryIgnoresNonCreateActions() {
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(
            List.of(relation(BehaviorAction.ALTER, "/db/t/"))).isEmpty());
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(
            List.of(relation(BehaviorAction.DROP, "/db/t/"))).isEmpty());
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(
            List.of(relation(BehaviorAction.READ, "/db/t/"))).isEmpty());
    }

    @Test
    public void collectCreatedTablePaths_primaryNormalizesQuotesAndCase() {
        List<BehaviorRelation> relations = List.of(relation(BehaviorAction.CREATE, "/DB/`New_Table`/"));

        assertEquals(List.of("db/new_table"), SqlRowEstimator.collectCreatedTablePaths(relations));
    }

    @Test
    public void collectCreatedTablePaths_fallbackIndexTarget() {
        // CREATE TABLE t (id INT, UNIQUE KEY uk (id)) → 表引用被索引关系消费，只剩 Index+CREATE
        List<BehaviorRelation> relations = List.of(indexCreateWithTableTarget("/db/uk/", "/db/t/"));

        assertEquals(List.of("db/t"), SqlRowEstimator.collectCreatedTablePaths(relations));
    }

    @Test
    public void collectCreatedTablePaths_fallbackMultipleIndexesSameTableDeduplicates() {
        List<BehaviorRelation> relations = List.of(
            indexCreateWithTableTarget("/db/uk_a/", "/db/t/"),
            indexCreateWithTableTarget("/db/idx_b/", "/db/t/"));

        assertEquals(List.of("db/t"), SqlRowEstimator.collectCreatedTablePaths(relations));
    }

    @Test
    public void collectCreatedTablePaths_primaryWinsOverFallback() {
        // 主路径已产出 Table+CREATE 时，不再叠加 Index target（避免 CREATE TABLE AS SELECT 之类
        // 语句里源表被误登记）
        List<BehaviorRelation> relations = List.of(
            relation(BehaviorAction.CREATE, "/db/new_table/"),
            indexCreateWithTableTarget("/db/idx/", "/db/other/"));

        assertEquals(List.of("db/new_table"), SqlRowEstimator.collectCreatedTablePaths(relations));
    }

    @Test
    public void collectCreatedTablePaths_fallbackIgnoresNonCreateIndex() {
        BehaviorRelation dropIndex = indexCreateWithTableTarget("/db/idx/", "/db/t/");
        dropIndex.setAction(BehaviorAction.DROP);

        assertTrue(SqlRowEstimator.collectCreatedTablePaths(List.of(dropIndex)).isEmpty());
    }

    @Test
    public void collectCreatedTablePaths_fallbackIgnoresNonTableTarget() {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath("/db/idx/");
        subject.setObjectType(TargetType.Index);
        BehaviorObject viewTarget = new BehaviorObject();
        viewTarget.setObjectPath("/db/v/");
        viewTarget.setObjectType(TargetType.View);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(BehaviorAction.CREATE);
        relation.getTarget().add(viewTarget);

        assertTrue(SqlRowEstimator.collectCreatedTablePaths(List.of(relation)).isEmpty());
    }

    @Test
    public void collectCreatedTablePaths_emptyOrNull() {
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(null).isEmpty());
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(List.of()).isEmpty());
    }

    @Test
    public void collectCreatedTablePaths_skipsBlankSubjectPath() {
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(
            List.of(relation(BehaviorAction.CREATE, ""))).isEmpty());
        assertTrue(SqlRowEstimator.collectCreatedTablePaths(
            List.of(relation(BehaviorAction.CREATE, null))).isEmpty());
    }

    private static BehaviorRelation indexCreateWithTableTarget(String indexPath, String tablePath) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(indexPath);
        subject.setObjectType(TargetType.Index);
        BehaviorObject target = new BehaviorObject();
        target.setObjectPath(tablePath);
        target.setObjectType(TargetType.Table);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(BehaviorAction.CREATE);
        relation.getTarget().add(target);
        return relation;
    }

    private static Map<String, Integer> created(String db, String table, int position) {
        Map<String, Integer> created = new LinkedHashMap<>();
        created.put(db + "/" + table, position);
        return created;
    }

    private static QueryRequest request(BehaviorRelation... relations) {
        QueryRequest request = new QueryRequest();
        request.setRelations(new ArrayList<>(List.of(relations)));
        return request;
    }

    private static BehaviorRelation write(String path) {
        return relation(BehaviorAction.INSERT, path);
    }

    private static BehaviorRelation relation(BehaviorAction action, String path) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(path);
        subject.setObjectType(TargetType.Table);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(action);
        return relation;
    }
}