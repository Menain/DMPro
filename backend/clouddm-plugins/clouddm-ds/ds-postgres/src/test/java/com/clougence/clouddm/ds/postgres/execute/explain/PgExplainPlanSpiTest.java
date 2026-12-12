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
package com.clougence.clouddm.ds.postgres.execute.explain;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.junit.Test;

import com.clougence.clouddm.sdk.execute.explain.ExplainPlan;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanNode;
import com.clougence.clouddm.sdk.execute.resultset.echo.Result;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSet;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetMeta;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetRow;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetValue;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorObject;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;

/**
 * Pins the PG pure-DML estimation path: plain EXPLAIN only plans UPDATE/DELETE, and the affected
 * row estimate sits on the scan node below the ModifyTable node (whose rows= is 0). The node must
 * therefore carry the relation name as its objectPath so the console estimator can match it to the
 * behavior subject path tail.
 */
public class PgExplainPlanSpiTest {

    private final PgExplainPlanSpi spi = new PgExplainPlanSpi();

    @Test
    public void updateAndDeleteAreEstimableButInsertAndMergeAreNot() {
        assertTrue(spi.supportByQueryType(EnumSet.of(SplitQueryType.UPDATE)));
        assertTrue(spi.supportByQueryType(EnumSet.of(SplitQueryType.DELETE)));
        assertTrue(spi.supportByQueryType(EnumSet.of(SplitQueryType.SELECT)));
        assertFalse(spi.supportByQueryType(EnumSet.of(SplitQueryType.INSERT)));
        assertFalse(spi.supportByQueryType(EnumSet.of(SplitQueryType.MERGE)));
        assertFalse(spi.supportByQueryType(EnumSet.of(SplitQueryType.UPDATE, SplitQueryType.INSERT)));
        assertFalse(spi.supportByQueryType(null));
        assertFalse(spi.supportByQueryType(EnumSet.noneOf(SplitQueryType.class)));
    }

    @Test
    public void updatePlanExposesScanNodeRowsAndTableName() {
        ExplainPlan plan = spi.analyze(plan(
            "Update on codex_reg_batch_test  (cost=0.00..173.00 rows=0 width=0)",
            "  ->  Seq Scan on codex_reg_batch_test  (cost=0.00..173.00 rows=3500 width=6)",
            "        Filter: (channel = 'bulk'::text)"), List.of(write(BehaviorAction.UPDATE, "/redbear-chatbi/public/codex_reg_batch_test/")));

        assertEquals(2, plan.getNodes().size());
        ExplainPlanNode modify = plan.getNodes().get(0);
        assertEquals("Update on codex_reg_batch_test", modify.getPhysical());
        assertEquals("/redbear-chatbi/public/codex_reg_batch_test/", modify.getObjectPath());
        // the ModifyTable node is not the affected-row estimate — the estimator must fall through
        assertNull(modify.getEstimatedRows());

        ExplainPlanNode scan = plan.getNodes().get(1);
        assertEquals("codex_reg_batch_test", scan.getObjectPath());
        assertEquals(Double.valueOf(3500d), scan.getEstimatedRows());
    }

    @Test
    public void deletePlanFollowsTheSameShape() {
        ExplainPlan plan = spi.analyze(plan(
            "Delete on codex_reg_batch_test  (cost=0.00..173.00 rows=0 width=0)",
            "  ->  Seq Scan on codex_reg_batch_test c  (cost=0.00..173.00 rows=2500 width=6)"), List
                .of(write(BehaviorAction.DELETE, "/redbear-chatbi/public/codex_reg_batch_test/")));

        assertEquals("codex_reg_batch_test", plan.getNodes().get(1).getObjectPath());
        assertEquals(Double.valueOf(2500d), plan.getNodes().get(1).getEstimatedRows());
    }

    @Test
    public void indexScanLineStillNamesTheRelation() {
        ExplainPlan plan = spi.analyze(plan(
            "Update on t_order  (cost=0.00..17.00 rows=0 width=0)",
            "  ->  Index Scan using idx_order_status on t_order  (cost=0.00..17.00 rows=42 width=6)"), List
                .of(write(BehaviorAction.UPDATE, "/db1/order/t_order/")));

        assertEquals("t_order", plan.getNodes().get(1).getObjectPath());
    }

    @Test
    public void joinNodesWithoutRelationAreLeftUnannotated() {
        ExplainPlan plan = spi.analyze(plan(
            "Update on t_order  (cost=0.00..30.00 rows=0 width=0)",
            "  ->  Hash Join  (cost=0.00..30.00 rows=10 width=6)",
            "        ->  Seq Scan on t_order  (cost=0.00..10.00 rows=10 width=6)"), List
                .of(write(BehaviorAction.UPDATE, "/db1/order/t_order/")));

        assertNull(plan.getNodes().get(1).getObjectPath());
        assertEquals("t_order", plan.getNodes().get(2).getObjectPath());
    }

    @Test
    public void literalInsertStillUsesStatementRows() {
        BehaviorRelation relation = write(BehaviorAction.INSERT, "/db1/order/t_order/");
        relation.setInsertRows(3L);

        ExplainPlan plan = spi.analyze(List.of(), List.of(relation));

        assertEquals(1, plan.getNodes().size());
        assertEquals("/db1/order/t_order/", plan.getNodes().get(0).getObjectPath());
        assertEquals(Double.valueOf(3d), plan.getNodes().get(0).getEstimatedRows());
    }

    private static BehaviorRelation write(BehaviorAction action, String objectPath) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(objectPath);
        BehaviorRelation relation = new BehaviorRelation();
        relation.setSubject(subject);
        relation.setAction(action);
        return relation;
    }

    private static List<Result> plan(String... lines) {
        ResultSetMeta meta = new ResultSetMeta();
        meta.setResultId("r1");
        meta.setColumnList(List.of("QUERY PLAN"));

        List<ResultSetRow> rows = new ArrayList<>();
        for (String line : lines) {
            ResultSetRow row = new ResultSetRow();
            row.setData(new ArrayList<>(List.of(ResultSetValue.of(true, false, line, 0, 0))));
            rows.add(row);
        }

        ResultSet resultSet = new ResultSet();
        resultSet.setResultId("r1");
        resultSet.setRowSet(rows);

        return List.of(meta, resultSet);
    }
}