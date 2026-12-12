/*
 * Copyright 2026 杭州城北
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.clougence.clouddm.ds.postgres.execute.explain;

import java.util.*;

import com.clougence.clouddm.sdk.execute.explain.ExplainPlan;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanNode;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanSource;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanSpi;
import com.clougence.clouddm.sdk.execute.resultset.echo.Result;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetMeta;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetRow;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetValue;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;

/** Parses PostgreSQL's text QUERY PLAN rows. */
public class PgExplainPlanSpi implements ExplainPlanSpi {

    /** Plain EXPLAIN reports rows=0 on the ModifyTable node for these and carries no write estimate. */
    private static final Set<SplitQueryType> UNSUPPORTED_DML = EnumSet.of(//
            SplitQueryType.INSERT, //
            SplitQueryType.MERGE);

    private static ExplainPlanNode planLine(String line, String column, int index) {
        if (line == null) {
            return null;
        }
        String normalized = line.stripLeading();
        if (normalized.startsWith("->")) {
            normalized = normalized.substring(2).stripLeading();
        }
        int costStart = normalized.indexOf("(cost=");
        if (costStart < 1) {
            return null;
        }
        int rowsStart = normalized.indexOf("rows=", costStart);
        if (rowsStart < 0) {
            return null;
        }
        rowsStart += "rows=".length();
        int rowsEnd = rowsStart;
        while (rowsEnd < normalized.length()) {
            char current = normalized.charAt(rowsEnd);
            if (!Character.isDigit(current) && current != '.') {
                break;
            }
            rowsEnd++;
        }
        if (rowsEnd == rowsStart) {
            return null;
        }
        ExplainPlanNode node = new ExplainPlanNode();
        node.setNodeId(String.valueOf(index));
        node.setPhysical(normalized.substring(0, costStart).trim());
        node.setEstimatedRows(Double.valueOf(normalized.substring(rowsStart, rowsEnd)));
        node.getProperties().put(column, line);
        return node;
    }

    private static BehaviorRelation write(List<BehaviorRelation> relations) {
        if (relations == null) {
            return null;
        }
        return relations.stream().filter(relation -> {
            return relation != null && AFFECTED_ROW_ACTIONS.contains(relation.getAction());
        }).findFirst().orElse(null);
    }

    /** Annotate each native plan node with the relation named in its plan line (path tail only). */
    private static void annotateNativeTablePaths(ExplainPlan plan) {
        for (ExplainPlanNode node : plan.getNodes()) {
            String table = nativeTableName(node.getPhysical());
            if (table != null) {
                node.setObjectPath(table);
            }
        }
    }

    /**
     * Extract the scanned/modified relation from a plain-text node line: "Seq Scan on t",
     * "Index Scan using idx on t", "Update on t", "Delete on t". Returns null for node types
     * that name no relation (Hash Join, Aggregate, ...).
     */
    private static String nativeTableName(String physical) {
        if (physical == null) {
            return null;
        }
        String lower = physical.toLowerCase(Locale.ROOT);
        int on = lower.lastIndexOf(" on ");
        if (on < 0) {
            return null;
        }
        String rest = physical.substring(on + 4).trim();
        int end = 0;
        while (end < rest.length()) {
            char current = rest.charAt(end);
            if (Character.isWhitespace(current) || current == '(') {
                break;
            }
            end++;
        }
        if (end == 0) {
            return null;
        }
        return rest.substring(0, end);
    }

    private static void source(ExplainPlan plan, List<Result> results, List<BehaviorRelation> relations) {
        boolean nativePlan = results != null && !results.isEmpty();
        boolean statement = relations != null && !relations.isEmpty();
        if (nativePlan && statement) {
            plan.setSource(ExplainPlanSource.MERGE);
        } else if (nativePlan) {
            plan.setSource(ExplainPlanSource.NATIVE);
        } else if (statement) {
            plan.setSource(ExplainPlanSource.STATEMENT);
        }
    }

    private static String value(ResultSetRow row, int index) {
        if (row.getData() == null || row.getData().size() <= index) {
            return null;
        }
        ResultSetValue value = row.getData().get(index);
        return value == null ? null : value.getValue();
    }

    @Override
    public boolean supportByQueryType(Set<SplitQueryType> queryTypes) {
        if (queryTypes == null || queryTypes.isEmpty()) {
            return false;
        }
        // EXPLAIN only plans a statement, it never executes it, so UPDATE/DELETE are estimable
        // (the row estimate sits on the scan nodes below the ModifyTable node). INSERT/MERGE stay
        // excluded: their plain-text plan reports rows=0 on the ModifyTable node and carries no
        // estimate of the rows actually written, so a native estimate would be a wrong 0.
        boolean estimable = queryTypes.contains(SplitQueryType.SELECT)
                || queryTypes.contains(SplitQueryType.UPDATE)
                || queryTypes.contains(SplitQueryType.DELETE);
        return estimable && Collections.disjoint(queryTypes, UNSUPPORTED_DML);
    }

    @Override
    public ExplainPlan analyze(List<Result> results, List<BehaviorRelation> relations) {
        ExplainPlan plan = new ExplainPlan();
        Map<String, List<String>> metas = new HashMap<>();
        for (Result result : results) {
            if (result instanceof ResultSetMeta meta) {
                metas.put(meta.getResultId(), meta.getColumnList());
            }
        }
        for (Result result : results) {
            if (!(result instanceof com.clougence.clouddm.sdk.execute.resultset.echo.ResultSet resultSet)) {
                continue;
            }
            List<String> columns = metas.get(resultSet.getResultId());
            if (columns == null || columns.isEmpty() || resultSet.getRowSet() == null) {
                continue;
            }
            for (ResultSetRow row : resultSet.getRowSet()) {
                String line = value(row, 0);
                ExplainPlanNode node = planLine(line, columns.get(0), plan.getNodes().size());
                if (node == null) {
                    continue;
                }
                plan.getNodes().add(node);
            }
        }
        BehaviorRelation write = write(relations);
        if (write != null) {
            // Native PG plan lines name their relation ("Seq Scan on t", "Update on t") but carry
            // no resource path. The row estimator matches plan nodes to behavior subjects by path
            // tail, so the scan node under an UPDATE/DELETE must be annotated or the estimate is
            // unreachable (the top ModifyTable node only reports rows=0).
            annotateNativeTablePaths(plan);
            ExplainPlanNode target = plan.getNodes().isEmpty() ? new ExplainPlanNode() : plan.getNodes().get(0);
            if (plan.getNodes().isEmpty()) {
                target.setNodeId("0");
                plan.getNodes().add(target);
            }
            target.setLogical(write.getAction().name());
            if (write.getSubject() != null) {
                target.setObjectPath(write.getSubject().getObjectPath());
            }
            if (write.getInsertRows() != null) {
                target.setEstimatedRows(write.getInsertRows().doubleValue());
            } else {
                // UPDATE/DELETE: the ModifyTable node is not the affected-row estimate (it is 0),
                // and its objectPath was just pinned to the WRITE subject — drop its rows so the
                // estimator falls through to the annotated scan nodes instead of stopping at 0.
                target.setEstimatedRows(null);
            }
        }
        source(plan, results, relations);
        return plan;
    }
}
