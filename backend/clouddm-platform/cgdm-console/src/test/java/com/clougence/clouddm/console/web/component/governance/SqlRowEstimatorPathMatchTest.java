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

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;

import com.clougence.clouddm.sdk.execute.explain.ExplainPlan;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanNode;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorObject;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;

/**
 * Pins the path-matching fix that made MySQL DML estimates reachable again: the behavior side
 * carries a full resource path ("/db/table/") while a native EXPLAIN node carries only the table
 * name, so exact-only matching returned null for every UPDATE/DELETE and the batch route fell
 * back to the stale information_schema TABLE_ROWS estimate.
 */
public class SqlRowEstimatorPathMatchTest {

    @Test
    public void exactPathStillWinsWhenBothSidesAgree() {
        BehaviorRelation relation = write("/db/t_order/");
        ExplainPlan plan = plan(node("/db/t_order/", 3500d));
        assertEquals(Long.valueOf(3500), SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void nativeTableNameMatchesFullBehaviorPath() {
        // MySQL EXPLAIN "table" column vs the behavior assembler's "/db/table/" spelling
        BehaviorRelation relation = write("/redbear-lingqi-pre/codex_reg_skill_test/");
        ExplainPlan plan = plan(node("codex_reg_skill_test", 3500d));
        assertEquals(Long.valueOf(3500), SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void quotedAndCaseDifferingNamesStillMatch() {
        BehaviorRelation relation = write("/db/T_ORDER/");
        ExplainPlan plan = plan(node("`t_order`", 42d));
        assertEquals(Long.valueOf(42), SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void dottedNodePathMatchesFullBehaviorPath() {
        BehaviorRelation relation = write("/db/t_order/");
        ExplainPlan plan = plan(node("db.t_order", 7d));
        assertEquals(Long.valueOf(7), SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void unmatchedTableIsStillUnknown() {
        BehaviorRelation relation = write("/db/t_order/");
        ExplainPlan plan = plan(node("other_table", 100d));
        assertNull(SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void multipleMatchingNodesAreSummed() {
        BehaviorRelation relation = write("/db/t_order/");
        ExplainPlan plan = plan(node("t_order", 100d), node("t_order", 250d));
        assertEquals(Long.valueOf(350), SqlRowEstimator.extractEstimatedRows(List.of(relation), plan));
    }

    @Test
    public void subjectListOverloadSharesTheSameMatcher() {
        // the PRE_INIT handler carries subject paths directly (one result per affected object)
        assertEquals(Long.valueOf(5), SqlRowEstimator.estimateForSubjects(List.of("/db/t_order/"), plan(node("t_order", 5d))));
        assertNull(SqlRowEstimator.estimateForSubjects(List.of(), plan(node("t_order", 5d))));
        assertNull(SqlRowEstimator.estimateForSubjects(null, plan(node("t_order", 5d))));
    }

    private static BehaviorRelation write(String objectPath) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(objectPath);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(BehaviorAction.UPDATE);
        return relation;
    }

    private static ExplainPlanNode node(String objectPath, Double rows) {
        ExplainPlanNode node = new ExplainPlanNode();
        node.setObjectPath(objectPath);
        node.setEstimatedRows(rows);
        return node;
    }

    private static ExplainPlan plan(ExplainPlanNode... nodes) {
        ExplainPlan plan = new ExplainPlan();
        plan.setNodes(List.of(nodes));
        return plan;
    }
}