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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.SslMode;
import com.clougence.clouddm.base.metadata.ds.tools.GhostPluginConfig;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.fo.ghost.GhostExecuteFO;
import com.clougence.clouddm.console.web.model.vo.ghost.GhostExecuteVO;
import com.clougence.clouddm.console.web.model.vo.ghost.GhostRouteProbe;
import com.clougence.clouddm.console.web.service.asyntask.AsyncTaskServiceService;
import com.clougence.clouddm.console.web.service.dmlbatch.DmlBatchKeyProbe;
import com.clougence.clouddm.console.web.service.dmlbatch.DmlBatchService;
import com.clougence.clouddm.console.web.service.dmlbatch.DmlBatchServiceImpl;
import com.clougence.clouddm.console.web.service.dmlbatch.asyntask.DmlBatchAsyncTaskConfig;
import com.clougence.clouddm.console.web.service.ghost.GhostAlterStmtChecker;
import com.clougence.clouddm.console.web.service.ghost.GhostService;
import com.clougence.clouddm.console.web.service.govticket.impl.GovTicketV2ServiceImpl;
import com.clougence.clouddm.console.web.util.DbErrorSanitizer;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbchange.GovEventType;
import com.clougence.clouddm.platform.dal.model.execution.AsyncTaskStatus;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAsyncTaskDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.sql.editor.rewrite.DmlBatchShapeMO;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteContext;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Production routing of unit-model release statements. When an ALTER / UPDATE / DELETE unit reaches its
 * turn, the console decides against production (TABLE_ROWS, row estimate, keys) whether gh-ost or DML
 * batches run it instead of the worker — the same conditions as the ticket precheck, evaluated on the
 * production table at execution time instead of a plan frozen at release creation.
 * <p>
 * Flow: the worker claims the unit → {@link #decide} → a routed unit is parked RUNNING and the worker's
 * attempt ends ROUTED → {@link #launchUnderLock} submits the gh-ost / batch task → its terminal hook
 * {@link #onTerminal} records the unit result and either dispatches the remaining units to a new worker
 * job or finishes the statement through the normal release completion.
 */
@Slf4j
@Service
public class ReleaseUnitRouteService {

    private static final String SYSTEM_OPERATOR = "SYSTEM";
    private static final String GHOST_AUDIT_URI = "/system/prodRelease/ghost/dispatch";
    private static final String BATCH_AUDIT_URI = "/system/prodRelease/dmlBatch/dispatch";
    private static final String AUDIT_VIA       = "RELEASE_UNIT_CHAIN";

    @Resource
    private ProdReleaseDal                      releaseDal;
    @Resource
    private ExecutionDal                        executionDal;
    @Resource
    private DataSourceDal                       dsDal;
    @Resource
    private SystemDal                           systemDal;
    @Resource
    private DbChangeEventDal                    dbChangeEventDal;
    @Resource
    private DmDsConfigService                   configService;
    @Resource
    private QueryAnalysisService                analysisService;
    @Resource
    private GhostService                        ghostService;
    @Resource
    private DmlBatchService                     dmlBatchService;
    @Resource
    private SqlRowEstimator                     sqlRowEstimator;
    @Resource
    private SqlExecutionStateService            states;
    @Resource
    private SqlUnitJobAdapter                   sqlUnitJobAdapter;
    @Resource
    private AutoExecService                     autoExecService;
    @Resource
    private AsyncTaskServiceService             asyncTaskServiceService;
    @Resource
    private com.clougence.rdp.service.RdpOpAuditService rdpOpAuditService;

    /** Route decision for one unit. {@code route} is set for GHOST / DML_BATCH; {@code rejection} for a refused unit. */
    public record Decision(SqlUnitRouteDTO route, String rejection) {
        static final Decision DIRECT = new Decision(null, null);
    }

    // ==================================================================================
    // decision (worker claim time)
    // ==================================================================================

    /** Never throws: an unavailable probe or an unparsable statement runs on the worker as before. */
    public Decision decide(DmProdReleaseStmtDO stmt, SqlExecutionUnit unit, String uid) {
        if (unit == null || !"STATEMENT".equals(unit.getKind()) || unit.getStatements() == null
            || unit.getStatements().size() != 1) {
            return Decision.DIRECT;
        }
        String sql = unit.getStatements().get(0).getSql();
        try {
            DmDsDO ds = dsDal.dsMapper().queryDsIdentityById(stmt.getProdDsId());
            DataSourceConfig config = configService.fetchDsConfigFromExists(stmt.getProdDsId());
            Set<SplitQueryType> types = split(config, sql).stream().findFirst().map(SplitScript::getType).orElse(null);
            if (types == null) {
                return Decision.DIRECT;
            }
            if (types.contains(SplitQueryType.ALTER_TABLE)) {
                return decideGhost(stmt, ds, config, sql, uid);
            }
            if (types.contains(SplitQueryType.UPDATE) || types.contains(SplitQueryType.DELETE)) {
                return decideBatch(stmt, ds, config, sql, uid);
            }
        } catch (RuntimeException e) {
            log.warn("[ReleaseUnitRoute] route decision degraded to direct for release stmt {} unit {}",
                stmt.getId(), unit.getUnitId(), e);
        }
        return Decision.DIRECT;
    }

    private Decision decideGhost(DmProdReleaseStmtDO stmt, DmDsDO ds, DataSourceConfig config, String sql, String uid) {
        if (!ghostAutoRouteEnabled()) {
            return Decision.DIRECT;
        }
        // gh-ost is a MySQL tool: probing a PostgreSQL-family datasource would either fail
        // or (worse) route an ALTER to an executor that cannot run it.
        if (!SchemaDialectSupport.isMysqlFamily(ds.getDataSourceType())) {
            return Decision.DIRECT;
        }
        String table;
        try {
            table = GhostAlterStmtChecker.check(sql, stmt.getProdDbName()).getTableName();
        } catch (GhostAlterStmtChecker.AlterStmtReject reject) {
            return Decision.DIRECT; // exotic ALTER shapes are not gh-ost routable
        }
        // gh-ost connects directly: SSH tunnel / SSL datasources run the ALTER on the worker
        if (Boolean.TRUE.equals(config.getSshProxyEnabled())
            || (config.getSslMode() != null && config.getSslMode() != SslMode.DISABLED)) {
            return Decision.DIRECT;
        }
        GhostRouteProbe probe = ghostService.probeForRoute(uid, ds, config, stmt.getProdDbName(), table);
        if (!probe.isProbed() || !probe.isExceeded() || !probe.isUniqueKeyPresent()) {
            return Decision.DIRECT;
        }
        SqlUnitRouteDTO route = new SqlUnitRouteDTO();
        route.setType(SqlUnitRouteDTO.TYPE_GHOST);
        route.setTableName(table);
        route.setRows(probe.getTableRows());
        route.setRowThreshold(probe.getRowThreshold());
        return new Decision(route, null);
    }

    private Decision decideBatch(DmProdReleaseStmtDO stmt, DmDsDO ds, DataSourceConfig config, String sql, String uid) {
        if (!dmlBatchService.isBatchRouteSupportedDs(ds) || !dmlBatchService.isAutoRouteEnabled()) {
            return Decision.DIRECT;
        }
        long threshold = dmlBatchService.rowThreshold();
        DsLevels levels = configService.parseLevels(List.of(ds.getDsEnvId().toString(), ds.getId().toString(),
            stmt.getProdDbName()));
        var sqlEngine = configService.fetchSqlEngineSpi(config);
        var parameters = configService.fetchSqlParserParameters(config, levels.levelsParam());
        RewriteSpi rewriteSpi = sqlEngine == null ? null : sqlEngine.rewriteSpi(parameters);
        if (rewriteSpi == null) {
            return Decision.DIRECT;
        }
        RewriteContext ctx = new RewriteContext();
        ctx.setParameters(parameters);
        // MySQL: schema == the release db. PG: the release db is the Catalog and the statement's
        // [schema.] prefix is a SCHEMA — the stmt row's prodSchemaName owns it (PG default when
        // unset). Feeding prodDbName rejected every qualified PG statement (SCHEMA_MISMATCH).
        ctx.setSchemaName(dmlBatchService.shapeSchema(ds, stmt.getProdDbName(), stmt.getProdSchemaName()));
        DmlBatchShapeMO shape = rewriteSpi.analyzeDmlForBatch("release-unit", sql, ctx);
        if (shape == null || !shape.isSupported()) {
            return Decision.DIRECT;
        }
        Long stmtRows = null;
        try {
            stmtRows = sqlRowEstimator.estimate(sql, config, levels, uid, ds.getId()).estimatedRows();
        } catch (RuntimeException e) {
            log.warn("[ReleaseUnitRoute] row estimate unavailable for release stmt {}", stmt.getId(), e);
        }
        if (stmtRows != null && stmtRows < threshold) {
            return Decision.DIRECT;
        }
        String table = shape.getTableName();
        DmlBatchKeyProbe probe = dmlBatchService.probeForKey(uid, ds, config, stmt.getProdDbName(), shape.getSchemaName(), table);
        if (!probe.isProbed() || !probe.isTableFound()) {
            return Decision.DIRECT;
        }
        long signalRows;
        if (stmtRows != null) {
            signalRows = stmtRows;
        } else if (probe.getTableRows() != null && probe.getTableRows() >= threshold) {
            signalRows = probe.getTableRows();
        } else {
            return Decision.DIRECT;
        }
        if (DmlBatchKeyProbe.STATE_NO_KEY.equals(probe.getKeyState())) {
            // Same rule as ticket submission: a large keyless UPDATE / DELETE is refused, never run directly.
            return new Decision(null, DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_DML_NO_KEY_REJECT.name(),
                stmt.getProdDbName() + "." + table, String.valueOf(signalRows), String.valueOf(threshold),
                probe.getKeyDetail() == null ? "-" : probe.getKeyDetail()));
        }
        // Each batch runs in a fresh session, so session state set by other statements would not apply.
        if (!DmlBatchKeyProbe.STATE_OK.equals(probe.getKeyState())
            || GovTicketV2ServiceImpl.groupCarriesSessionState(split(config, stmt.getSqlContent()))) {
            return Decision.DIRECT;
        }
        SqlUnitRouteDTO route = new SqlUnitRouteDTO();
        route.setType(SqlUnitRouteDTO.TYPE_DML_BATCH);
        route.setTableName(table);
        route.setRows(signalRows);
        route.setRowThreshold(threshold);
        route.setKeyColumn(probe.getKeyColumn());
        route.setKeyType(probe.getKeyType());
        route.setIdempotent(!shape.isSelfReferencingSet()
            && (shape.getNondeterministicFunctions() == null || shape.getNondeterministicFunctions().isEmpty()));
        return new Decision(route, null);
    }

    // ==================================================================================
    // launch (after the worker attempt ended ROUTED)
    // ==================================================================================

    /**
     * Submits the gh-ost / batch task of the plan's routed unit. Caller holds the release and job row locks
     * (worker job-finish callback). A release that left EXECUTING meanwhile withdraws the unit unlaunched.
     */
    public void launchUnderLock(DmExecAutoJobDO job, DmSqlExecutionPlanDO plan) {
        SqlUnitResultDTO routed = states.routedUnit(plan);
        DmProdReleaseStmtDO stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        DmProdReleaseDO release = stmt == null ? null : releaseDal.releaseMapper().queryById(stmt.getReleaseId());
        executionDal.autoJobMapper().finishJobIfActive(job.getId());
        if (routed == null || release == null) {
            return;
        }
        if (!"EXECUTING".equals(release.getStatus())) {
            states.withdrawRoutedUnit(plan.getId(), routed.getUnitId(), "PAUSED");
            autoExecService.handleReleaseJobPaused(job.getId());
            return;
        }
        SqlUnitRouteDTO route = routed.getRoute();
        String sql = states.unitOf(plan, routed.getUnitId()).getStatements().get(0).getSql();
        String ownerUid = StringUtils.isNotBlank(release.getCreatorUid()) ? release.getCreatorUid() : job.getUid();
        try {
            if (SqlUnitRouteDTO.TYPE_GHOST.equals(route.getType())) {
                GhostExecuteFO fo = new GhostExecuteFO();
                fo.setDsId(stmt.getProdDsId());
                fo.setDbName(stmt.getProdDbName());
                fo.setDdlSql(sql);
                GhostExecuteVO vo = ghostService.executeForReleaseUnit(release.getPrimaryUid(), ownerUid, fo,
                    stmt.getId(), release.getId(), routed.getUnitId());
                route.setTaskId(vo == null ? null : vo.getTaskId());
                route.setSessionId(vo == null ? null : vo.getSessionId());
                auditGhost(release, stmt, ownerUid, sql, vo);
            } else {
                Long taskId = dmlBatchService.submitForReleaseUnit(stmt, routed.getUnitId(), ownerUid, sql,
                    route.getTableName(), new TicketSegment.BatchKey(route.getKeyColumn(), route.getKeyType()),
                    route.getRows(), route.getIdempotent());
                route.setTaskId(taskId);
                auditBatch(release, stmt, ownerUid, sql, route);
            }
            states.bindRouteTask(plan.getId(), routed.getUnitId(), route.getTaskId(), route.getSessionId());
            appendRoutedEvent(release.getId(), stmt.getId(), routed.getUnitId(), route);
            log.info("[ReleaseUnitRoute] stage=unit_launched, releaseId={}, stmtId={}, unitId={}, route={}, table={}, rows={}, taskId={}",
                release.getId(), stmt.getId(), routed.getUnitId(), route.getType(), route.getTableName(), route.getRows(),
                route.getTaskId());
        } catch (RuntimeException e) {
            log.warn("[ReleaseUnitRoute] launch failed for release stmt {} unit {} ({})", stmt.getId(), routed.getUnitId(),
                route.getType(), e);
            String detail = DbErrorSanitizer.sanitize(route.getType() + " launch failed: " + e.getMessage());
            states.completeRoutedUnit(plan.getId(), routed.getUnitId(), null, "FAILED", detail);
            autoExecService.handleReleaseJobCompletion(job.getId(), false, detail);
        }
    }

    // ==================================================================================
    // terminal (gh-ost / batch task hook, gh-ost stop, sweep probe)
    // ==================================================================================

    /** Terminal result of a routed unit's task. {@code status}: SUCCESS / FAILED / UNKNOWN (batch with applied rows). */
    @Transactional(rollbackFor = Throwable.class)
    public void onTerminal(long releaseStmtId, String unitId, Long taskId, String status, String detail) {
        DmProdReleaseStmtDO hint = releaseDal.stmtMapper().queryById(releaseStmtId);
        if (hint == null) {
            return;
        }
        DmProdReleaseDO release = releaseDal.releaseMapper().selectByIdForUpdate(hint.getReleaseId());
        DmProdReleaseStmtDO stmt = releaseDal.stmtMapper().queryByIdForUpdate(releaseStmtId);
        if (release == null || stmt == null) {
            return;
        }
        finishUnderLock(release, stmt, unitId, taskId, status, detail);
    }

    /**
     * Sweep backstop (caller holds the release row lock): a routed unit whose task already ended while the
     * writeback was lost is finished from the task record.
     */
    public void probeUnderLock(DmProdReleaseDO release, DmProdReleaseStmtDO stmt) {
        DmSqlExecutionPlanDO plan = sqlUnitJobAdapter.forRelease(stmt);
        SqlUnitResultDTO routed = plan == null || plan.getActiveAttemptId() != null ? null : states.routedUnit(plan);
        if (routed == null || routed.getRoute().getTaskId() == null) {
            return;
        }
        DmExecAsyncTaskDO task = executionDal.asyncTaskMapper().queryById(routed.getRoute().getTaskId());
        String status;
        String detail;
        if (task == null) {
            status = "UNKNOWN";
            detail = "routed task record missing";
        } else if (task.getStatus() == AsyncTaskStatus.COMPLETE) {
            status = "SUCCESS";
            detail = null;
        } else if (task.getStatus() == AsyncTaskStatus.FAILURE || task.getStatus() == AsyncTaskStatus.CANCEL) {
            status = SqlUnitRouteDTO.TYPE_DML_BATCH.equals(routed.getRoute().getType()) && batchTouchedRows(task)
                ? "UNKNOWN" : "FAILED";
            detail = "task " + task.getStatus() + " (completion writeback lost)";
        } else {
            return; // still running
        }
        log.warn("[ReleaseUnitRoute] sweep finishing routed unit {} of release stmt {} from task status {}",
            routed.getUnitId(), stmt.getId(), task == null ? null : task.getStatus());
        finishUnderLock(release, stmt, routed.getUnitId(), routed.getRoute().getTaskId(), status, detail);
    }

    private void finishUnderLock(DmProdReleaseDO release, DmProdReleaseStmtDO stmt, String unitId, Long taskId,
                                 String status, String detail) {
        DmSqlExecutionPlanDO plan = sqlUnitJobAdapter.forRelease(stmt);
        if (plan == null) {
            return;
        }
        DmSqlExecutionPlanDO updated = states.completeRoutedUnit(plan.getId(), unitId, taskId, status, detail);
        if (updated == null) {
            return; // replayed hook / the unit was settled by an administrator
        }
        DmExecAutoJobDO job = executionDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
        if (job == null) {
            return;
        }
        if ("PENDING".equals(updated.getStatus())) {
            // the routed unit succeeded and later units remain: a fresh worker job continues the statement
            if ("EXECUTING".equals(release.getStatus()) && "EXECUTING".equals(stmt.getExecStatus())) {
                autoExecService.continueReleaseStmtUnderLock(release, stmt, job.getUid());
            } else {
                autoExecService.handleReleaseJobPaused(job.getId());
            }
            return;
        }
        boolean success = "SUCCESS".equals(updated.getStatus());
        autoExecService.handleReleaseJobCompletion(job.getId(), success,
            success ? null : DbErrorSanitizer.sanitize(detail == null ? status : detail));
    }

    // ==================================================================================
    // administrator stop
    // ==================================================================================

    /** Stops a routed unit's running task before an administrator settles the statement (best effort). */
    public void adminStop(DmProdReleaseStmtDO stmt, String reason) {
        DmSqlExecutionPlanDO plan = sqlUnitJobAdapter.forRelease(stmt);
        SqlUnitResultDTO routed = plan == null ? null : states.routedUnit(plan);
        if (routed == null || routed.getRoute().getTaskId() == null) {
            return;
        }
        DmExecAsyncTaskDO task = executionDal.asyncTaskMapper().queryById(routed.getRoute().getTaskId());
        if (task == null || Set.of(AsyncTaskStatus.COMPLETE, AsyncTaskStatus.FAILURE, AsyncTaskStatus.CANCEL)
            .contains(task.getStatus())) {
            return;
        }
        try {
            if (SqlUnitRouteDTO.TYPE_GHOST.equals(routed.getRoute().getType())) {
                ghostService.releaseSessionQuietly(task.getUid(), task.getBizId());
                asyncTaskServiceService.cancelTask(task.getBizId(), GhostPluginConfig.TOOL_NAME, reason);
            } else {
                asyncTaskServiceService.cancelTask(task.getBizId(), DmlBatchService.BIZ_TYPE, reason);
            }
        } catch (RuntimeException e) {
            log.warn("[ReleaseUnitRoute] stopping routed task {} of release stmt {} failed", task.getId(), stmt.getId(), e);
        }
    }

    // ==================================================================================
    // helpers
    // ==================================================================================

    private List<SplitScript> split(DataSourceConfig config, String sql) {
        try (StringReader reader = new StringReader(sql);
             Stream<SplitScript> scripts = analysisService.analysisSplitStream(config, reader, List.of(), 1, 0)) {
            return scripts.toList();
        }
    }

    private boolean ghostAutoRouteEnabled() {
        try {
            Boolean enabled = systemDal.fetchSystemConf(RootUserConfig.Fields.ghostAutoRoute, Boolean.class);
            return enabled == null || enabled;
        } catch (Exception e) {
            return true;
        }
    }

    private static boolean batchTouchedRows(DmExecAsyncTaskDO task) {
        DmlBatchAsyncTaskConfig cfg = DmlBatchServiceImpl.parseTaskConfig(task);
        // unparsable progress: assume rows may have changed
        return cfg == null || cfg.getCheckpoint() == null || cfg.getCheckpoint().getBatchesDone() > 0
            || cfg.getCheckpoint().getIntent() != null;
    }

    private void appendRoutedEvent(long releaseId, long stmtId, String unitId, SqlUnitRouteDTO route) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("stmtId", stmtId);
            data.put("unitId", unitId);
            data.put("route", route.getType());
            data.put("table", route.getTableName());
            data.put("rows", route.getRows());
            data.put("rowThreshold", route.getRowThreshold());
            data.put("taskId", route.getTaskId());
            DmDbChangeEventDO event = new DmDbChangeEventDO();
            event.setReleaseId(releaseId);
            event.setEventType(GovEventType.RELEASE_UNIT_ROUTED.name());
            event.setOperatorUid(SYSTEM_OPERATOR);
            event.setEventData(JsonUtils.toJson(data));
            dbChangeEventDal.eventMapper().insert(event);
        } catch (Exception e) {
            log.warn("[ReleaseUnitRoute] failed to append RELEASE_UNIT_ROUTED for release {}", releaseId, e);
        }
    }

    /** GHOST_EXECUTE audit in the release creator's name (same as the frozen-manifest release chain). */
    private void auditGhost(DmProdReleaseDO release, DmProdReleaseStmtDO stmt, String ownerUid, String sql, GhostExecuteVO vo) {
        var auditObj = vo == null ? null : vo.getAudit();
        if (auditObj != null) {
            auditObj.setReleaseStmtId(stmt.getId());
            auditObj.setReleaseId(release.getId());
            auditObj.setVia(AUDIT_VIA);
        }
        try {
            rdpOpAuditService.logAndAddOperationAudit(release.getPrimaryUid(), ownerUid, GHOST_AUDIT_URI, null,
                stmt.getProdDsId(), auditObj,
                com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.HIGH,
                com.clougence.clouddm.platform.dal.model.monitor.AuditType.GHOST_EXECUTE,
                com.clougence.clouddm.platform.dal.model.ResourceType.DATASOURCE,
                com.clougence.rdp.service.model.AuditChainMO.ofRelease(release.getId(), GovSqlHashUtils.hash(sql),
                    com.clougence.clouddm.platform.dal.model.monitor.AuditChannel.SYSTEM_AUTO));
        } catch (RuntimeException e) {
            log.error("[ReleaseUnitRoute] GHOST_EXECUTE audit failed for release stmt {} (dispatch kept)", stmt.getId(), e);
        }
    }

    /** DML_BATCH_EXECUTE audit in the release creator's name (ticket-chain twin). */
    private void auditBatch(DmProdReleaseDO release, DmProdReleaseStmtDO stmt, String ownerUid, String sql, SqlUnitRouteDTO route) {
        var auditObj = new com.clougence.clouddm.console.web.model.vo.dmlbatch.DmlBatchOpAuditObj();
        auditObj.setVia(AUDIT_VIA);
        auditObj.setDsId(stmt.getProdDsId());
        auditObj.setDbName(stmt.getProdDbName());
        auditObj.setTableName(route.getTableName());
        auditObj.setKeyColumn(route.getKeyColumn());
        auditObj.setKeyType(route.getKeyType());
        auditObj.setEstimatedRows(route.getRows());
        auditObj.setIdempotent(route.getIdempotent());
        int max = com.clougence.clouddm.console.web.model.vo.dmlbatch.DmlBatchOpAuditObj.SQL_MAX_LENGTH;
        auditObj.setSqlSummary(sql.length() > max ? sql.substring(0, max) : sql);
        try {
            rdpOpAuditService.logAndAddOperationAudit(release.getPrimaryUid(), ownerUid, BATCH_AUDIT_URI, null,
                stmt.getProdDsId(), auditObj,
                com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.HIGH,
                com.clougence.clouddm.platform.dal.model.monitor.AuditType.DML_BATCH_EXECUTE,
                com.clougence.clouddm.platform.dal.model.ResourceType.DATASOURCE,
                com.clougence.rdp.service.model.AuditChainMO.ofRelease(release.getId(), GovSqlHashUtils.hash(sql),
                    com.clougence.clouddm.platform.dal.model.monitor.AuditChannel.SYSTEM_AUTO));
        } catch (RuntimeException e) {
            log.error("[ReleaseUnitRoute] DML_BATCH_EXECUTE audit failed for release stmt {} (dispatch kept)", stmt.getId(), e);
        }
    }
}
