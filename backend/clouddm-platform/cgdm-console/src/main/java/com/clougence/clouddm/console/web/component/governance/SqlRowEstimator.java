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

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.AnalysisQueryOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisFeature;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.QueryService;
import com.clougence.clouddm.console.web.component.schema.DsSchemaService;
import com.clougence.clouddm.console.web.service.security.AuditService;
import com.clougence.clouddm.console.web.util.DmDsUtils;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.plugin.DsPluginInfo;
import com.clougence.clouddm.platform.plugin.PluginManager;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlan;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanNode;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanSpi;
import com.clougence.clouddm.api.sidecar.session.execute.ResultList;
import com.clougence.clouddm.sdk.execute.resultset.echo.ReceiveMode;
import com.clougence.clouddm.sdk.execute.resultset.echo.Result;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultMessage;
import com.clougence.clouddm.sdk.execute.session.MessageLevel;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.execute.session.SessionContextDTO;
import com.clougence.clouddm.sdk.execute.session.SessionSpi;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.sql.SqlEngineSpi;
import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorObject;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.analysis.behavior.TargetType;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteContext;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.struts.Value;
import com.clougence.utils.StringUtils;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Synchronous SQL row-count estimator for v2 precheck (design D3).
 * <p>
 * Reuses the core estimation logic from {@code DmlExplainPreInitHandler}:
 * <ul>
 * <li>INSERT with literal values → {@code BehaviorRelation.getInsertRows}</li>
 * <li>UPDATE/DELETE → native EXPLAIN via isolated session (autoCommit=false, rollback+close)</li>
 * </ul>
 * <p>
 * <b>Degradation contract (hard)</b>: per-statement EXPLAIN failure/timeout (budget ≤5s, configurable)/
 * unsupported dialect → that statement's row count = null, {@code rowsEstimated=false},
 * assessment skips row dimension. <b>Never blocks submission by itself.</b> The one exception is
 * a server-rejected EXPLAIN proving the statement cannot execute (unknown column/table, syntax
 * error): the outcome carries the database's message and the precheck turns it into a FAIL —
 * otherwise an invalid statement would silently fall back to the table-size route and only fail
 * at execution, after the ticket already dispatched.
 * <p>
 * <b>Objects this ticket introduces are exempt</b>: the precheck EXPLAIN sees the CURRENT schema,
 * not the post-script state. A DML writing a table created earlier in the same SQL skips
 * validation entirely (see {@code writesOnlyCreatedTables}); a DML rejected only because it names
 * a column an EARLIER ALTER TABLE adds is recorded as skipped instead of FAIL (see
 * {@code namesColumnAddedEarlier}). Both are surfaced via {@code precheckSkippedStatements}.
 */
@Slf4j
@Service
public class SqlRowEstimator {

    /** Per-statement EXPLAIN timeout (seconds). */
    private static final long EXPLAIN_TIMEOUT_SECONDS = 5;

    /**
     * Overall native-EXPLAIN budget for one group walk (seconds). The statement-count/size caps
     * bound how many statements may enter the walk, but a 100-statement script could still spend
     * 100 × 5s on timeouts; once this budget elapses the remaining native-EXPLAIN statements are
     * recorded as deferred (same "not validated" contract) instead of keeping the submitter
     * waiting. Local estimates (literal INSERT / REPLACE) stay free and are never budget-cut.
     */
    private static final long EXPLAIN_TOTAL_BUDGET_SECONDS = 30;

