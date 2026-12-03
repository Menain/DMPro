/*
 * Copyright 2026 杭州开云集致科技有限公司
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.clougence.clouddm.console.web.component.approval.handler;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.GlobalConfUtils;
import com.clougence.clouddm.api.sidecar.session.execute.ResultList;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.analysis.AnalysisQueryOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisFeature;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalService;
import com.clougence.clouddm.console.web.component.detectrule.SecRulesCheckResult;
import com.clougence.clouddm.console.web.component.approval.model.*;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.config.UserConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.execute.QueryService;
import com.clougence.clouddm.console.web.service.security.AuditService;
import com.clougence.clouddm.console.web.util.DmDsUtils;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.plugin.DsPluginInfo;
import com.clougence.clouddm.platform.plugin.PluginManager;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlan;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanNode;
import com.clougence.clouddm.sdk.execute.explain.ExplainPlanSpi;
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
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteContext;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.dslpaser.antlr.AntlerSyntaxException;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class DmlExplainPreInitHandler extends AbstractPreInitHandler {

    private static final int     DEFAULT_MAX_STATEMENT_MEGABYTES = 1;
    private static final long    BYTES_PER_MEGABYTE              = 1024L * 1024L;
    @Resource
    private ApprovalService      approvalService;
    @Resource
    private QueryAnalysisService queryAnalysisService;
    @Resource
    private QueryService         queryService;
    @Resource
    private AuditService         auditService;
    @Resource
    private DmDsConfigService    dmDsConfigService;
    @Resource
    private SystemDal            systemDal;
    @Resource
    private UserConfigService    userConfigService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.RiskAssessmentService riskAssessmentService;

    @Override
    protected String analysisType() {
        return ApprovalAnalysisStateMO.TYPE_DML_EXPLAIN;
    }

    @Override
    public int displayOrder() {
        return 3;
    }

    @Override
    protected void doHandle(PreInitContext context) throws IOException {
        DmlExplainStatistics statistics = new DmlExplainStatistics();
        List<DmlExplainResultMO> results = new ArrayList<>();
        context.writeResult(state -> {
            state.setDmlStatementCount(statistics.getDmlCount());
            state.setExecutedExplainCount(statistics.getExecutedCount());
            state.setSkippedBySizeLimit(statistics.getSkippedBySize());
            state.setSkippedByCountLimit(statistics.getSkippedByCount());
            state.setFailedExplainCount(statistics.getFailedCount());
            List<DmlExplainResultMO> sortedResults = new ArrayList<>(results);
            sortedResults.sort(Comparator.comparingLong(DmlExplainResultMO::getIndex));
            state.setExplainResults(sortedResults);
        });

        // C12 D-07 (design D2): this-round real per-statement types — collected by the split pass
        // below (zero extra analysis: the same iteration that picks the EXPLAIN candidates), so
        // the final write-back stops rebuilding signals from the deduplicated stored summary.
        List<Set<SplitQueryType>> actualStmtTypes = new ArrayList<>();

        File requestCache = this.createRequestCache(context);
        try {
            this.buildRequests(context, requestCache, statistics, actualStmtTypes);
            this.executeRequests(context, requestCache, statistics, results);
        } finally {
            try {
                Files.deleteIfExists(requestCache.toPath());
            } catch (IOException e) {
                log.warn("delete DML EXPLAIN request cache failed, path={}", requestCache, e);
            }
        }

        Long expectedAffectedRows = sumEstimatedAffectedRows(results);
        context.getApprovalDal().approvalMapper().updateExpectedAffectedRows(context.getApproval().getId(), expectedAffectedRows);

        // Risk level writeback (design D2: PRE_INIT completion → final level with rows).
        // Re-reads ticketInfo, re-assesses with estimatedRows, writes back final riskLevel/impactScope.
        writeBackFinalRiskLevel(context, expectedAffectedRows, actualStmtTypes);
    }

    /**
     * Null-preserving aggregation (task 10-11 M1; aligned with the v2 submit-writeback semantics
     * in GovTicketV2ServiceImpl): every per-statement estimate null (e.g. PG DML — the EXPLAIN SPI
     * deliberately excludes DML) or no DML result at all → null, NEVER a fake 0; partial nulls →
     * sum of the non-null estimates. The expected_affected_rows column is nullable — NULL keeps
     * "unknown" distinguishable from a true zero-row estimate. Rating behavior is unchanged:
     * levelByRows(null) == levelByRows(0) == LOW (plan-b ruling, design §3).
     */
    static Long sumEstimatedAffectedRows(List<DmlExplainResultMO> results) {
        Long total = null;
        for (DmlExplainResultMO result : results) {
            if (result.getEstimatedAffectedRows() != null) {
                if (total == null) {
                    total = 0L;
                }
                total += result.getEstimatedAffectedRows();
            }
        }
        return total;
    }

    private static ExplainPlanSpi findExplainSpi(DataSourceType dsType) {
        DsPluginInfo dsPlugin = PluginManager.findDsPlugin(dsType);
        List<ExplainPlanSpi> explains = dsPlugin == null ? Collections.emptyList() : dsPlugin.findSpi(ExplainPlanSpi.class);
        return explains.isEmpty() ? null : explains.get(0);
    }

    /**
     * Writes back the final risk level to ticketInfo after EXPLAIN row estimation (design D2).
     * Re-assesses with the estimated row count and updates riskLevel/impactScope/impactScopeText
     * in ticketInfo. Follows the releaseId/releaseNo writeback precedent (ProdReleaseServiceImpl
     * pattern): the LATEST ticketInfo is re-read right before the targeted three-field update
     * (ApprovalMO read-modify-write discipline — no new keys, no blind stale-row overwrite).
     * <p>
     * C12 D-07 (task 10-25-risk-recovery-signal-integrity, design D2): the statement-type input
     * is THIS PRE_INIT ROUND's real per-statement type sets ({@code actualStmtTypes}, collected
     * by the split pass) whenever available — an ATTACHMENT ticket's destructive DDL (created
     * with zero signals) now grades from the real analysis instead of the empty stored summary,
     * and INLINE tickets keep their true statement count (the stored stmtTypes list has the
     * deduplicated DISPLAY semantics — N same-type statements are never collapsed to 1). Only
     * when the split pass never ran (no EXPLAIN SPI for the dialect) does the write-back fall
     * back to the stored-scope rebuild (legacy behavior), and in that fallback the stmtCount is
     * restored independently — NEVER derived from the deduplicated list: an INLINE ticket keeps
     * its creation-time real count; an ATTACHMENT ticket's count is structurally unknown and
     * stays null (C3 discipline: 禁止伪造 0, 不猜测). The rule dimension keeps the stored hitRules
     * in BOTH paths — this round's rule product lives in the PARALLEL sibling activity
     * (TYPE_SECURITY_RULE), structurally unavailable at explain-writeback time without a
     * completion-order race (registered observation: joining it needs an after-all-PRE_INIT
     * writeback point).
     */
    private void writeBackFinalRiskLevel(PreInitContext context, Long expectedAffectedRows,
                                         List<Set<SplitQueryType>> actualStmtTypes) {
        try {
            DmApprovalDO approval = context.getApproval();
            // Re-read latest ticketInfo (may have changed since createSqlTicket)
            DmApprovalDO latest = context.getApprovalDal().approvalMapper().queryById(approval.getId());
            if (latest == null || StringUtils.isBlank(latest.getTicketInfo())) {
                return;
            }
            ApprovalMO mo = JsonUtils.toObj(latest.getTicketInfo(), ApprovalMO.class);
            if (mo == null) {
                return;
            }

            com.clougence.clouddm.console.web.component.governance.ImpactScope storedScope = null;
            if (StringUtils.isNotBlank(mo.getImpactScope())) {
                storedScope = JsonUtils.toObj(mo.getImpactScope(),
                    com.clougence.clouddm.console.web.component.governance.ImpactScope.class);
            }

            // C12 D-07: this-round real types win; the stored-scope rebuild is the fallback only.
            java.util.List<java.util.Set<SplitQueryType>> stmtTypes;
            boolean realTypesThisRound = actualStmtTypes != null && !actualStmtTypes.isEmpty();
            Integer fallbackStmtCount = null;
            if (realTypesThisRound) {
                stmtTypes = actualStmtTypes;
            } else {
                stmtTypes = new java.util.ArrayList<>();
                if (storedScope != null && storedScope.getStmtTypes() != null) {
                    for (String typeName : storedScope.getStmtTypes()) {
                        java.util.Set<SplitQueryType> types = new java.util.HashSet<>();
                        try {
                            types.add(SplitQueryType.valueOf(typeName));
                        } catch (Exception ignored) {
                            // unknown type
                        }
                        stmtTypes.add(types);
                    }
                }
                // the count is restored independently of the deduplicated rebuild: ATTACHMENT
                // tickets had NO creation-time analysis (the stored 0 is a structural fake —
                // C3: unknown stays null); INLINE keeps its creation-time real count.
                fallbackStmtCount = latest.getContentType() == com.clougence.clouddm.platform.dal.model.approval.SqlContentType.ATTACHMENT
                    ? null
                    : (storedScope != null ? storedScope.getStmtCount() : null);
            }

            // Rule hits + tables: the stored-scope carriers (see the javadoc — this round's rule
            // product lives in the parallel sibling activity and is not safely reusable here).
            SecRulesCheckResult reconstructedRules = new SecRulesCheckResult();
            java.util.List<String> tables = new java.util.ArrayList<>();
            if (storedScope != null) {
                if (storedScope.getHitRules() != null) {
                    for (com.clougence.clouddm.console.web.component.governance.ImpactScope.HitRuleRef hr : storedScope.getHitRules()) {
                        try {
                            com.clougence.clouddm.sdk.service.secrules.RuleLevel level
                                = com.clougence.clouddm.sdk.service.secrules.RuleLevel.valueOf(hr.getLevel());
                            reconstructedRules.addResult(hr.getRule(), level, null, hr.getMessage());
                        } catch (Exception ignored) {
                            // unknown level
                        }
                    }
                }
                if (storedScope.getTables() != null) {
                    tables.addAll(storedScope.getTables());
                }
            }

            // Re-assess with row count
            String dsType = context.getDsConfig() != null && context.getDsConfig().getDataSourceType() != null
                ? context.getDsConfig().getDataSourceType().name() : null;
            long envId = 0;
            if (latest.getLevels() != null && !latest.getLevels().isEmpty()) {
                try {
                    envId = Long.parseLong(latest.getLevels().get(0));
                } catch (NumberFormatException ignored) {
                }
            }
            com.clougence.clouddm.console.web.component.governance.RiskAssessment finalRisk
                = riskAssessmentService.assess(
                    approval.getPrimaryUid(), envId,
                    stmtTypes, reconstructedRules, expectedAffectedRows,
                    approval.getEnvName(), dsType, tables);

            if (!realTypesThisRound) {
                // C3: the structured carrier never derives the count from the deduplicated list
                // (the readable text keeps the legacy rendering on this degraded path).
                finalRisk.getScope().setStmtCount(fallbackStmtCount);
            }

            mo.setRiskLevel(finalRisk.getLevel().name());
            mo.setImpactScope(JsonUtils.toJson(finalRisk.getScope()));
            mo.setImpactScopeText(finalRisk.getReadableText());

            latest.setTicketInfo(JsonUtils.toJson(mo));
            context.getApprovalDal().approvalMapper().updateById(latest);
        } catch (Exception e) {
            log.warn("writeBackFinalRiskLevel failed for ticketId={}, degraded", context.getApproval().getId(), e);
        }
    }

    private File createRequestCache(PreInitContext context) {
        try {
            Path directory = Path.of(GlobalConfUtils.getTempDataHome(), "approval");
            Files.createDirectories(directory);
            return Files.createTempFile(directory, "explain-" + context.getApproval().getId() + "-", ".jsonl").toFile();
        } catch (IOException e) {
            throw new IllegalStateException("create DML EXPLAIN request cache failed", e);
        }
    }

    //
    // buildRequests
    //

    private void buildRequests(PreInitContext context, File requestCache, DmlExplainStatistics statistics,
                               List<Set<SplitQueryType>> stmtTypeCollector) throws IOException {
        context.startPhase(ApprovalAnalysisStateMO.PHASE_PREPARING, null);
        try (BufferedWriter writer = Files.newBufferedWriter(requestCache.toPath(), StandardCharsets.UTF_8)) {
            this.approvalService.consumeSqlFile(context.getApproval().getId(), sql -> {
                try {
                    this.buildRequests4File(context, sql, writer, statistics, stmtTypeCollector);
                } catch (AntlerSyntaxException e) {
                    throw this.sqlAnalysisError(e);
                }
                return null;
            });
        }
    }

    private void buildRequests4File(PreInitContext context, Path sql, BufferedWriter writer, DmlExplainStatistics statistics,
                                    List<Set<SplitQueryType>> stmtTypeCollector) throws IOException {
        ExplainPlanSpi explainSpi = findExplainSpi(context.getDsConfig().getDataSourceType());
        if (explainSpi == null) {
            return;
        }
        int maxStatements = this.userConfigService.approvalExplainMaxSize();
        int maxStatementMegaBytes = this.systemDal.fetchSystemConf(RootUserConfig.Fields.approvalDmlExplainMaxStatementMegaByte, Integer.class, DEFAULT_MAX_STATEMENT_MEGABYTES);
        long maxStatementBytes = maxStatementMegaBytes * BYTES_PER_MEGABYTE;
        SqlEngineSpi sqlEngine = this.dmDsConfigService.fetchSqlEngineSpi(context.getDsConfig());
        SqlParserParameters parameters = this.dmDsConfigService.fetchSqlParserParameters(context.getDsConfig(), context.getDsLevels().levelsParam());
        RewriteSpi rewriteSpi = sqlEngine.rewriteSpi(parameters);

        DmApprovalDO approval = context.getApproval();
        AnalysisQueryOptions options = AnalysisQueryOptions.builder()
            .currentUid(approval.getOwnerUid())
            .dataSourceId(approval.getBindDsId())
            .levels(context.getDsLevels().levelsParam())
            .skip(QueryAnalysisFeature.REWRITE, QueryAnalysisFeature.LINEAGE, QueryAnalysisFeature.MASKING)
            .build();
        DmlExplainPreInitHandlerState buildState = DmlExplainPreInitHandlerState.builder()
            .context(context)
            .statistics(statistics)
            .options(options)
            .explainSpi(explainSpi)
            .rewriteSpi(rewriteSpi)
            .parameters(parameters)
            .writer(writer)
            .maxStatements(maxStatements)
            .maxStatementBytes(maxStatementBytes)
            .stmtTypeCollector(stmtTypeCollector)
            .build();
        try (Reader reader = context.openReader(sql)) {
            try (Stream<SplitScript> scripts = this.queryAnalysisService.analysisSplitStream(context.getDsConfig(), reader, Collections.emptyList(), 1, 0)) {
                scripts.forEachOrdered(s -> this.buildRequest4Script(buildState, s));
            }
        }
        buildState.await();
    }

    private void buildRequest4Script(DmlExplainPreInitHandlerState buildState, SplitScript script) {
        try {
            Set<SplitQueryType> queryTypes = script.getType();
            // C12 D-07 (design D2): EVERY statement contributes its real type set to this round's
            // collector — the isDml gate below filters EXPLAIN candidates only, never the risk
            // signal (an ATTACHMENT's DROP TABLE must reach the final write-back). A null type set
            // still consumes its slot: the statement COUNT stays real, its types stay unknown (C3).
            if (buildState.getStmtTypeCollector() != null) {
                buildState.getStmtTypeCollector().add(queryTypes);
            }
            if (!isDml(queryTypes)) {
                return;
            }
            buildState.getStatistics().incrementDmlCount();
            long statementBytes = script.getScript().getBytes(StandardCharsets.UTF_8).length;
            if (statementBytes > buildState.getMaxStatementBytes()) {
                buildState.getStatistics().incrementSkippedBySize();
                return;
            }
            if (!buildState.select()) {
                buildState.getStatistics().incrementSkippedByCount();
                return;
            }
            buildState.submit(() -> this.cacheExplainRequest(buildState, script, statementBytes));
        } finally {
            buildState.getContext().itemProcessed(script.getScript());
        }
    }

    private void cacheExplainRequest(DmlExplainPreInitHandlerState buildState, SplitScript script, long statementBytes) {
        DmlExplainRequestMO record;
        try {
            record = this.prepareCachedExplainRequest(//
                    buildState.getContext(), script, buildState.getOptions(), buildState.getExplainSpi(), buildState.getRewriteSpi(), buildState.getParameters(), statementBytes);
        } catch (AntlerSyntaxException e) {
            throw this.sqlAnalysisError(e);
        }
        if (record == null) {
            return;
        }
        synchronized (buildState.getWriter()) {
            try {
                buildState.getWriter().write(JsonUtils.toJson(record));
                buildState.getWriter().newLine();
                buildState.getStatistics().incrementCachedCount();
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
    }

    private DmlExplainRequestMO prepareCachedExplainRequest(PreInitContext context, SplitScript script, AnalysisQueryOptions options, ExplainPlanSpi explainSpi,
                                                            RewriteSpi rewriteSpi, SqlParserParameters parameters, long statementBytes) {
        try (Stream<QueryRequest> requests = this.queryAnalysisService.analysisRequestsStream(context.getDsConfig(), new StringReader(script.getScript()), script
            .getScriptArgs(), script.getBodyStartCodeLine(), script.getBodyStartCodeColumn(), options)) {
            QueryRequest request = requests.findFirst().orElse(null);
            if (request == null) {
                return null;
            }

            request.setIndex(script.getIndex());
            return this.prepareExplainRequest(context, request, explainSpi, rewriteSpi, parameters, statementBytes);
        }
    }

    private DmlExplainRequestMO prepareExplainRequest(PreInitContext context, QueryRequest analyzed, ExplainPlanSpi explainSpi, RewriteSpi rewriteSpi,
                                                      SqlParserParameters parameters, long statementBytes) {
        SessionSpi sessionSpi = PluginManager.findSessionSpi(context.getDsConfig().getDataSourceType());
        QueryRequest request = sessionSpi.createQueryRequest(context.getDsConfig());
        request.setIndex(analyzed.getIndex());
        request.setQueryId(sessionSpi.newQueryId());
        request.setQueryBody(analyzed.getQueryBody());
        request.setQueryArgs(analyzed.getQueryArgs());
        request.setBodyStartCodeLine(analyzed.getBodyStartCodeLine());
        request.setQueryTypes(analyzed.getQueryTypes());
        request.setRelations(analyzed.getRelations());
        request.setDsType(analyzed.getDsType());
        request.setRequester(Requester.TICKET);
        boolean hasStatementEstimate = hasInsertStatement(request.getRelations());
        boolean supportsNativeExplain = explainSpi.supportByQueryType(request.getQueryTypes());
        if (!hasStatementEstimate && supportsNativeExplain) {
            if (rewriteSpi == null) {
                supportsNativeExplain = false;
            } else {
                RewriteContext rewriteContext = new RewriteContext();
                rewriteContext.setParameters(parameters);
                String explainQuery = rewriteSpi.rewriteToExplain(request.getQueryId(), request.getQueryBody(), rewriteContext);
                if (StringUtils.isBlank(explainQuery)) {
                    supportsNativeExplain = false;
                } else {
                    request.setQueryBody(explainQuery);
                    request.setUseExplain(true);
                }
            }
        }
        request.getResultConf().setCacheResult(false);
        request.getResultConf().setReceiveMode(ReceiveMode.PAGE_FULL);
        request.getResultConf().setRefreshStatus(true);

        DmlExplainRequestMO record = new DmlExplainRequestMO();
        record.setIndex(request.getIndex());
        record.setStatementSizeBytes(statementBytes);
        record.setRequest(request);
        record.setNativeExplainSupported(supportsNativeExplain);
        return record;
    }

    private static boolean isDml(Set<SplitQueryType> queryTypes) {
        return queryTypes != null && (queryTypes.contains(SplitQueryType.INSERT) ||//
                                      queryTypes.contains(SplitQueryType.UPDATE) ||//
                                      queryTypes.contains(SplitQueryType.DELETE) ||//
                                      queryTypes.contains(SplitQueryType.MERGE));
    }

    private static boolean requiresNativeExplain(DmlExplainRequestMO record) {
        return record.isNativeExplainSupported() && !hasInsertStatement(record.getRequest().getRelations());
    }

    //
    // execRequests
    //

    private void executeRequests(PreInitContext context, File requestCache, DmlExplainStatistics statistics, List<DmlExplainResultMO> results) {
        context.startPhase(ApprovalAnalysisStateMO.PHASE_ANALYZING, statistics.getCachedCount());
        ExplainPlanSpi explainSpi = findExplainSpi(context.getDsConfig().getDataSourceType());
        if (explainSpi == null) {
            return;
        }

        String sessionId = null;
        try (BufferedReader reader = Files.newBufferedReader(requestCache.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                DmlExplainRequestMO request = JsonUtils.toObj(line, DmlExplainRequestMO.class);
                if (sessionId == null && requiresNativeExplain(request)) {
                    sessionId = this.createExplainSession(context);
                }
                List<DmlExplainResultMO> requestResults = this.executeOne(context, sessionId, request, explainSpi, statistics);
                results.addAll(requestResults);
                context.itemProcessed();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            this.closeExplainSession(context, sessionId);
        }
    }

    private String createExplainSession(PreInitContext context) {
        SessionContextDTO sessionContext = DmDsUtils.createSessionCtx(context.getDsConfig(), context.getDsLevels().levelsParam());
        sessionContext.setSessionId(UUID.randomUUID().toString().replace("-", ""));
        // Work-order pre-analysis uses an isolated transaction that is always rolled back before the session closes.
        sessionContext.setRdbAutoCommit(false);
        sessionContext.setRdbReadOnly(false);
        return this.queryService.createSession(context.getApproval().getOwnerUid(), context.getDsLevels(), sessionContext);
    }

    private void closeExplainSession(PreInitContext context, String sessionId) {
        if (sessionId == null) {
            return;
        }
        try {
            this.queryService.rollbackSession(context.getApproval().getOwnerUid(), sessionId);
        } catch (RuntimeException e) {
            log.warn("rollback DML EXPLAIN session failed, ticketId={}", context.getApproval().getId(), e);
        }
        try {
            this.queryService.closeSession(context.getApproval().getOwnerUid(), sessionId);
        } catch (RuntimeException e) {
            log.warn("close DML EXPLAIN session failed, ticketId={}", context.getApproval().getId(), e);
        }
    }

    private List<DmlExplainResultMO> executeOne(PreInitContext context, String sessionId, DmlExplainRequestMO record, ExplainPlanSpi explainSpi, DmlExplainStatistics statistics) {
        QueryRequest request = record.getRequest();
        List<DmlExplainResultMO> results = createResultsByAffectedObjects(request, record.getStatementSizeBytes());

        try {
            if (hasInsertStatement(request.getRelations())) {
                return executeOne4Insert(request, explainSpi, results);
            } else if (!record.isNativeExplainSupported()) {
                return executeOne4Unsupported(results);
            } else {
                return this.executeOne4NativeExplain(context, sessionId, request, explainSpi, statistics, results);
            }
        } catch (RuntimeException e) {
            for (DmlExplainResultMO result : results) {
                result.setStatus(DmlExplainStatus.FAILED);
                result.setMessage(e.getMessage());
            }
            statistics.incrementFailedCount();
            log.warn("DML EXPLAIN failed, ticketId={}, index={}", context.getApproval().getId(), record.getIndex(), e);
            return results;
        }
    }

    private static List<DmlExplainResultMO> executeOne4Insert(QueryRequest request, ExplainPlanSpi explainSpi, List<DmlExplainResultMO> results) {
        ExplainPlan plan = explainSpi.analyze(Collections.emptyList(), request.getRelations());
        for (DmlExplainResultMO result : results) {
            result.setExplainPlan(plan);
            result.setEstimatedAffectedRows(insertAffectedRows(result.getSubjects(), plan));
            result.setStatus(DmlExplainStatus.SUCCESS);
        }
        return results;
    }

    private static List<DmlExplainResultMO> executeOne4Unsupported(List<DmlExplainResultMO> results) {
        for (DmlExplainResultMO result : results) {
            result.setStatus(DmlExplainStatus.UNSUPPORTED);
        }
        return results;
    }

    private List<DmlExplainResultMO> executeOne4NativeExplain(PreInitContext context, String sessionId, QueryRequest request, ExplainPlanSpi explainSpi,
                                                              DmlExplainStatistics statistics, List<DmlExplainResultMO> results) {
        statistics.incrementExecutedCount();
        request.setUseExplain(true);
        // Pre-analysis EXPLAIN is real database traffic; the audit row goes first (SQL_END only updates by queryId).
        this.auditService.prepareAudit(context.getDsLevels().dsDO().getId(), context.getApproval().getOwnerUid(), request);
        ResultList resultList = this.queryService.syncExecuteQuery(context.getApproval().getOwnerUid(), sessionId, request);
        List<Result> rawResults = resultList == null ? Collections.emptyList() : resultList.getResultList();
        Result failure = rawResults == null ? null : rawResults.stream().filter(value -> {
            if (!value.isSuccess()) {
                return true;
            }
            return value instanceof ResultMessage message && message.getLevel() == MessageLevel.Error;
        }).findFirst().orElse(null);
        if (failure != null) {
            for (DmlExplainResultMO result : results) {
                result.setStatus(DmlExplainStatus.FAILED);
                result.setMessage(failure.getMessage());
            }
            statistics.incrementFailedCount();
            return results;
        }

        ExplainPlan plan = explainSpi.analyze(rawResults, request.getRelations());
        for (DmlExplainResultMO result : results) {
            result.setExplainPlan(plan);
            result.setEstimatedAffectedRows(insertAffectedRows(result.getSubjects(), plan));
            result.setStatus(DmlExplainStatus.SUCCESS);
        }
        return results;
    }

    private static Long insertAffectedRows(List<String> subjects, ExplainPlan plan) {
        if (subjects == null || subjects.isEmpty() || plan == null || plan.getNodes() == null) {
            return null;
        }
        List<Double> estimates = plan.getNodes()
            .stream()
            .filter(node -> subjects.contains(node.getObjectPath()))
            .map(ExplainPlanNode::getEstimatedRows)
            .filter(Objects::nonNull)
            .toList();
        if (estimates.isEmpty()) {
            return null;
        }
        return Math.round(estimates.stream().mapToDouble(Double::doubleValue).sum());
    }

    private static List<DmlExplainResultMO> createResultsByAffectedObjects(QueryRequest request, long statementBytes) {
        Map<String, Set<BehaviorAction>> actionsBySubject = new LinkedHashMap<>();
        if (request.getRelations() != null) {
            for (BehaviorRelation relation : request.getRelations()) {
                if (relation == null || !ExplainPlanSpi.AFFECTED_ROW_ACTIONS.contains(relation.getAction())) {
                    continue;
                }
                String objectPath = relation.getSubject() == null ? null : relation.getSubject().getObjectPath();
                actionsBySubject.computeIfAbsent(objectPath, key -> new LinkedHashSet<>()).add(relation.getAction());
            }
        }

        List<DmlExplainResultMO> results = new ArrayList<>();
        for (Map.Entry<String, Set<BehaviorAction>> entry : actionsBySubject.entrySet()) {
            DmlExplainResultMO result = new DmlExplainResultMO();
            result.setIndex(request.getIndex());
            if (request.getBodyStartCodeLine() > 0) {
                result.setStatementStartLine(request.getBodyStartCodeLine());
            }

            result.setStatementSizeBytes(statementBytes);
            result.setActions(entry.getValue());

            if (entry.getKey() == null) {
                result.setSubjects(Collections.emptyList());
            } else {
                result.setSubjects(Collections.singletonList(entry.getKey()));
            }
            results.add(result);
        }
        return results;
    }

    // Utils

    private static boolean hasInsertStatement(List<BehaviorRelation> relations) {
        if (relations == null || relations.isEmpty()) {
            return false;
        }
        List<BehaviorRelation> writes = relations.stream().filter(r -> {
            return r != null && ExplainPlanSpi.AFFECTED_ROW_ACTIONS.contains(r.getAction());
        }).toList();

        return !writes.isEmpty() && writes.stream().allMatch(r -> {
            return r.getInsertRows() != null;
        });
    }

}
