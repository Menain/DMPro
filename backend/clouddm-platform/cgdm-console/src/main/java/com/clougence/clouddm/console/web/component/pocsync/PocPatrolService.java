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
package com.clougence.clouddm.console.web.component.pocsync;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.console.web.component.governance.SchemaLevels;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilder;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilderPg;
import com.clougence.clouddm.console.web.component.governance.SchemaDialectSupport;
import com.clougence.clouddm.console.web.component.governance.SchemaDriftDetailDiffer;
import com.clougence.clouddm.console.web.component.governance.SchemaFingerprintUtils;
import com.clougence.clouddm.console.web.component.patrol.PatrolSchedule;
import com.clougence.clouddm.console.web.component.schema.DsSchemaService;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.GovSchemaPatrolDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.govpatrol.DmGovSchemaPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolItemDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.execute.meta.DsElement;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.schema.umi.struts.Value;
import com.clougence.utils.StringUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * PROD→POC structure patrol (independent from the pre/prod db-pair patrol).
 * <p>
 * For every enabled POC binding the live source (PROD) and target (POC) structures are compared.
 * A difference is PENDING_SYNC when a not-yet-successful statement in an open POC ticket touches
 * the table, otherwise UNEXPLAINED. Report-only: it never issues DDL/DML, it only produces an
 * alignment script for the operator.
 */
@Slf4j(topic = "patrol-logger")
@Service
public class PocPatrolService implements UnifiedPostConstruct {

    private static final String CFG_ENABLED      = "pocPatrolEnabled";
    private static final String CFG_PRE_ENABLED  = "govSchemaPatrolEnabled";
    private static final String CFG_TABLE_LIMIT  = "pocPatrolTableLimit";
    private static final String CFG_SLEEP_MS     = "pocPatrolSleepMs";

    /** Stop signal accepted; the executor thread flips the run to CANCELLED at its next checkpoint. */
    public static final String STOP_RESULT_STOPPING    = "STOPPING";
    /** Orphaned RUNNING row (no live executor thread) — marked CANCELLED synchronously. */
    public static final String STOP_RESULT_STOPPED     = "STOPPED";
    /** Run does not exist or is not RUNNING — nothing to stop. */
    public static final String STOP_RESULT_NOT_RUNNING = "NOT_RUNNING";

    @Resource
    private PocSyncDal       pocSyncDal;
    @Resource
    private DataSourceDal    dsDal;
    @Resource
    private SystemDal        systemDal;
    @Resource
    private GovSchemaPatrolDal preProdPatrolDal;
    @Resource
    private ProdReleaseDal   prodReleaseDal;
    @Resource
    private DmDsConfigService configService;
    @Resource
    private DsSchemaService  dsSchemaService;
    @Resource
    private ReleaseSchemaPrecheckService precheckService;
    @Resource
    private PocSyncAuth      pocSyncAuth;
    @Resource
    private PocNotifyService notifyService;

    private final ExecutorService         executor = Executors.newSingleThreadExecutor(
        ThreadUtils.daemonThreadFactory(PocPatrolService.class.getClassLoader(), "PocPatrol-%s"));
    private ScheduledThreadPoolExecutor   tickExecutor;
    private volatile boolean              enabled = true;

    /**
     * Runs this process has accepted (running or queued behind another tenant's run). Membership,
     * not a single active id: one tenant may queue while another runs, and a stop for either is
     * a live signal rather than an orphaned row.
     */
    private final Set<Long> inProcessRunIds = ConcurrentHashMap.newKeySet();
    /** Run ids a stop was requested for; observed at per-binding / per-table checkpoints. */
    private final Set<Long> cancelRequestedRunIds = ConcurrentHashMap.newKeySet();