    private final ExecutorService timeoutExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "sql-row-estimator-timeout");
        t.setDaemon(true);
        return t;
    });

    @jakarta.annotation.Resource
    private QueryAnalysisService queryAnalysisService;
    @jakarta.annotation.Resource
    private DmDsConfigService    dmDsConfigService;
    @jakarta.annotation.Resource
    private QueryService        queryService;
    @jakarta.annotation.Resource
    private AuditService        auditService;
    @jakarta.annotation.Resource
    private DsSchemaService     dsSchemaService;

    @PreDestroy
    void shutdown() {
        timeoutExecutor.shutdownNow();
    }

    /**
     * Estimate total affected rows for the given SQL.
     *
     * @param sqlContent  raw SQL text (may contain multiple statements)
     * @param dsConfig    data-source config
     * @param dsLevels    resolved levels
     * @param ownerUid    ticket owner UID (for session auth)
     * @return total estimated rows (0 if no DML), or null if estimation unavailable
     */
    public EstimationResult estimate(String sqlContent, DataSourceConfig dsConfig, DsLevels dsLevels, String ownerUid, long dsId) {
        return estimate(sqlContent, dsConfig, dsLevels, ownerUid, dsId, null);
    }

    /**
     * Estimate total affected rows for the given SQL.
     * <p>
     * When {@code dsDO} is supplied (the ticket precheck path), DML statements whose write target
     * is a table created by an EARLIER statement of the same SQL are skipped when that table does
     * not exist in the database yet: a fresh table carries no business data, and its DML would
     * otherwise be rejected by EXPLAIN with "table doesn't exist". The existence probe is
     * fail-closed — a failing probe keeps the statement on the normal validation path — and a
     * table that already exists is never skipped, because its DML does touch existing data.
     * Likewise, a DML rejected only because it names a column that an earlier ALTER TABLE of the
     * same SQL adds is skipped (the column exists by execution time), not failed.
     *
     * @param sqlContent  raw SQL text (may contain multiple statements)
     * @param dsConfig    data-source config
     * @param dsLevels    resolved levels
     * @param ownerUid    ticket owner UID (for session auth)
     * @param dsDO        target data source identity; null disables the new-table skip
     * @return total estimated rows (0 if no DML), or null if estimation unavailable
     */
    public EstimationResult estimate(String sqlContent, DataSourceConfig dsConfig, DsLevels dsLevels, String ownerUid, long dsId,
                                     DmDsDO dsDO) {
        return estimate(sqlContent, dsConfig, dsLevels, ownerUid, dsId, dsDO, Integer.MAX_VALUE, Long.MAX_VALUE);
    }

    /**
     * Estimation walk with the submit-precheck scale caps. Statements beyond {@code maxStatements}
     * (counted in the walk order) or larger than {@code maxStatementBytes} are NOT analyzed or
     * EXPLAINed — they are recorded as deferred ({@link StmtEstimation#deferred()}) so the caller
     * can tell the submitter they were not validated, while the structural checks (split, rules,
     * plan) already ran on the full SQL. This bounds the remote EXPLAIN/session cost of a long
     * script; {@code <= 0} or {@code MAX_VALUE} disables the corresponding cap.
     */
    public EstimationResult estimate(String sqlContent, DataSourceConfig dsConfig, DsLevels dsLevels, String ownerUid, long dsId,
                                     DmDsDO dsDO, int maxStatements, long maxStatementBytes) {
        if (StringUtils.isBlank(sqlContent) || dsConfig == null) {
            return EstimationResult.unknown();
        }

        // Split SQL into statements
        List<SplitScript> scripts;
        try (StringReader reader = new StringReader(sqlContent);
             Stream<SplitScript> stream = queryAnalysisService.analysisSplitStream(
                 dsConfig, reader, Collections.emptyList(), 1, 0)) {
            scripts = stream.toList();
        } catch (Exception e) {
            log.warn("[SqlRowEstimator] SQL split failed, skip row estimation", e);
            return EstimationResult.unknown();
        }
        return estimateScripts(scripts, dsConfig, dsLevels, ownerUid, dsId, dsDO, maxStatements, maxStatementBytes, null);
    }

    /**
     * Estimation walk over already-split statements. The precheck already split the SQL for its
     * structural stages; passing those scripts (and the per-statement behavior requests it may
     * have analyzed for the target-table stage) avoids a second full split and a second behavior
     * parse per DML statement.
     *
     * @param requestCache optional 0-based statement index → analyzed request cache shared with the
     *                     caller's target-table pass; null disables the reuse
     */
    public EstimationResult estimateScripts(List<SplitScript> scripts, DataSourceConfig dsConfig, DsLevels dsLevels,
                                            String ownerUid, long dsId, DmDsDO dsDO, int maxStatements,
                                            long maxStatementBytes, Map<Integer, QueryRequest> requestCache) {
        if (dsConfig == null) {
            return EstimationResult.unknown();
        }
        if (scripts == null || scripts.isEmpty()) {
            return EstimationResult.empty();
        }

        ExplainPlanSpi explainSpi = findExplainSpi(dsConfig);
        if (explainSpi == null) {
            log.debug("[SqlRowEstimator] No ExplainPlanSpi for dsType={}, skip row estimation", dsConfig.getDataSourceType());
            return EstimationResult.unknown();
        }

        // Prepare SQL engine + rewrite
        SqlEngineSpi sqlEngine = dmDsConfigService.fetchSqlEngineSpi(dsConfig);
        SqlParserParameters parameters = dmDsConfigService.fetchSqlParserParameters(dsConfig, dsLevels.levelsParam());
        RewriteSpi rewriteSpi = sqlEngine != null ? sqlEngine.rewriteSpi(parameters) : null;

        AnalysisQueryOptions options = AnalysisQueryOptions.builder()
            .currentUid(ownerUid)
            .dataSourceId(dsId)
            .levels(dsLevels.levelsParam())
            .skip(QueryAnalysisFeature.REWRITE, QueryAnalysisFeature.LINEAGE, QueryAnalysisFeature.MASKING)
            .build();

        // Create session for native EXPLAIN (lazy — only when needed)
        long totalRows = 0;
        boolean anyEstimated = false;
        // B7 additive extension (design §9 marking seam): the per-statement estimates are exposed
        // alongside the group total — the DML batch route evaluates a PER-STATEMENT threshold
        // (裁决 #6 "语句级 EXPLAIN 预估影响行数"), and attributing the group total to individual
        // statements is unsound for multi-statement groups. Zero extra remote cost (the EXPLAIN
        // runs already happen here); the total/rowsEstimated contract above is untouched.
        List<StmtEstimation> perStatement = new ArrayList<>();
        // Tables this ticket creates, in execution order (canonical path → 1-based position).
        // Whether the table ALREADY exists is probed LAZILY, only when a later DML writes it —
        // a DDL-only script (many CREATE TABLEs) pays zero remote existence probes, and a table
        // referenced by several DMLs is probed once (memoized in createdTableExists).
        Map<String, Integer> createdTables = new LinkedHashMap<>();
        Map<String, Boolean> createdTableExists = new java.util.HashMap<>();
        // Columns this ticket ALTER TABLE adds, keyed by table leaf name (additions in statement
        // order). A later DML referencing such a column cannot be validated against the CURRENT
        // schema — the ALTER has not run yet — so a database rejection naming exactly that column
        // is "not validated yet", not a proof of non-executability. Same rationale as the
        // new-table skip above; only active on the ticket precheck path (dsDO != null).
        Map<String, List<AddedColumns>> addedColumns = new LinkedHashMap<>();
        // A database-rejected EXPLAIN proves the statement cannot execute, so the precheck verdict
        // is already FAIL for this group. Stop here instead of EXPLAINing the remaining statements:
        // a long script must not keep the user waiting for a result that is already decided.
        boolean executionBlocked = false;
        // One EXPLAIN session per group walk (created lazily, reused by every native EXPLAIN). A
        // timed-out statement invalidates it and the next one creates a fresh session, so a broken
        // connection can never poison the rest of the walk.
        ExplainSession explainSession = new ExplainSession();
        // The scale caps count the statements that actually enter the estimation walk. Statements
        // beyond the count/size caps are recorded as deferred and never analyzed or EXPLAINed.
        int estimatedStatements = 0;
        // Group-level native-EXPLAIN budget (see EXPLAIN_TOTAL_BUDGET_SECONDS). Local estimates
        // are not affected; only the remote EXPLAIN path honors it.
        long explainDeadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(EXPLAIN_TOTAL_BUDGET_SECONDS);

        try {
            for (SplitScript script : scripts) {
                Set<SplitQueryType> types = script.getType();
                if (isCreateTable(types)) {
                    if (dsDO != null) {
                        trackCreatedTables(script, dsConfig, options, requestCache, createdTables);
                    }
                    continue;
                }
                if (types != null && types.contains(SplitQueryType.RENAME_TABLE)) {
                    // A rename moves the create/added-column window to the NEW name: the old name
                    // no longer exists at execution time, and the new one does not exist at
                    // precheck time (EXPLAIN would still fail on it).
                    renameTrackedTables(script, dsConfig, options, requestCache, createdTables, addedColumns);
                    continue;
                }
                if (types != null && types.contains(SplitQueryType.DROP_TABLE)) {
                    forgetCreatedTables(script, dsConfig, options, requestCache, createdTables);
                    forgetAddedColumns(script, dsConfig, options, requestCache, addedColumns);
                    continue;
                }
                if (types != null && types.contains(SplitQueryType.ALTER_TABLE)) {
                    if (dsDO != null) {
                        trackAddedColumns(script, addedColumns);
                    }
                    continue;
                }
                if (!isDml(types)) {
                    continue;
                }

                int stmtIndex = (int) script.getIndex() + 1;
                if (isBeyondEstimationLimits(script, estimatedStatements, maxStatements, maxStatementBytes)) {
                    perStatement.add(StmtEstimation.deferred(stmtIndex));
                    continue;
                }
                estimatedStatements++;

                QueryRequest request = parseRequest(script, dsConfig, options, requestCache);
                if (dsDO != null && writesOnlyCreatedTables(request, createdTables, stmtIndex, dsDO, dsLevels, createdTableExists)) {
                    // The write target is a table this ticket creates earlier and the database does
                    // not have yet. Skip the database-visible validation; the statement is recorded
                    // as skipped so the precheck result can say "not validated" explicitly.
                    perStatement.add(new StmtEstimation(stmtIndex, null, null, true));
                    continue;
                }
                // Budget-cut only the native-EXPLAIN path: a literal INSERT's estimate is local and
                // cheap, so it is never deferred just because earlier statements burned the budget.
                if (!hasInsertStatement(request == null ? null : request.getRelations())
                        && System.nanoTime() > explainDeadlineNanos) {
                    perStatement.add(StmtEstimation.deferred(stmtIndex));
                    continue;
                }
                StatementEstimate one = estimateOneStatement(script, request, dsConfig, dsLevels, explainSpi, rewriteSpi,
                    parameters, ownerUid, dsId, explainSession);
                if (namesColumnAddedEarlier(one.failure(), request, stmtIndex, addedColumns)) {
                    // The database rejected the statement only because it names a column an EARLIER
                    // statement of this ticket adds. That column exists by the time this statement
                    // runs, so the rejection is a timing artifact, not an invalid statement.
                    perStatement.add(new StmtEstimation(stmtIndex, null, null, true));
                    continue;
                }
                // 1-based exec_order domain (R11: SplitScript.index + 1) — the join key the DML batch
                // marking seam uses; never the 0-based preview index
                perStatement.add(new StmtEstimation(stmtIndex, one.rows(), one.failure(), false));
                if (one.rows() != null) {
                    totalRows += one.rows();
                    anyEstimated = true;
                }
                if (isExecutionBlockingError(one.failure())) {
                    executionBlocked = true;
                    break;
                }
            }
        } finally {
            closeSession(ownerUid, explainSession.sessionId);
        }

        if (perStatement.isEmpty()) {
            return EstimationResult.empty();
        }
        if (!anyEstimated || executionBlocked) {
            // The legacy total/rowsEstimated contract stays unknown: either no estimate survived,
            // or the walk aborted at a database-rejected statement and the estimate is incomplete,
            // so it must not be presented (or routed) as a full-group row count. The per-statement
            // outcomes still carry the rejection text — the precheck uses it to fail invalid SQL
            // instead of falling back to the table-size route.
            return new EstimationResult(null, false, perStatement);
        }
        return new EstimationResult(totalRows, anyEstimated, perStatement);
    }

    private QueryRequest parseRequest(SplitScript script, DataSourceConfig dsConfig, AnalysisQueryOptions options,
                                      Map<Integer, QueryRequest> requestCache) {
        int cacheKey = (int) script.getIndex();
        if (requestCache != null) {
            QueryRequest cached = requestCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        QueryRequest request;
        try (StringReader reader = new StringReader(script.getScript());
             Stream<QueryRequest> requests = queryAnalysisService.analysisRequestsStream(
                 dsConfig, reader, script.getScriptArgs(), script.getBodyStartCodeLine(),
                 script.getBodyStartCodeColumn(), options)) {
            request = requests.findFirst().orElse(null);
        } catch (Exception e) {
            log.debug("[SqlRowEstimator] analysisRequestsStream failed for stmt index={}", script.getIndex(), e);
            return null;
        }
        if (requestCache != null && request != null) {
            requestCache.put(cacheKey, request);
        }
        return request;
    }

    /**
     * Records the table a CREATE TABLE / CREATE TABLE ... SELECT / LIKE statement introduces.
     * Existence is NOT probed here: a pure-DDL script would otherwise pay one remote probe per
     * CREATE. The probe moves to {@link #writesOnlyCreatedTables} — only when a later DML actually
     * writes the table — and is memoized per table for the walk.
     */
    private void trackCreatedTables(SplitScript script, DataSourceConfig dsConfig, AnalysisQueryOptions options,
                                    Map<Integer, QueryRequest> requestCache, Map<String, Integer> createdTables) {
        QueryRequest request = parseRequest(script, dsConfig, options, requestCache);
        if (request == null || request.getRelations() == null) {
            return;
        }
        int stmtIndex = (int) script.getIndex() + 1;
        for (String path : collectCreatedTablePaths(request.getRelations())) {
            createdTables.put(path, stmtIndex);
        }
    }

    /**
     * Candidate table paths a CREATE TABLE statement introduces, normalized via
     * {@link #normalizeTablePath}. Two sources, primary wins:
     * <ol>
     * <li><b>Primary</b>: the subject of a {@code Table + CREATE} relation — the shape plain
     *     CREATE TABLE, LIKE, AS SELECT, IF NOT EXISTS, TEMPORARY etc. all produce.</li>
     * <li><b>Fallback</b>: the {@code Table} target of an {@code Index + CREATE} relation. When
     *     the CREATE TABLE carries an explicit index (named {@code KEY}/{@code INDEX}/
     *     {@code UNIQUE KEY}, {@code FULLTEXT}, {@code SPATIAL}, prefix index, {@code USING}
     *     clause), {@code MyBehaviorRelationAssembler.assembleIndexRelation} consumes the table
     *     reference as the index carrier and the primary relation never appears. The index
     *     relation's target still points at the created table, so we recover it from there.</li>
     * </ol>
     * Existence probing and statement-position bookkeeping stay in the caller; this method is
     * pure path extraction and never touches the database.
     */
    static List<String> collectCreatedTablePaths(List<BehaviorRelation> relations) {
        if (relations == null || relations.isEmpty()) {
            return List.of();
        }
        List<String> primary = new ArrayList<>();
        for (BehaviorRelation relation : relations) {
            if (relation == null || relation.getAction() != BehaviorAction.CREATE) {
                continue;
            }
            BehaviorObject subject = relation.getSubject();
            if (subject == null || subject.getObjectType() != TargetType.Table) {
                continue;
            }
            String path = normalizeTablePath(subject.getObjectPath());
            if (path != null && !primary.contains(path)) {
                primary.add(path);
            }
        }
        if (!primary.isEmpty()) {
            return primary;
        }
        List<String> fallback = new ArrayList<>();
        for (BehaviorRelation relation : relations) {
            if (relation == null || relation.getAction() != BehaviorAction.CREATE) {
                continue;
            }
            BehaviorObject subject = relation.getSubject();
            if (subject == null || subject.getObjectType() != TargetType.Index) {
                continue;
            }
            for (BehaviorObject target : relation.getTarget()) {
                if (target == null || target.getObjectType() != TargetType.Table) {
                    continue;
                }
                String path = normalizeTablePath(target.getObjectPath());
                if (path != null && !fallback.contains(path)) {
                    fallback.add(path);
                }
            }
        }
        return fallback;
    }

    /** A DROP / RENAME inside the same ticket ends the "new table" window for the old name. */
    private void forgetCreatedTables(SplitScript script, DataSourceConfig dsConfig, AnalysisQueryOptions options,
                                     Map<Integer, QueryRequest> requestCache, Map<String, Integer> createdTables) {
        if (createdTables.isEmpty()) {
            return;
        }
        QueryRequest request = parseRequest(script, dsConfig, options, requestCache);
        if (request == null || request.getRelations() == null) {
            return;
        }
        for (BehaviorRelation relation : request.getRelations()) {
            if (relation == null || relation.getSubject() == null || relation.getSubject().getObjectType() != TargetType.Table) {
                continue;
            }
            BehaviorAction action = relation.getAction();
            if (action != BehaviorAction.DROP && action != BehaviorAction.RENAME) {
                continue;
            }
            createdTables.remove(normalizeTablePath(relation.getSubject().getObjectPath()));
        }
    }

    /** One ALTER TABLE ADD COLUMN of this ticket, tied to its 1-based exec_order position. */
    record AddedColumns(int stmtIndex, Set<String> columns) {
    }

    /**
     * Moves the create/added-column windows from the old table name to the new one. Both rename
     * spellings are covered:
     * <ul>
     * <li>{@code RENAME TABLE a TO b[, c TO d]} — the behavior relations carry RENAME subject→target
     *     pairs;</li>
     * <li>{@code ALTER TABLE a RENAME [TO|AS] b} — the ALTER form produces no RENAME relation pair
     *     (only Table + ALTER), so the new name is read from the statement text.</li>
     * </ul>
     * Without this, a later DML into the renamed table is EXPLAINed against a name the database
     * does not know yet and fails as "table doesn't exist", while the old name would stay exempt.
     */
    private void renameTrackedTables(SplitScript script, DataSourceConfig dsConfig, AnalysisQueryOptions options,
                                     Map<Integer, QueryRequest> requestCache,
                                     Map<String, Integer> createdTables, Map<String, List<AddedColumns>> addedColumns) {
        if (createdTables.isEmpty() && addedColumns.isEmpty()) {
            return;
        }
        boolean moved = false;
        QueryRequest request = parseRequest(script, dsConfig, options, requestCache);
        if (request != null && request.getRelations() != null) {
            for (BehaviorRelation relation : request.getRelations()) {
                if (relation == null || relation.getAction() != BehaviorAction.RENAME) {
                    continue;
                }
                BehaviorObject subject = relation.getSubject();
                if (subject == null || subject.getObjectType() != TargetType.Table) {
                    continue;
                }
                for (BehaviorObject target : relation.getTarget()) {
                    if (target == null || target.getObjectType() != TargetType.Table) {
                        continue;
                    }
                    moveTrackedTable(createdTables, addedColumns, subject.getObjectPath(), target.getObjectPath());
                    moved = true;
                }
            }
        }
        if (!moved) {
            String from = alterTargetTable(script.getScript());
            String to = renamedTableName(script.getScript());
            if (from != null && to != null) {
                moveTrackedTable(createdTables, addedColumns, from, to);
            }
        }
    }

    static void moveTrackedTable(Map<String, Integer> createdTables, Map<String, List<AddedColumns>> addedColumns,
                                 String fromPath, String toPath) {
        String from = leafName(normalizeTablePath(fromPath));
        String to = leafName(normalizeTablePath(toPath));
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        for (String key : new ArrayList<>(createdTables.keySet())) {
            if (!from.equals(leafName(key))) {
                continue;
            }
            Integer createdAt = createdTables.remove(key);
            String prefix = key.substring(0, key.length() - from.length());
            createdTables.merge(prefix + to, createdAt, Math::min);
        }
        List<AddedColumns> moved = addedColumns.remove(from);
        if (moved != null) {
            addedColumns.computeIfAbsent(to, key -> new ArrayList<>()).addAll(moved);
        }
    }

    /** Quoted (`x`, "x", [x]) or bare identifier. */
    private static final String  QIDENT              = "(?:`[^`]+`|\"[^\"]+\"|\\[[^\\]]+\\]|[\\w$]+)";

    private static final java.util.regex.Pattern ALTER_TABLE_HEAD = java.util.regex.Pattern.compile(
        "ALTER\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?(" + QIDENT + ")(?:\\s*\\.\\s*(" + QIDENT + "))?", java.util.regex.Pattern.CASE_INSENSITIVE);

    // The trailing lookahead keeps `ADD COLUMN (a INT, ...)` out of this flat pattern: without it,
    // the COLUMN keyword itself is captured as the column name after the optional group backtracks.
    private static final java.util.regex.Pattern ADD_COLUMN = java.util.regex.Pattern.compile(
        "\\bADD\\s+(?:COLUMN\\s+)?(?:IF\\s+NOT\\s+EXISTS\\s+)?(" + QIDENT + ")(?![\\w$])(?!\\s*\\()", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern DROP_COLUMN = java.util.regex.Pattern.compile(
        "\\bDROP\\s+(?:COLUMN\\s+)?(" + QIDENT + ")", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern CHANGE_COLUMN = java.util.regex.Pattern.compile(
        "\\bCHANGE\\s+(?:COLUMN\\s+)?(" + QIDENT + ")\\s+(" + QIDENT + ")", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern RENAME_COLUMN = java.util.regex.Pattern.compile(
        "\\bRENAME\\s+COLUMN\\s+(" + QIDENT + ")\\s+TO\\s+(" + QIDENT + ")", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * The new table name of {@code ALTER TABLE old RENAME [TO|AS] new}. The trailing end/comma/semicolon
     * lookahead keeps {@code RENAME COLUMN c TO d} / {@code RENAME INDEX i TO j} from matching.
     */
    private static final java.util.regex.Pattern RENAME_TABLE_TARGET = java.util.regex.Pattern.compile(
        "\\bRENAME\\s+(?:(?:TO|AS)\\s+)?(" + QIDENT + ")\\s*(?=$|,|;)", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern SQL_BLOCK_COMMENT  = java.util.regex.Pattern.compile("/\\*.*?\\*/", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern SQL_STRING_LITERAL = java.util.regex.Pattern.compile("'(?:[^'\\\\]|\\\\.)*'", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern SQL_LINE_COMMENT   = java.util.regex.Pattern.compile("--[^\\n]*");
    private static final java.util.regex.Pattern SQL_HASH_COMMENT   = java.util.regex.Pattern.compile("#[^\\n]*");

    /**
     * Words after ADD/DROP that denote a non-column ALTER clause (index/constraint/partition…).
     * Misreading them as column names would end a rescue window that must stay open — or rescue
     * a statement that references a genuinely missing column.
     */
    private static final Set<String> NON_COLUMN_KEYWORDS = Set.of(
        "INDEX", "KEY", "CONSTRAINT", "PRIMARY", "UNIQUE", "FULLTEXT", "SPATIAL",
        "FOREIGN", "CHECK", "PARTITION", "CHARACTER", "DEFAULT");

    /**
     * Records the columns a ticket ALTER TABLE introduces (and ends the window for columns it
     * drops or renames). Parsing is regex-based and deliberately conservative: an ALTER shape it
     * does not understand contributes nothing, so its later DML keeps the normal FAIL path.
     */
    static void trackAddedColumns(SplitScript script, Map<String, List<AddedColumns>> addedColumns) {
        String table = alterTargetTable(script.getScript());
        if (table == null) {
            return;
        }
        int stmtIndex = (int) script.getIndex() + 1;
        List<AddedColumns> additions = addedColumns.computeIfAbsent(table, key -> new ArrayList<>());

        Set<String> added = addedColumnNames(script.getScript());
        if (!added.isEmpty()) {
            additions.add(new AddedColumns(stmtIndex, added));
        }
        for (String dropped : columnNames(DROP_COLUMN, script.getScript())) {
            removeColumn(additions, dropped);
        }
        moveColumns(CHANGE_COLUMN, script.getScript(), additions, stmtIndex);
        moveColumns(RENAME_COLUMN, script.getScript(), additions, stmtIndex);
        if (additions.isEmpty()) {
            addedColumns.remove(table);
        }
    }

    /** A DROP / RENAME TABLE ends the added-column window for the old table name. */
    private void forgetAddedColumns(SplitScript script, DataSourceConfig dsConfig, AnalysisQueryOptions options,
                                    Map<Integer, QueryRequest> requestCache, Map<String, List<AddedColumns>> addedColumns) {
        if (addedColumns.isEmpty()) {
            return;
        }
        QueryRequest request = parseRequest(script, dsConfig, options, requestCache);
        if (request == null || request.getRelations() == null) {
            return;
        }
        for (BehaviorRelation relation : request.getRelations()) {
            if (relation == null || relation.getSubject() == null || relation.getSubject().getObjectType() != TargetType.Table) {
                continue;
            }
            addedColumns.remove(leafName(normalizeTablePath(relation.getSubject().getObjectPath())));
        }
    }

    /** Target table leaf name of an ALTER TABLE, lowercase; null when the statement is not one. */
    static String alterTargetTable(String alterSql) {
        java.util.regex.Matcher head = ALTER_TABLE_HEAD.matcher(stripSqlNoise(alterSql));
        if (!head.find()) {
            return null;
        }
        String table = unquoteIdentifier(head.group(2) != null ? head.group(2) : head.group(1));
        return StringUtils.isBlank(table) ? null : table.toLowerCase(Locale.ROOT);
    }

    /**
     * The new table name of {@code ALTER TABLE old RENAME [TO|AS] new}, lowercase; null when the
     * statement is not an ALTER TABLE rename (the multi-table {@code RENAME TABLE a TO b} form is
     * covered by the behavior relations instead).
     */
    static String renamedTableName(String alterSql) {
        if (StringUtils.isBlank(alterSql)) {
            return null;
        }
        String sql = stripSqlNoise(alterSql);
        if (!ALTER_TABLE_HEAD.matcher(sql).find()) {
            return null;
        }
        java.util.regex.Matcher matcher = RENAME_TABLE_TARGET.matcher(sql);
        if (!matcher.find()) {
            return null;
        }
        String name = unquoteIdentifier(matcher.group(1));
        return StringUtils.isBlank(name) ? null : name.toLowerCase(Locale.ROOT);
    }

    /** Lowercase names of the columns an ALTER TABLE adds. */
    static Set<String> addedColumnNames(String alterSql) {
        String sql = stripSqlNoise(alterSql);
        Set<String> names = columnNames(ADD_COLUMN, sql);
        names.addAll(parenthesizedAddedColumnNames(sql));
        return names;
    }

    /**
     * {@code ADD [COLUMN] (c1 TYPE, c2 TYPE, ...)} — MySQL's parenthesized column list, which the
     * flat ADD pattern cannot see (the first token after ADD is "("). Each top-level element's
     * leading identifier is the column name; nested parens (DECIMAL(10,2)) and quoted identifiers
     * are handled by the depth/quote-aware split.
     */
    private static final java.util.regex.Pattern ADD_COLUMN_LIST = java.util.regex.Pattern.compile(
        "\\bADD\\s+(?:COLUMN\\s+)?\\(", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static Set<String> parenthesizedAddedColumnNames(String sql) {
        Set<String> names = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher matcher = ADD_COLUMN_LIST.matcher(sql);
        while (matcher.find()) {
            int open = matcher.end() - 1;
            int close = matchingParen(sql, open);
            if (close < 0) {
                continue;
            }
            for (String element : splitTopLevel(sql.substring(open + 1, close))) {
                java.util.regex.Matcher name = java.util.regex.Pattern.compile("^\\s*(" + QIDENT + ")").matcher(element);
                if (name.find()) {
                    String column = columnName(name.group(1));
                    if (column != null) {
                        names.add(column);
                    }
                }
            }
        }
        return names;
    }

    private static int matchingParen(String sql, int open) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '`' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static List<String> splitTopLevel(String body) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        char quote = 0;
        int start = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '`' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(body.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(body.substring(start));
        return parts;
    }

    private static Set<String> columnNames(java.util.regex.Pattern pattern, String alterSql) {
        Set<String> names = new java.util.LinkedHashSet<>();
        java.util.regex.Matcher matcher = pattern.matcher(stripSqlNoise(alterSql));
        while (matcher.find()) {
            String name = columnName(matcher.group(1));
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    private static void moveColumns(java.util.regex.Pattern pattern, String alterSql, List<AddedColumns> additions, int stmtIndex) {
        java.util.regex.Matcher matcher = pattern.matcher(stripSqlNoise(alterSql));
        while (matcher.find()) {
            String from = columnName(matcher.group(1));
            String to = columnName(matcher.group(2));
            if (to == null) {
                continue;
            }
            if (from != null) {
                removeColumn(additions, from);
            }
            // The new name exists only after this ALTER, so it joins the rescue set at this position.
            additions.add(new AddedColumns(stmtIndex, new java.util.LinkedHashSet<>(Set.of(to))));
        }
    }

    private static void removeColumn(List<AddedColumns> additions, String column) {
        additions.forEach(entry -> entry.columns().remove(column));
        additions.removeIf(entry -> entry.columns().isEmpty());
    }

    private static String columnName(String raw) {
        String value = unquoteIdentifier(raw);
        if (StringUtils.isBlank(value)) {
            return null;
        }
        // The keyword filter only applies to BARE words: `key` / `index` / `primary` are legal
        // quoted column names, and dropping them would make a later DML referencing the column
        // fail as "unknown column" even though this ticket adds it.
        if (!isQuotedIdentifier(raw) && NON_COLUMN_KEYWORDS.contains(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static boolean isQuotedIdentifier(String raw) {
        if (raw == null) {
            return false;
        }
        String value = raw.trim();
        if (value.length() < 2) {
            return false;
        }
        char first = value.charAt(0);
        char last = value.charAt(value.length() - 1);
        return (first == '`' && last == '`') || (first == '"' && last == '"') || (first == '[' && last == ']');
    }

    private static String unquoteIdentifier(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.length() > 1) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '`' && last == '`') || (first == '"' && last == '"') || (first == '[' && last == ']')) {
                value = value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    private static String stripSqlNoise(String sql) {
        if (StringUtils.isBlank(sql)) {
            return "";
        }
        String value = SQL_BLOCK_COMMENT.matcher(sql).replaceAll(" ");
        value = SQL_STRING_LITERAL.matcher(value).replaceAll("''");
        value = SQL_LINE_COMMENT.matcher(value).replaceAll(" ");
        return SQL_HASH_COMMENT.matcher(value).replaceAll(" ");
    }

    /**
     * True when the database rejected this statement ONLY because it names a column that an
     * EARLIER ALTER TABLE of this ticket adds to a table the statement touches. The column exists
     * by the time the statement runs, so this is a timing artifact of validating against the
     * current schema — not proof that the statement cannot execute. Everything else (unknown
     * table, syntax error, unknown column this ticket does not add) keeps the hard FAIL.
     */
    static boolean namesColumnAddedEarlier(String failure, QueryRequest request, int stmtIndex,
                                           Map<String, List<AddedColumns>> addedColumns) {
        if (addedColumns.isEmpty() || !isColumnNotFoundError(failure) || request == null || request.getRelations() == null) {
            return false;
        }
        Set<String> columns = new java.util.HashSet<>();
        for (BehaviorRelation relation : request.getRelations()) {
            if (relation == null) {
                continue;
            }
            // Both sides count: the write subject (INSERT/UPDATE target) and the read sources
            // (INSERT ... SELECT / UPDATE ... JOIN). A source table altered earlier has the same
            // not-yet-applied column problem as the write target.
            collectEarlierAddedColumns(relation.getSubject(), addedColumns, stmtIndex, columns);
            for (BehaviorObject target : relation.getTarget()) {
                collectEarlierAddedColumns(target, addedColumns, stmtIndex, columns);
            }
        }
        if (columns.isEmpty()) {
            return false;
        }
        String lower = failure.toLowerCase(Locale.ROOT);
        for (String column : columns) {
            if (containsIdentifier(lower, column)) {
                return true;
            }
        }
        return false;
    }

    private static void collectEarlierAddedColumns(BehaviorObject object, Map<String, List<AddedColumns>> addedColumns,
                                                   int stmtIndex, Set<String> columns) {
        if (object == null || object.getObjectType() != TargetType.Table) {
            return;
        }
        String table = leafName(normalizeTablePath(object.getObjectPath()));
        List<AddedColumns> additions = table == null ? null : addedColumns.get(table);
        if (additions == null) {
            return;
        }
        for (AddedColumns addition : additions) {
            if (addition.stmtIndex() < stmtIndex) {
                columns.addAll(addition.columns());
            }
        }
    }

    private static boolean containsIdentifier(String text, String identifier) {
        int from = 0;
        while (true) {
            int at = text.indexOf(identifier, from);
            if (at < 0) {
                return false;
            }
            int after = at + identifier.length();
            boolean leftOk = at == 0 || !isIdentifierChar(text.charAt(at - 1));
            boolean rightOk = after >= text.length() || !isIdentifierChar(text.charAt(after));
            if (leftOk && rightOk) {
                return true;
            }
            from = at + 1;
        }
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * True when the message is the database's column-not-found verdict (as opposed to a table,
     * syntax, permission or timeout error). Only these can be explained by a not-yet-applied
     * ADD COLUMN of the same ticket.
     */
    static boolean isColumnNotFoundError(String message) {
        if (!isExecutionBlockingError(message)) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("unknown column") || lower.contains("invalid column name")
            || lower.contains("ora-00904") || lower.contains("sql0206n")) {
            return true;
        }
        return lower.contains("column") && lower.contains("does not exist");
    }

    /**
     * True when every write target of the statement is a table this SQL created earlier and that
     * did not exist at precheck time. Any write target outside that set (or unknown) keeps the
     * statement on the normal validation path.
     */
    boolean writesOnlyCreatedTables(QueryRequest request, Map<String, Integer> createdTables, int stmtIndex) {
        return writesOnlyCreatedTables(request, createdTables, stmtIndex, null, null, null);
    }

    /**
     * Ticket-path variant with lazy, memoized existence probing: a write target is skippable only
     * when this SQL created it earlier AND it does not exist in the database yet. The probe is
     * fail-closed (an error keeps the table on the normal validation path) and runs at most once
     * per table per walk; a table that no DML writes is never probed at all.
     */
    boolean writesOnlyCreatedTables(QueryRequest request, Map<String, Integer> createdTables, int stmtIndex,
                                    DmDsDO dsDO, DsLevels dsLevels, Map<String, Boolean> existenceCache) {
        if (createdTables.isEmpty() || request == null || request.getRelations() == null) {
            return false;
        }
        int writes = 0;
        for (BehaviorRelation relation : request.getRelations()) {
            if (relation == null || relation.getSubject() == null
                || relation.getSubject().getObjectType() != TargetType.Table
                || !isWriteAction(relation.getAction())) {
                continue;
            }
            writes++;
            String path = normalizeTablePath(relation.getSubject().getObjectPath());
            Integer createdAt = path == null ? null : createdTables.get(path);
            if (createdAt == null || createdAt >= stmtIndex) {
                return false;
            }
            if (dsDO != null && existenceCache != null
                && existenceCache.computeIfAbsent(path, key -> tableExists(dsDO, dsLevels, key))) {
                // The table already exists: its DML touches real data and keeps the normal
                // EXPLAIN validation (the pre-existing "existing table is never skipped" rule).
                return false;
            }
        }
        return writes > 0;
    }

    static boolean isCreateTable(Set<SplitQueryType> types) {
        // CREATE TABLE ... SELECT / LIKE / plain all classify as CREATE_TABLE.
        return types != null && types.contains(SplitQueryType.CREATE_TABLE);
    }

    static boolean isWriteAction(BehaviorAction action) {
        return action == BehaviorAction.INSERT || action == BehaviorAction.UPDATE
            || action == BehaviorAction.DELETE || action == BehaviorAction.MERGE
            || action == BehaviorAction.REPLACE;
    }

    private boolean tableExists(DmDsDO dsDO, DsLevels dsLevels, String normalizedPath) {
        String leaf = leafName(normalizedPath);
        if (leaf == null) {
            return true;
        }
        try {
            Value value = dsSchemaService.realTimeFetchSelectObject(dsDO, dsLevels.levelsParam(), leaf);
            return value instanceof RdbTable;
        } catch (Exception e) {
            log.debug("[SqlRowEstimator] table existence probe failed for {}, keep normal validation", leaf, e);
            return true;
        }
    }

    static String normalizeTablePath(String objectPath) {
        if (StringUtils.isBlank(objectPath)) {
            return null;
        }
        String normalized = objectPath.replace("`", "").replace("\"", "").replace("[", "").replace("]", "")
            .trim().toLowerCase(Locale.ROOT);
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized.isEmpty() ? null : normalized;
    }

    static String leafName(String normalizedPath) {
        int slash = normalizedPath.lastIndexOf('/');
        return slash < 0 ? normalizedPath : normalizedPath.substring(slash + 1);
    }

    private StatementEstimate estimateOneStatement(
        SplitScript script, QueryRequest request, DataSourceConfig dsConfig, DsLevels dsLevels,
        ExplainPlanSpi explainSpi, RewriteSpi rewriteSpi, SqlParserParameters parameters,
        String ownerUid, long dsId, ExplainSession explainSession) {

        if (request == null) {
            return StatementEstimate.unavailable();
        }

        // INSERT with literal rows → use BehaviorRelation.getInsertRows
        if (hasInsertStatement(request.getRelations())) {
            ExplainPlan plan = explainSpi.analyze(Collections.emptyList(), request.getRelations());
            return new StatementEstimate(extractEstimatedRows(request.getRelations(), plan), null);
        }

        // UPDATE/DELETE → native EXPLAIN
        boolean supportsNativeExplain = explainSpi.supportByQueryType(request.getQueryTypes());
        if (!supportsNativeExplain) {
            log.debug("[SqlRowEstimator] EXPLAIN not supported for types {} on stmt index={}", request.getQueryTypes(), script.getIndex());
            return StatementEstimate.unavailable();
        }
        if (rewriteSpi == null) {
            return StatementEstimate.unavailable();
        }

        // Rewrite to EXPLAIN query
        RewriteContext rewriteContext = new RewriteContext();
        rewriteContext.setParameters(parameters);
        String explainQuery;
        try {
            explainQuery = rewriteSpi.rewriteToExplain(request.getQueryId(), request.getQueryBody(), rewriteContext);
        } catch (Exception e) {
            log.debug("[SqlRowEstimator] rewriteToExplain failed for stmt index={}", script.getIndex(), e);
            return StatementEstimate.unavailable();
        }
        if (StringUtils.isBlank(explainQuery)) {
            return StatementEstimate.unavailable();
        }

        // Build EXPLAIN request
        SessionSpi sessionSpi = PluginManager.findSessionSpi(dsConfig.getDataSourceType());
        QueryRequest explainRequest = sessionSpi.createQueryRequest(dsConfig);
        explainRequest.setIndex(request.getIndex());
        explainRequest.setQueryId(sessionSpi.newQueryId());
        explainRequest.setQueryBody(explainQuery);
        explainRequest.setQueryArgs(request.getQueryArgs());
        explainRequest.setBodyStartCodeLine(request.getBodyStartCodeLine());
        explainRequest.setQueryTypes(request.getQueryTypes());
        explainRequest.setRelations(request.getRelations());
        explainRequest.setDsType(request.getDsType());
        explainRequest.setRequester(Requester.TICKET);
        explainRequest.setUseExplain(true);
        explainRequest.getResultConf().setCacheResult(false);
        explainRequest.getResultConf().setReceiveMode(ReceiveMode.PAGE_FULL);
        explainRequest.getResultConf().setRefreshStatus(true);

        // Execute EXPLAIN with timeout (the group's shared session is created lazily)
        if (explainSession.sessionId == null) {
            if (explainSession.creationFailed) {
                return StatementEstimate.unavailable(); // one failed session creation ends the walk's EXPLAIN path
            }
            explainSession.sessionId = createExplainSession(ownerUid, dsConfig, dsLevels);
            if (explainSession.sessionId == null) {
                explainSession.creationFailed = true;
                return StatementEstimate.unavailable();
            }
        }
        return executeExplainWithTimeout(ownerUid, explainSession, explainRequest, explainSpi, request.getRelations(), dsId);
    }

    private StatementEstimate executeExplainWithTimeout(
        String ownerUid, ExplainSession explainSession, QueryRequest explainRequest,
        ExplainPlanSpi explainSpi, List<BehaviorRelation> relations, long dsId) {

        Future<StatementEstimate> future = timeoutExecutor.submit(() -> {
            String sessionId = explainSession.sessionId;
            if (sessionId == null) {
                return StatementEstimate.unavailable();
            }
            // The precheck EXPLAIN hits the database too — record it (row first: SQL_END only updates by queryId).
            auditService.prepareAudit(dsId, ownerUid, explainRequest);
            ResultList resultList = queryService.syncExecuteQuery(ownerUid, sessionId, explainRequest);
            List<Result> rawResults = resultList == null ? Collections.emptyList() : resultList.getResultList();
            Result failure = rawResults.stream().filter(value -> {
                if (!value.isSuccess()) {
                    return true;
                }
                return value instanceof ResultMessage message && message.getLevel() == MessageLevel.Error;
            }).findFirst().orElse(null);
            if (failure != null) {
                // The message is the database's own verdict on the EXPLAIN — the precheck
                // uses it to reject statements that cannot execute at all (unknown column /
                // syntax error), instead of silently degrading to the table-size fallback.
                log.debug("[SqlRowEstimator] EXPLAIN returned failure: {}", failure.getMessage());
                return new StatementEstimate(null, failure.getMessage());
            }
            ExplainPlan plan = explainSpi.analyze(rawResults, relations);
            return new StatementEstimate(extractEstimatedRows(relations, plan), null);
        });

        try {
            return future.get(EXPLAIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            // The shared session may still be executing the timed-out query — discard it so the
            // next statement gets a clean one instead of inheriting a stuck connection.
            closeSession(ownerUid, explainSession.sessionId);
            explainSession.sessionId = null;
            log.debug("[SqlRowEstimator] EXPLAIN timed out after {}s", EXPLAIN_TIMEOUT_SECONDS);
            return StatementEstimate.unavailable();
        } catch (Exception e) {
            log.debug("[SqlRowEstimator] EXPLAIN execution failed", e);
            return StatementEstimate.unavailable();
        }
    }

    private String createExplainSession(String ownerUid, DataSourceConfig dsConfig, DsLevels dsLevels) {
        try {
            SessionContextDTO sessionContext = DmDsUtils.createSessionCtx(dsConfig, dsLevels.levelsParam());
            sessionContext.setSessionId(UUID.randomUUID().toString().replace("-", ""));
            sessionContext.setRdbAutoCommit(false);
            sessionContext.setRdbReadOnly(false);
            return queryService.createSession(ownerUid, dsLevels, sessionContext);
        } catch (Exception e) {
            log.warn("[SqlRowEstimator] createExplainSession failed", e);
            return null;
        }
    }

    private void closeSession(String ownerUid, String sessionId) {
        if (sessionId == null) {
            return;
        }
        try {
            queryService.rollbackSession(ownerUid, sessionId);
        } catch (RuntimeException e) {
            log.debug("[SqlRowEstimator] rollback session failed", e);
        }
        try {
            queryService.closeSession(ownerUid, sessionId);
        } catch (RuntimeException e) {
            log.debug("[SqlRowEstimator] close session failed", e);
        }
    }

    // ==================== Helpers (mirrors DmlExplainPreInitHandler) ====================

    private static ExplainPlanSpi findExplainSpi(DataSourceConfig dsConfig) {
        if (dsConfig == null || dsConfig.getDataSourceType() == null) {
            return null;
        }
        DsPluginInfo dsPlugin = PluginManager.findDsPlugin(dsConfig.getDataSourceType());
        List<ExplainPlanSpi> explains = dsPlugin == null ? Collections.emptyList() : dsPlugin.findSpi(ExplainPlanSpi.class);
        return explains.isEmpty() ? null : explains.get(0);
    }

    /**
     * SQL-invalidity families of a database EXPLAIN error (case-insensitive message fragments).
     * Deliberately conservative: only errors that prove the statement itself cannot execute
     * (unknown column/table/database, syntax error, ambiguous reference). Permission, timeout,
     * connection and unsupported-EXPLAIN failures do NOT match and keep the degradation contract.
     */
    private static final List<String> EXECUTION_BLOCKING_ERRORS = List.of(
        "unknown column",              // MySQL 1054
        "unknown table",               // MySQL 1051
        "unknown database",            // MySQL 1049
        "sql syntax",                  // MySQL 1064 "You have an error in your SQL syntax"
        "is ambiguous",                // MySQL 1052
        "invalid use of",              // MySQL 1111 / PG
        "doesn't exist",               // MySQL 1146 "Table ... doesn't exist"
        "does not exist",              // PG 42P01/42703 "relation/column ... does not exist"
        "syntax error",                // PG 42601
        "ambiguous column",            // PG 42702
        "invalid reference to from-clause entry", // PG 42P01-adjacent
        "missing from-clause entry",   // PG
        "invalid column name",         // SQL Server 207
        "incorrect syntax near",       // SQL Server 102
        "invalid object name",         // SQL Server 208
        "ora-00904",                   // Oracle invalid identifier
        "ora-00942",                   // Oracle table or view does not exist
        "ora-00933",                   // Oracle SQL command not properly ended
        "ora-00936",                   // Oracle missing expression
        "ora-00918",                   // Oracle column ambiguously defined
        "sql0104n",                    // DB2 unexpected token
        "sql0204n",                    // DB2 undefined name
        "sql0206n");                   // DB2 undefined column

    /** Does this database error prove the statement cannot execute as written? */
    public static boolean isExecutionBlockingError(String message) {
        if (StringUtils.isBlank(message)) {
            return false;
        }
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        for (String marker : EXECUTION_BLOCKING_ERRORS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Scale-cap decision of the submit precheck: returns true when a DML statement must be recorded
     * as deferred (not analyzed, not EXPLAINed) because the walk already reached the statement cap
     * or the statement alone exceeds the per-statement byte cap. Non-positive / MAX_VALUE caps are
     * disabled.
     */
    static boolean isBeyondEstimationLimits(SplitScript script, int estimatedSoFar, int maxStatements, long maxStatementBytes) {
        boolean countCapped = maxStatements > 0 && maxStatements != Integer.MAX_VALUE;
        if (countCapped && estimatedSoFar >= maxStatements) {
            return true;
        }
        boolean sizeCapped = maxStatementBytes > 0 && maxStatementBytes != Long.MAX_VALUE;
        if (!sizeCapped) {
            return false;
        }
        String sql = script.getScript();
        long bytes = sql == null ? 0L : sql.getBytes(StandardCharsets.UTF_8).length;
        return bytes > maxStatementBytes;
    }

    private static boolean isDml(Set<SplitQueryType> queryTypes) {
        return queryTypes != null && (queryTypes.contains(SplitQueryType.INSERT)
            || queryTypes.contains(SplitQueryType.UPDATE)
            || queryTypes.contains(SplitQueryType.DELETE)
            || queryTypes.contains(SplitQueryType.MERGE));
    }

    private static boolean hasInsertStatement(List<BehaviorRelation> relations) {
        if (relations == null || relations.isEmpty()) {
            return false;
        }
        List<BehaviorRelation> writes = relations.stream().filter(r -> {
            return r != null && ExplainPlanSpi.AFFECTED_ROW_ACTIONS.contains(r.getAction());
        }).toList();
        return !writes.isEmpty() && writes.stream().allMatch(r -> r.getInsertRows() != null);
    }

    static Long extractEstimatedRows(List<BehaviorRelation> relations, ExplainPlan plan) {
        if (relations == null || relations.isEmpty()) {
            return null;
        }
        List<String> subjects = new ArrayList<>();
        for (BehaviorRelation relation : relations) {
            if (relation == null || !ExplainPlanSpi.AFFECTED_ROW_ACTIONS.contains(relation.getAction())) {
                continue;
            }
            if (relation.getSubject() != null && relation.getSubject().getObjectPath() != null) {
                subjects.add(relation.getSubject().getObjectPath());
            }
        }
        return estimateForSubjects(subjects, plan);
    }

    /**
     * Sum the EXPLAIN node estimates belonging to the given behavior subject paths. Exact path
     * first. The two sides do not always agree on the spelling: the behavior side builds a full
     * resource path ("/db/table/") while a native EXPLAIN node may carry just the relation name
     * (MySQL's "table" column, PG's "Seq Scan on t" line) — exact-only matching made every native
     * UPDATE/DELETE unestimated, which then fell back to information_schema TABLE_ROWS (a
     * notoriously stale InnoDB estimate). Fall back to the last path segment; multiple matching
     * nodes are summed.
     */
    public static Long estimateForSubjects(List<String> subjects, ExplainPlan plan) {
        if (subjects == null || subjects.isEmpty() || plan == null || plan.getNodes() == null) {
            return null;
        }
        List<String> present = subjects.stream().filter(java.util.Objects::nonNull).toList();
        if (present.isEmpty()) {
            return null;
        }
        List<Double> estimates = estimateNodes(plan, present, true);
        if (estimates.isEmpty()) {
            estimates = estimateNodes(plan, present, false);
        }
        if (estimates.isEmpty()) {
            return null;
        }
        return Math.round(estimates.stream().mapToDouble(Double::doubleValue).sum());
    }

    private static List<Double> estimateNodes(ExplainPlan plan, List<String> subjects, boolean exact) {
        return plan.getNodes().stream()
            .filter(node -> matchesSubject(node.getObjectPath(), subjects, exact))
            .map(ExplainPlanNode::getEstimatedRows)
            .filter(java.util.Objects::nonNull)
            .toList();
    }

    private static boolean matchesSubject(String nodePath, List<String> subjects, boolean exact) {
        if (nodePath == null) {
            return false;
        }
        if (exact) {
            return subjects.contains(nodePath);
        }
        String nodeName = lastPathSegment(nodePath);
        return nodeName != null && subjects.stream().anyMatch(subject -> nodeName.equalsIgnoreCase(lastPathSegment(subject)));
    }

    private static String lastPathSegment(String path) {
        if (path == null) {
            return null;
        }
        String trimmed = path.replace("`", "").replace("\"", "").trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return null;
        }
        String tail = trimmed.substring(trimmed.lastIndexOf('/') + 1);
        int dot = tail.lastIndexOf('.');
        if (dot >= 0) {
            tail = tail.substring(dot + 1);
        }
        return tail.isEmpty() ? null : tail;
    }

    /**
     * Estimation result: total rows + whether any were estimated.
     * <p>
     * B7 additive third component: the PER-STATEMENT estimates (1-based exec_order domain, R11)
     * consumed by the DML batch marking seam's per-statement threshold decision — null entry =
     * that statement's EXPLAIN was unavailable (the seam falls back to the probed table rows).
     * {@code perStatement} is null on {@link #unknown()} (no statement was estimated) and empty
     * on {@link #empty()} (no DML at all); the legacy two-component contract
     * ({@code estimatedRows}/{@code rowsEstimated}) is byte-identical for every existing consumer.
     */
    public record EstimationResult(Long estimatedRows, boolean rowsEstimated, List<StmtEstimation> perStatement) {
        public static EstimationResult unknown() {
            return new EstimationResult(null, false, null);
        }

        public static EstimationResult empty() {
            return new EstimationResult(0L, true, java.util.Collections.emptyList());
        }
    }

    /**
     * One DML statement's EXPLAIN estimate (B7 additive).
     *
     * @param stmtIndex 1-based position in the exec_order domain (SplitScript.index + 1 — R11;
     *                  NEVER the 0-based precheck preview index)
     * @param rows      estimated affected rows; null when this statement's estimation was
     *                  unavailable (unsupported / failed / timed out — the degradation contract)
     * @param failure   the database's EXPLAIN error text when the server REJECTED the statement
     *                  (null for unavailable-but-not-rejected: timeout, unsupported, session
     *                  failure). Consumed by precheck to reject statements that cannot execute.
     * @param deferred  estimation was skipped by the precheck scale caps (statement count or
     *                  per-statement size) — distinct from {@code skipped}, which means "depends
     *                  on an object this ticket introduces"; surface it separately.
     * @param skipped   validation was skipped because the statement depends on an object this ticket
     *                  introduces (a new table it writes, or a new column an earlier ALTER adds);
     *                  surfaced in {@code precheckSkippedStatements}, never a FAIL by itself
     */
    public record StmtEstimation(int stmtIndex, Long rows, String failure, boolean skipped, boolean deferred) {

        public StmtEstimation(int stmtIndex, Long rows) {
            this(stmtIndex, rows, null, false, false);
        }

        public StmtEstimation(int stmtIndex, Long rows, String failure) {
            this(stmtIndex, rows, failure, false, false);
        }

        public StmtEstimation(int stmtIndex, Long rows, String failure, boolean skipped) {
            this(stmtIndex, rows, failure, skipped, false);
        }

        static StmtEstimation deferred(int stmtIndex) {
            return new StmtEstimation(stmtIndex, null, null, false, true);
        }
    }

    /** Mutable holder of the per-walk EXPLAIN session; null after a timeout invalidates it. */
    private static final class ExplainSession {

        private String      sessionId;
        /** A failed creation is not retried for the rest of the walk (avoids N doomed connect attempts). */
        private boolean     creationFailed;
    }

    /** Internal one-statement outcome: the estimate (nullable) + the database's rejection text. */
    private record StatementEstimate(Long rows, String failure) {

        static StatementEstimate unavailable() {
            return new StatementEstimate(null, null);
        }
    }
}