    @Override
    public void init() {
        tickExecutor = new ScheduledThreadPoolExecutor(1,
            ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "PocPatrolTick-%s"));
        tickExecutor.scheduleWithFixedDelay(this::tick, 5, 10, TimeUnit.MINUTES);
    }

    @PreDestroy
    @Override
    public void stop() {
        if (tickExecutor != null) {
            tickExecutor.shutdownNow();
        }
        this.executor.shutdownNow();
    }

    public boolean isEnabled() {
        return enabled;
    }

    // ==================== run lifecycle ====================

    public List<DmPocPatrolRunDO> listRuns(String puid, int page, int size) {
        int pageSize = Math.min(Math.max(size, 1), 200);
        int pageNum = Math.max(page, 1);
        long offset = (long) (pageNum - 1) * pageSize;
        return this.pocSyncDal.patrolRunMapper().selectList(
            Wrappers.lambdaQuery(DmPocPatrolRunDO.class)
                .eq(DmPocPatrolRunDO::getPrimaryUid, puid)
                .orderByDesc(DmPocPatrolRunDO::getId)
                .last("LIMIT " + offset + ", " + pageSize));
    }

    /** Total patrol runs of a tenant (run-list pagination). */
    public long countRuns(String puid) {
        Long count = this.pocSyncDal.patrolRunMapper().selectCount(
            Wrappers.lambdaQuery(DmPocPatrolRunDO.class).eq(DmPocPatrolRunDO::getPrimaryUid, puid));
        return count == null ? 0 : count;
    }

    public List<DmPocPatrolItemDO> listItems(String puid, long runId, Long bindingId, int page, int size) {
        requireRun(puid, runId);
        int pageSize = Math.min(Math.max(size, 1), 200);
        int pageNum = Math.max(page, 1);
        long offset = (long) (pageNum - 1) * pageSize;
        return this.pocSyncDal.patrolItemMapper().selectList(
            Wrappers.lambdaQuery(DmPocPatrolItemDO.class)
                .eq(DmPocPatrolItemDO::getRunId, runId)
                .eq(bindingId != null, DmPocPatrolItemDO::getBindingId, bindingId)
                .orderByAsc(DmPocPatrolItemDO::getExplainClass)
                .orderByAsc(DmPocPatrolItemDO::getTableName)
                .last("LIMIT " + offset + ", " + pageSize));
    }

    /** Distinct source→target bindings that produced items in a run (detail filter options). */
    public List<DmPocSyncBindingDO> listRunBindings(String puid, long runId) {
        requireRun(puid, runId);
        List<DmPocPatrolItemDO> rows = this.pocSyncDal.patrolItemMapper().selectList(
            Wrappers.lambdaQuery(DmPocPatrolItemDO.class)
                .select(DmPocPatrolItemDO::getBindingId)
                .eq(DmPocPatrolItemDO::getRunId, runId)
                .groupBy(DmPocPatrolItemDO::getBindingId));
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> bindingIds = new ArrayList<>(rows.size());
        for (DmPocPatrolItemDO row : rows) {
            if (row.getBindingId() != null) {
                bindingIds.add(row.getBindingId());
            }
        }
        if (bindingIds.isEmpty()) {
            return Collections.emptyList();
        }
        return this.pocSyncDal.bindingMapper().selectList(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .in(DmPocSyncBindingDO::getId, bindingIds)
                .orderByAsc(DmPocSyncBindingDO::getId));
    }

    /** Total items of a run (or one binding of it) for export / pagination. */
    public long countItems(String puid, long runId, Long bindingId) {
        requireRun(puid, runId);
        Long count = this.pocSyncDal.patrolItemMapper().selectCount(
            Wrappers.lambdaQuery(DmPocPatrolItemDO.class)
                .eq(DmPocPatrolItemDO::getRunId, runId)
                .eq(bindingId != null, DmPocPatrolItemDO::getBindingId, bindingId));
        return count == null ? 0 : count;
    }

    /**
     * One alignment script for the whole run (POC side only), grouped by target table. Each item
     * already carries the snapshot-built DDL; this only concatenates it for copy / download.
     * A binding id narrows the script to that source→target pair.
     */
    public String buildAlignSql(String puid, long runId, Long bindingId) {
        requireRun(puid, runId);
        List<DmPocPatrolItemDO> items = this.pocSyncDal.patrolItemMapper().selectList(
            Wrappers.lambdaQuery(DmPocPatrolItemDO.class)
                .eq(DmPocPatrolItemDO::getRunId, runId)
                .eq(bindingId != null, DmPocPatrolItemDO::getBindingId, bindingId)
                .isNotNull(DmPocPatrolItemDO::getAlignSql)
                .orderByAsc(DmPocPatrolItemDO::getId));
        StringBuilder sql = new StringBuilder();
        for (DmPocPatrolItemDO item : items) {
            if (StringUtils.isBlank(item.getAlignSql()) || SchemaAlignSqlBuilder.isUnsupportedNote(item.getAlignSql())) {
                continue;
            }
            sql.append("-- ").append(item.getTargetDbName()).append('.').append(item.getTableName())
                .append(" (").append(item.getDiffClass()).append(")\n");
            sql.append(item.getAlignSql());
            if (!StringUtils.trim(item.getAlignSql()).endsWith(";")) {
                sql.append(';');
            }
            sql.append("\n\n");
        }
        return sql.toString();
    }

    private void requireRun(String puid, long runId) {
        DmPocPatrolRunDO run = this.pocSyncDal.patrolRunMapper().selectById(runId);
        if (run == null || !StringUtils.equals(run.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC patrol run not found: " + runId);
        }
    }

    /** @return run id, or -1 when a run is already active. */
    public long startRun(String puid, String triggerType, String uid, boolean requireAdmin) {
        if (requireAdmin) {
            this.pocSyncAuth.requireAdmin(uid);
        }
        Long running = this.pocSyncDal.patrolRunMapper().selectCount(
            Wrappers.lambdaQuery(DmPocPatrolRunDO.class)
                .eq(DmPocPatrolRunDO::getPrimaryUid, puid)
                .eq(DmPocPatrolRunDO::getStatus, PocSyncDef.PATROL_RUNNING));
        if (running != null && running > 0) {
            return -1L;
        }
        List<DmPocSyncBindingDO> bindings = enabledBindings(puid);
        DmPocPatrolRunDO run = new DmPocPatrolRunDO();
        run.setPrimaryUid(puid);
        run.setTriggerType(triggerType);
        run.setStatus(PocSyncDef.PATROL_RUNNING);
        run.setBindingsTotal(bindings.size());
        run.setBindingsDone(0);
        run.setUnexplainedCount(0);
        run.setStartedAt(new Date());
        this.pocSyncDal.patrolRunMapper().insert(run);
        log.info("[PocPatrol] run={} started: trigger={}, bindings={}, startedBy={}",
            run.getId(), triggerType, bindings.size(), uid);
        long runId = run.getId();
        inProcessRunIds.add(runId);
        this.executor.submit(() -> executeRun(runId, puid, bindings));
        return runId;
    }

    /**
     * Request a RUNNING run to stop. A run owned by this process (executing or queued) is
     * signalled and flips to CANCELLED at its next checkpoint; an orphaned RUNNING row left by
     * a previous process is marked CANCELLED synchronously so the collision guard does not
     * block new runs forever.
     */
    public String stopRun(String puid, String uid, long runId) {
        this.pocSyncAuth.requireAdmin(uid);
        DmPocPatrolRunDO run = this.pocSyncDal.patrolRunMapper().selectById(runId);
        if (run == null || !StringUtils.equals(puid, run.getPrimaryUid())) {
            throw new ErrorMessageException("POC patrol run not found: " + runId);
        }
        if (!PocSyncDef.PATROL_RUNNING.equals(run.getStatus())) {
            return STOP_RESULT_NOT_RUNNING;
        }
        if (inProcessRunIds.contains(runId)) {
            cancelRequestedRunIds.add(runId);
            log.info("[PocPatrol] Stop requested for active run {}", runId);
            return STOP_RESULT_STOPPING;
        }
        updateRun(runId, PocSyncDef.PATROL_CANCELLED, run.getBindingsDone(), run.getUnexplainedCount(), "Stopped by user");
        log.info("[PocPatrol] Orphaned run {} marked CANCELLED by stop request", runId);
        return STOP_RESULT_STOPPED;
    }

    void executeRun(long runId, String puid, List<DmPocSyncBindingDO> bindings) {
        int done = 0;
        int unexplained = 0;
        boolean cancelled = false;
        List<String> errors = new ArrayList<>();
        try {
            if (isCancelRequested(runId)) {
                // Stop arrived while queued behind another tenant's run.
                updateRun(runId, PocSyncDef.PATROL_CANCELLED, 0, 0, "Stopped by user");
                log.info("[PocPatrol] queued run {} skipped: stopped before start", runId);
                return;
            }
            Map<String, String> pending = pendingTables(puid);
            int tableLimit = fetchConfig(CFG_TABLE_LIMIT, Integer.class, 2000);
            long sleepMs = fetchConfig(CFG_SLEEP_MS, Long.class, 50L);
            for (DmPocSyncBindingDO binding : bindings) {
                if (isCancelRequested(runId)) {
                    cancelled = true;
                    break;
                }
                log.info("[PocPatrol] run={} progress {}/{}: binding={} start (source={}/{}, target={}/{})",
                    runId, done + 1, bindings.size(), binding.getId(),
                    binding.getSourceDsId(), binding.getSourceDbName(),
                    binding.getTargetDsId(), binding.getTargetDbName());
                try {
                    List<DmPocPatrolItemDO> items = patrolBinding(runId, puid, binding, pending, tableLimit, sleepMs);
                    for (DmPocPatrolItemDO item : items) {
                        if (PocSyncDef.EXPLAIN_UNEXPLAINED.equals(item.getExplainClass())) {
                            unexplained++;
                        }
                    }
                    done++;
                    log.info("[PocPatrol] run={} progress {}/{}: binding={} finished", runId, done, bindings.size(), binding.getId());
                } catch (Exception e) {
                    log.warn("[PocPatrol] binding {} failed: {}", binding.getId(), e.getMessage());
                    errors.add("binding " + binding.getId() + ": " + e.getMessage());
                }
                this.pocSyncDal.patrolRunMapper().update(null,
                    Wrappers.<DmPocPatrolRunDO>lambdaUpdate()
                        .set(DmPocPatrolRunDO::getBindingsDone, done)
                        .set(DmPocPatrolRunDO::getUnexplainedCount, unexplained)
                        .eq(DmPocPatrolRunDO::getId, runId));
            }
            if (isCancelRequested(runId)) {
                cancelled = true;
            }
            String status;
            if (cancelled) {
                status = PocSyncDef.PATROL_CANCELLED;
            } else if (errors.isEmpty()) {
                status = PocSyncDef.PATROL_DONE;
            } else {
                status = done > 0 ? PocSyncDef.PATROL_PARTIAL : PocSyncDef.PATROL_FAILED;
            }
            updateRun(runId, status, done, unexplained, cancelled ? "Stopped by user" : (errors.isEmpty() ? null : String.join(" | ", errors)));
            if (!cancelled && unexplained > 0 && this.notifyService != null) {
                this.notifyService.patrolDrift(puid, runId, unexplained);
            }
            log.info("[PocPatrol] run {} done: status={}, bindings={}/{}, unexplained={}",
                runId, status, done, bindings.size(), unexplained);
        } catch (Throwable e) {
            log.error("[PocPatrol] run {} failed", runId, e);
            updateRun(runId, PocSyncDef.PATROL_FAILED, done, unexplained, e.getMessage());
        } finally {
            inProcessRunIds.remove(runId);
            cancelRequestedRunIds.remove(runId);
        }
    }

    private boolean isCancelRequested(long runId) {
        return cancelRequestedRunIds.contains(runId);
    }

    private void updateRun(long runId, String status, int done, int unexplained, String error) {
        this.pocSyncDal.patrolRunMapper().update(null,
            Wrappers.<DmPocPatrolRunDO>lambdaUpdate()
                .set(DmPocPatrolRunDO::getStatus, status)
                .set(DmPocPatrolRunDO::getBindingsDone, done)
                .set(DmPocPatrolRunDO::getUnexplainedCount, unexplained)
                .set(DmPocPatrolRunDO::getFinishedAt, new Date())
                .set(error != null, DmPocPatrolRunDO::getError, truncate(error, 2000))
                .eq(DmPocPatrolRunDO::getId, runId));
    }

    // ==================== per-binding diff ====================

    List<DmPocPatrolItemDO> patrolBinding(long runId, String puid, DmPocSyncBindingDO binding,
                                          Map<String, String> pending, int tableLimit, long sleepMs) {
        DmDsDO prodDs = this.dsDal.dsMapper().queryByOwnerAndId(puid, binding.getSourceDsId());
        DmDsDO targetDs = this.dsDal.dsMapper().queryByOwnerAndId(puid, binding.getTargetDsId());
        if (prodDs == null || targetDs == null) {
            throw new IllegalStateException("datasource not found");
        }
        Map<UmiTypes, Object> prodLevels = levels(prodDs, binding.getSourceDbName(), binding.getSourceSchemaName());
        Map<UmiTypes, Object> targetLevels = levels(targetDs, binding.getTargetDbName(), binding.getTargetSchemaName());
        String envPair = envName(prodDs) + "/" + envName(targetDs);
        String alignUnsupported = pocAlignUnsupportedReason(prodDs, targetDs);
        boolean pgAlign = alignUnsupported == null && SchemaDialectSupport.isPostgresFamily(prodDs.getDataSourceType());
        String targetSchema = binding.getTargetSchemaName();

        Set<String> prodTables = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        prodTables.addAll(listTableNames(prodDs, prodLevels));
        Set<String> targetTables = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        targetTables.addAll(listTableNames(targetDs, targetLevels));

        Set<String> onlyProd = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        onlyProd.addAll(prodTables);
        onlyProd.removeAll(targetTables);
        Set<String> onlyPoc = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        onlyPoc.addAll(targetTables);
        onlyPoc.removeAll(prodTables);
        Set<String> common = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        common.addAll(prodTables);
        common.retainAll(targetTables);

        log.info("[PocPatrol] run={} binding={} env={} db={}({})->{}({}) tables: source={}, target={}, onlySource={}, onlyTarget={}, common={}",
            runId, binding.getId(), envPair, binding.getSourceDbName(), binding.getSourceDsId(),
            binding.getTargetDbName(), binding.getTargetDsId(),
            prodTables.size(), targetTables.size(), onlyProd.size(), onlyPoc.size(), common.size());

        List<DmPocPatrolItemDO> items = new ArrayList<>();
        int totalTables = onlyProd.size() + onlyPoc.size() + common.size();
        int tableIndex = 0;
        for (String table : onlyProd) {
            if (isCancelRequested(runId)) {
                break;
            }
            RdbTable prodTable = fetchTable(prodDs, prodLevels, table);
            items.add(item(runId, puid, binding, table, PocSyncDef.DIFF_ONLY_PROD, pending,
                SchemaDriftDetailDiffer.onlyOneSideJson(false, true),
                alignUnsupported != null ? SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported))
                    : (pgAlign ? SchemaAlignSqlBuilderPg.buildOnlyProd(targetSchema, prodTable, null)
                        : SchemaAlignSqlBuilder.buildOnlyProd(prodTable))));
            log.info("[PocPatrol] run={} binding={} env={} db={}->{} table={} progress={}/{} diff={}", runId, binding.getId(),
                envPair, binding.getSourceDbName(), binding.getTargetDbName(), table, ++tableIndex, totalTables,
                PocSyncDef.DIFF_ONLY_PROD);
        }
        for (String table : onlyPoc) {
            if (isCancelRequested(runId)) {
                break;
            }
            items.add(item(runId, puid, binding, table, PocSyncDef.DIFF_ONLY_POC, pending,
                SchemaDriftDetailDiffer.onlyOneSideJson(true, false),
                alignUnsupported != null ? SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported))
                    : (pgAlign ? SchemaAlignSqlBuilderPg.buildOnlyPre(targetSchema, table)
                        : SchemaAlignSqlBuilder.buildOnlyPre(table))));
            log.info("[PocPatrol] run={} binding={} env={} db={}->{} table={} progress={}/{} diff={}", runId, binding.getId(),
                envPair, binding.getSourceDbName(), binding.getTargetDbName(), table, ++tableIndex, totalTables,
                PocSyncDef.DIFF_ONLY_POC);
        }
        int compared = 0;
        // MySQL attribute model only when both sides are MySQL-family; PostgreSQL (or a
        // mixed pair) uses the generic + PG attribute block.
        boolean fingerprintMysql = SchemaDialectSupport.isMysqlFamily(prodDs.getDataSourceType())
                                   && SchemaDialectSupport.isMysqlFamily(targetDs.getDataSourceType());
        for (String table : common) {
            if (isCancelRequested(runId)) {
                break;
            }
            if (compared >= tableLimit) {
                log.info("[PocPatrol] binding {} hit table limit {}, {} common tables skipped",
                    binding.getId(), tableLimit, common.size() - compared);
                break;
            }
            sleep(sleepMs);
            RdbTable prodTable = fetchTable(prodDs, prodLevels, table);
            RdbTable targetTable = fetchTable(targetDs, targetLevels, table);
            boolean mismatch = !fingerprintOf(prodTable, fingerprintMysql).equals(fingerprintOf(targetTable, fingerprintMysql));
            if (mismatch) {
                String prodJson = prodTable != null ? SchemaFingerprintUtils.canonicalJson(prodTable, fingerprintMysql) : null;
                String targetJson = targetTable != null ? SchemaFingerprintUtils.canonicalJson(targetTable, fingerprintMysql) : null;
                items.add(item(runId, puid, binding, table, PocSyncDef.DIFF_MISMATCH, pending,
                    SchemaDriftDetailDiffer.diffTableJson(targetJson, prodJson),
                    alignUnsupported != null ? SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported))
                        : (pgAlign ? SchemaAlignSqlBuilderPg.buildMismatch(targetSchema, targetTable, prodTable, null)
                            : SchemaAlignSqlBuilder.buildMismatch(targetTable, prodTable))));
            }
            log.info("[PocPatrol] run={} binding={} env={} db={}->{} table={} progress={}/{} diff={}", runId, binding.getId(),
                envPair, binding.getSourceDbName(), binding.getTargetDbName(), table, ++tableIndex, totalTables,
                mismatch ? PocSyncDef.DIFF_MISMATCH : "NONE");
            compared++;
        }
        for (DmPocPatrolItemDO item : items) {
            this.pocSyncDal.patrolItemMapper().insert(item);
        }
        return items;
    }

    private DmPocPatrolItemDO item(long runId, String puid, DmPocSyncBindingDO binding, String table,
                                   String diffClass, Map<String, String> pending, String detailJson, String alignSql) {
        DmPocPatrolItemDO item = new DmPocPatrolItemDO();
        item.setRunId(runId);
        item.setPrimaryUid(puid);
        item.setBindingId(binding.getId());
        item.setProdDsId(binding.getSourceDsId());
        item.setProdDbName(binding.getSourceDbName());
        item.setTargetDsId(binding.getTargetDsId());
        item.setTargetDbName(binding.getTargetDbName());
        item.setTableName(table);
        item.setDiffClass(diffClass);
        String ref = pending.get(table);
        item.setExplainClass(ref != null ? PocSyncDef.EXPLAIN_PENDING_SYNC : PocSyncDef.EXPLAIN_UNEXPLAINED);
        item.setExplainRef(ref);
        item.setDetailJson(detailJson);
        item.setAlignSql(alignSql);
        return item;
    }

    /**
     * Tables touched by statements that have not succeeded yet in an open POC ticket.
     * Map value = ticket release no, used as the explanation reference.
     */
    private Map<String, String> pendingTables(String puid) {
        Map<String, String> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        List<DmPocReleaseDO> tickets = this.pocSyncDal.releaseMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseDO.class)
                .eq(DmPocReleaseDO::getPrimaryUid, puid)
                .ne(DmPocReleaseDO::getStatus, PocSyncDef.RELEASE_DONE));
        for (DmPocReleaseDO ticket : tickets) {
            List<DmPocReleaseStmtDO> stmts = this.pocSyncDal.releaseStmtMapper().selectList(
                Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                    .eq(DmPocReleaseStmtDO::getPocReleaseId, ticket.getId())
                    .ne(DmPocReleaseStmtDO::getStatus, PocSyncDef.STMT_SUCCESS));
            for (DmPocReleaseStmtDO stmt : stmts) {
                addTables(result, stmt.getSqlContent(), ticket.getReleaseNo());
            }
        }
        // A production change that is still in flight has not been captured yet; do not report
        // its table as unexplained drift while it is about to land.
        for (DmProdReleaseDO release : this.prodReleaseDal.releaseMapper().listActive()) {
            if (!puid.equals(release.getPrimaryUid())) {
                continue;
            }
            for (DmProdReleaseStmtDO stmt : this.prodReleaseDal.stmtMapper().queryByReleaseId(release.getId())) {
                if (PocSyncDef.STMT_SUCCESS.equals(stmt.getExecStatus())) {
                    continue;
                }
                addTables(result, stmt.getSqlContent(), release.getReleaseNo());
            }
        }
        return result;
    }

    private void addTables(Map<String, String> result, String sql, String ref) {
        try {
            for (String table : this.precheckService.extractTables(sql)) {
                result.putIfAbsent(table, ref);
            }
        } catch (Exception e) {
            log.debug("[PocPatrol] table extraction failed for {}: {}", ref, e.getMessage());
        }
    }

    // ==================== schema access ====================

    private List<DmPocSyncBindingDO> enabledBindings(String puid) {
        return this.pocSyncDal.bindingMapper().selectList(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getPrimaryUid, puid)
                .eq(DmPocSyncBindingDO::getStatus, PocSyncDef.STATUS_ENABLED)
                .orderByAsc(DmPocSyncBindingDO::getId));
    }

    private Map<UmiTypes, Object> levels(DmDsDO ds, String dbName, String schemaName) {
        return SchemaLevels.param(this.configService, ds, dbName, schemaName);
    }

    /** Reason the POC←PROD script cannot be rendered, or null when a builder exists for both sides. */
    private static String pocAlignUnsupportedReason(DmDsDO prodDs, DmDsDO targetDs) {
        String reason = SchemaDialectSupport.alignmentUnsupportedReason(prodDs.getDataSourceType(),
            targetDs.getDataSourceType());
        if (reason == null) {
            return null;
        }
        return "PROD " + prodDs.getDataSourceType() + " / POC " + targetDs.getDataSourceType() + ": " + reason;
    }

    /** Environment display name for patrol log context; never fails the patrol. */
    private String envName(DmDsDO ds) {
        if (ds == null || ds.getDsEnvId() == null) {
            return "-";
        }
        try {
            DmSysEnvDO env = systemDal.envMapper().selectById(ds.getDsEnvId());
            if (env != null && StringUtils.isNotBlank(env.getEnvName())) {
                return env.getEnvName();
            }
        } catch (Exception ignored) {
            // log context only
        }
        return String.valueOf(ds.getDsEnvId());
    }

    private List<String> listTableNames(DmDsDO ds, Map<UmiTypes, Object> levels) {
        List<DsElement> elements = this.dsSchemaService.listLeaf(ds, levels, UmiTypes.Table, null, true);
        if (elements == null || elements.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> names = new LinkedHashSet<>();
        for (DsElement element : elements) {
            if (StringUtils.isNotBlank(element.getObjName())) {
                names.add(element.getObjName());
            }
        }
        return new ArrayList<>(names);
    }

    private RdbTable fetchTable(DmDsDO ds, Map<UmiTypes, Object> levels, String table) {
        try {
            Value value = this.dsSchemaService.realTimeFetchSelectObject(ds, levels, table);
            if (value instanceof RdbTable) {
                return (RdbTable) value;
            }
        } catch (Exception e) {
            log.warn("[PocPatrol] fetch table {} from ds {} failed: {}", table, ds.getId(), e.getMessage());
        }
        return null;
    }

    private static String fingerprintOf(RdbTable table, boolean mysqlFamily) {
        return table == null ? SchemaFingerprintUtils.NON_EXISTENT_FINGERPRINT
            : SchemaFingerprintUtils.fingerprint(table, mysqlFamily);
    }

    // ==================== scheduler ====================

    void tick() {
        tickAt(LocalDateTime.now());
    }

    /** Package-private clock-injected variant for deterministic tests. */
    void tickAt(LocalDateTime now) {
        try {
            this.enabled = fetchConfig(CFG_ENABLED, Boolean.class, true);
            if (!this.enabled) {
                return;
            }
            // Weekly cycle: Sunday 22:00 onward. PRE↔PROD runs first; PROD↔POC follows it.
            if (!PatrolSchedule.atOrAfterCycleStart(now) || !preProdReady(now)) {
                return;
            }
            for (String puid : tenantsWithBindings()) {
                Long running = this.pocSyncDal.patrolRunMapper().selectCount(
                    Wrappers.lambdaQuery(DmPocPatrolRunDO.class)
                        .eq(DmPocPatrolRunDO::getPrimaryUid, puid)
                        .eq(DmPocPatrolRunDO::getStatus, PocSyncDef.PATROL_RUNNING));
                if (running != null && running > 0) {
                    continue;
                }
                DmPocPatrolRunDO lastAuto = this.pocSyncDal.patrolRunMapper().selectOne(
                    Wrappers.lambdaQuery(DmPocPatrolRunDO.class)
                        .eq(DmPocPatrolRunDO::getPrimaryUid, puid)
                        .eq(DmPocPatrolRunDO::getTriggerType, PocSyncDef.TRIGGER_AUTO)
                        .orderByDesc(DmPocPatrolRunDO::getId)
                        .last("LIMIT 1"));
                if (lastAuto != null && PatrolSchedule.startedThisCycle(lastAuto.getGmtCreate(), now)) {
                    continue;
                }
                long runId = startRun(puid, PocSyncDef.TRIGGER_AUTO, "SYSTEM", false);
                if (runId > 0) {
                    log.info("[PocPatrol] weekly auto run {} started for tenant {}", runId, puid);
                }
            }
        } catch (Throwable e) {
            log.error("[PocPatrol] tick failed", e);
        }
    }

    /**
     * PROD↔POC waits until the weekly PRE↔PROD run is not RUNNING. If PRE↔PROD patrol is
     * disabled, or its weekly run never started, fall back to the scheduled Sunday night window.
     */
    private boolean preProdReady(LocalDateTime now) {
        DmGovSchemaPatrolRunDO running = this.preProdPatrolDal.runMapper().queryRunning();
        if (running != null) {
            return false;
        }
        boolean preEnabled = fetchConfig(CFG_PRE_ENABLED, Boolean.class, true);
        if (!preEnabled) {
            return PatrolSchedule.withinNightWindow(now);
        }
        DmGovSchemaPatrolRunDO lastAuto = this.preProdPatrolDal.runMapper().queryLatestAuto();
        if (lastAuto != null && PatrolSchedule.startedThisCycle(lastAuto.getGmtCreate(), now)) {
            return true;
        }
        // PRE↔PROD has not started this cycle (scheduler failure / restart). Do not let POC run
        // outside the scheduled night; inside it, give PRE an hour before falling back.
        return PatrolSchedule.withinNightWindow(now) && now.isAfter(PatrolSchedule.cycleStart(now).plusHours(1));
    }

    private List<String> tenantsWithBindings() {
        List<DmPocSyncBindingDO> bindings = this.pocSyncDal.bindingMapper().selectList(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getStatus, PocSyncDef.STATUS_ENABLED)
                .select(DmPocSyncBindingDO::getPrimaryUid));
        Set<String> tenants = new LinkedHashSet<>();
        for (DmPocSyncBindingDO binding : bindings) {
            if (StringUtils.isNotBlank(binding.getPrimaryUid())) {
                tenants.add(binding.getPrimaryUid());
            }
        }
        return new ArrayList<>(tenants);
    }

    private <T> T fetchConfig(String key, Class<T> type, T defaultValue) {
        try {
            return this.systemDal.fetchSystemConf(key, type, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}