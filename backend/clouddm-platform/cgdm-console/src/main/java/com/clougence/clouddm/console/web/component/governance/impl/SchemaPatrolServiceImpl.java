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
package com.clougence.clouddm.console.web.component.governance.impl;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.governance.PatrolItemPage;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilder;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilderPg;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveBatch;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveService;
import com.clougence.clouddm.console.web.component.governance.SchemaDialectSupport;
import com.clougence.clouddm.console.web.component.governance.SchemaDriftDetailDiffer;
import com.clougence.clouddm.console.web.component.governance.SchemaFingerprintUtils;
import com.clougence.clouddm.console.web.component.governance.SchemaLevels;
import com.clougence.clouddm.console.web.component.governance.SchemaPatrolService;
import com.clougence.clouddm.console.web.component.patrol.GhostOldTableCleanupService;
import com.clougence.clouddm.console.web.component.patrol.GhostOldTableNames;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolAlignSqlVO;
import com.clougence.clouddm.console.web.component.schema.DsSchemaService;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolItemVO;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolPairVO;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolRunVO;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.GovSchemaPatrolDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.govpatrol.DmGovSchemaPatrolItemMapper;
import com.clougence.clouddm.platform.dal.mapper.govpatrol.DmGovSchemaPatrolRunMapper;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.govpatrol.DmGovSchemaPatrolItemDO;
import com.clougence.clouddm.platform.dal.model.govpatrol.DmGovSchemaPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketStmtSchemaDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSchemaDO;
import com.clougence.clouddm.sdk.execute.meta.DsElement;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.schema.umi.struts.Value;
import com.clougence.utils.ExceptionUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Schema drift patrol engine (sub-task C).
 * <p>
 * For each enabled db pair, fetches live table structures from both pre and prod
 * sides via DsSchemaService (RSocket to worker — console never connects to user
 * DBs directly). Compares fingerprints, classifies diffs into three explain
 * classes, and persists results.
 * <p>
 * Read-only red line: drift comparison issues only listLeaf and realTimeFetchSelectObject
 * metadata RPCs — never DDL/DML against user databases. The single exception is the weekly
 * AUTO ghost-old-table cleanup ({@link GhostOldTableCleanupService}), which drops expired
 * gh-ost leftovers by design.
 * <p>
 * Throttle: pair-serial, table-serial, inter-table sleep, per-pair table limit,
 * per-pair time budget. Pair-level failure isolation — one pair's error never
 * escapes to the daemon thread.
 */
@Slf4j(topic = "patrol-logger")
@Service
public class SchemaPatrolServiceImpl implements SchemaPatrolService, UnifiedPostConstruct {

    // ==================== config keys ====================
    private static final String CFG_ENABLED         = "govSchemaPatrolEnabled";
    private static final String CFG_TABLE_LIMIT     = "govSchemaPatrolTableLimit";
    private static final String CFG_BUDGET_MIN      = "govSchemaPatrolBudgetMinutes";
    private static final String CFG_SLEEP_MS        = "govSchemaPatrolSleepMs";
    private static final String CFG_KEEP_RUNS       = "govSchemaPatrolKeepRuns";

    // ==================== status / class constants ====================
    private static final String STATUS_RUNNING    = "RUNNING";
    private static final String STATUS_DONE       = "DONE";
    private static final String STATUS_PARTIAL    = "PARTIAL";
    private static final String STATUS_FAILED     = "FAILED";
    private static final String STATUS_CANCELLED  = "CANCELLED";

    private static final String DIFF_ONLY_PRE     = "ONLY_PRE";
    private static final String DIFF_ONLY_PROD    = "ONLY_PROD";
    private static final String DIFF_MISMATCH     = "MISMATCH";

    private static final String EXPLAIN_EXEMPT    = "EXEMPT_ACTIVE";
    private static final String EXPLAIN_PENDING   = "PENDING_RELEASE";
    private static final String EXPLAIN_UNEXPLAINED = "UNEXPLAINED";

    private static final String SYSTEM_OPERATOR    = "SYSTEM";
    private static final String TRIGGER_AUTO       = "AUTO";

    // ==================== dependencies ====================
    @Resource
    private DsSchemaService              dsSchemaService;
    @Resource
    private DmDsConfigService            configService;
    @Resource
    private DbPairDal                   dbPairDal;
    @Resource
    private DataSourceDal               dsDal;
    @Resource
    private ProdReleaseDal             prodReleaseDal;
    @Resource
    private TicketDbStmtDal           ticketDbStmtDal;
    @Resource
    private GovSchemaPatrolDal         govSchemaPatrolDal;
    @Resource
    private SystemDal                  systemDal;
    @Resource
    private ReleaseSchemaPrecheckService precheckService;
    @Resource
    private SchemaArchiveService         schemaArchiveService;
    @Resource
    private GhostOldTableCleanupService  ghostOldTableCleanupService;

    private ExecutorService patrolExecutor;

    /** Run id currently executing in this process's executor; -1 when idle. */
    private final AtomicLong activeRunId         = new AtomicLong(-1);
    /** Run id requested to stop; the executor thread observes it at checkpoints. */
    private final AtomicLong cancelRequestedRunId = new AtomicLong(-1);

    // ==================== lifecycle ====================

    @Override
    public void init() {
        patrolExecutor = Executors.newSingleThreadExecutor(
            ThreadUtils.daemonThreadFactory(this.getClass().getClassLoader(), "SchemaPatrol-exec-%s"));
        // Orphaned RUNNING rows: a run executing when the previous process died can
        // never finish — without cleanup it permanently blocks startRun (collision
        // guard) and the scheduler tick. Mark FAILED so patrol can run again.
        try {
            DmGovSchemaPatrolRunMapper runMapper = govSchemaPatrolDal.runMapper();
            DmGovSchemaPatrolRunDO orphan;
            while ((orphan = runMapper.queryRunning()) != null) {
                runMapper.updateStatus(orphan.getId(), STATUS_FAILED, orphan.getPairsDone(),
                    orphan.getUnexplainedCount(), "Interrupted by server restart");
                log.info("[SchemaPatrol] Orphaned RUNNING run {} marked FAILED on startup", orphan.getId());
            }
        } catch (Exception e) {
            log.warn("[SchemaPatrol] Startup orphan cleanup failed", e);
        }
        log.info("SchemaPatrolService started");
    }

    @Override
    public void stop() {
        if (patrolExecutor != null) {
            patrolExecutor.shutdownNow();
        }
    }

    // ==================== public API ====================

    @Override
    public long startRun(String triggerType, String startedBy, Long pairId) {
        // Collision guard
        DmGovSchemaPatrolRunMapper runMapper = govSchemaPatrolDal.runMapper();
        if (runMapper.queryRunning() != null) {
            log.info("[SchemaPatrol] Skipping {} run — a RUNNING run already exists", triggerType);
            return -1;
        }

        // Resolve pairs
        List<DmDbPairDO> pairs;
        if (pairId != null) {
            DmDbPairDO pair = dbPairDal.pairMapper().selectById(pairId);
            if (pair == null || !"ENABLED".equals(pair.getStatus())) {
                log.warn("[SchemaPatrol] Pair {} not found or not ENABLED", pairId);
                return -1;
            }
            pairs = List.of(pair);
        } else {
            pairs = listEnabledPairs();
            if (pairs.isEmpty()) {
                log.info("[SchemaPatrol] No enabled db pairs — nothing to patrol");
            }
        }

        // Create run row
        DmGovSchemaPatrolRunDO run = new DmGovSchemaPatrolRunDO();
        run.setTriggerType(triggerType);
        run.setStatus(STATUS_RUNNING);
        run.setPairsTotal(pairs.size());
        run.setPairsDone(0);
        run.setUnexplainedCount(0);
        run.setStartedBy(startedBy);
        runMapper.insertRun(run);
        long runId = run.getId();
        log.info("[SchemaPatrol] run={} started: trigger={}, pairs={}, startedBy={}",
            runId, triggerType, pairs.size(), startedBy);

        // Async execute — activeRunId set before submit so stopRun never mistakes
        // a queued run for an orphan (cleared in executeRun's finally).
        activeRunId.set(runId);
        final List<DmDbPairDO> finalPairs = pairs;
        patrolExecutor.submit(() -> {
            try {
                executeRun(runId, finalPairs, triggerType);
            } catch (Exception e) {
                log.error("[SchemaPatrol] executeRun failed for runId={}", runId, e);
                try {
                    runMapper.updateStatus(runId, STATUS_FAILED, 0, 0, truncate(e.getMessage(), 1000));
                } catch (Exception ex) {
                    log.error("[SchemaPatrol] Failed to mark run {} as FAILED", runId, ex);
                }
            }
        });

        return runId;
    }

    @Override
    public String stopRun(long runId) {
        DmGovSchemaPatrolRunDO run = govSchemaPatrolDal.runMapper().queryById(runId);
        if (run == null || !STATUS_RUNNING.equals(run.getStatus())) {
            return STOP_RESULT_NOT_RUNNING;
        }
        if (activeRunId.get() == runId) {
            // Live run in this process — signal the executor thread; it flips the
            // status to CANCELLED at the next per-pair / per-table checkpoint.
            cancelRequestedRunId.set(runId);
            log.info("[SchemaPatrol] Stop requested for active run {}", runId);
            return STOP_RESULT_STOPPING;
        }
        // Orphaned RUNNING row (executor thread died with a previous process) —
        // nobody to signal, mark CANCELLED synchronously.
        govSchemaPatrolDal.runMapper().updateStatus(runId, STATUS_CANCELLED,
            run.getPairsDone(), run.getUnexplainedCount(), "Stopped by user");
        log.info("[SchemaPatrol] Orphaned run {} marked CANCELLED by stop request", runId);
        return STOP_RESULT_STOPPED;
    }

    // ==================== core patrol loop ====================

    @Override
    public List<GovPatrolRunVO> listRuns(int page, int size) {
        IPage<DmGovSchemaPatrolRunDO> pageResult = govSchemaPatrolDal.runMapper()
            .listRuns(new Page<>(page, size));
        List<GovPatrolRunVO> result = new ArrayList<>();
        for (DmGovSchemaPatrolRunDO run : pageResult.getRecords()) {
            result.add(toRunVO(run));
        }
        return result;
    }

    @Override
    public GovPatrolRunDetailVO runDetail(long runId, int page, int size, Long pairId) {
        DmGovSchemaPatrolRunDO run = govSchemaPatrolDal.runMapper().queryById(runId);
        if (run == null) {
            return null;
        }
        GovPatrolRunDetailVO detail = new GovPatrolRunDetailVO();
        detail.setRun(toRunVO(run));
        detail.setPairs(toPairVOs(govSchemaPatrolDal.itemMapper().queryPairsByRunId(runId)));
        PatrolItemPage pageResult = listItems(runId, page, size, pairId);
        detail.setItems(pageResult.getRecords());
        detail.setTotal(pageResult.getTotal());
        return detail;
    }

    @Override
    public PatrolItemPage listItems(long runId, int page, int size, Long pairId) {
        List<DmGovSchemaPatrolItemDO> items = govSchemaPatrolDal.itemMapper()
            .queryByRunIdPage(runId, pairId, (page - 1) * size, size);
        List<GovPatrolItemVO> result = new ArrayList<>();
        for (DmGovSchemaPatrolItemDO item : items) {
            GovPatrolItemVO vo = new GovPatrolItemVO();
            vo.setPairId(item.getPairId());
            vo.setPreDbName(item.getPreDbName());
            vo.setProdDbName(item.getProdDbName());
            vo.setTableName(item.getTableName());
            vo.setDiffClass(item.getDiffClass());
            vo.setExplainClass(item.getExplainClass());
            vo.setExplainRef(item.getExplainRef());
            vo.setDetailJson(item.getDetailJson());
            vo.setAlignSql(item.getDdlSql());
            result.add(vo);
        }
        PatrolItemPage resultPage = new PatrolItemPage();
        resultPage.setRecords(result);
        resultPage.setTotal(govSchemaPatrolDal.itemMapper().countByRunId(runId, pairId));
        return resultPage;
    }

    @Override
    public GovPatrolAlignSqlVO buildAlignSql(long runId, Long pairId) {
        List<DmGovSchemaPatrolItemDO> rows = govSchemaPatrolDal.itemMapper().queryAlignSql(runId, pairId);

        GovPatrolAlignSqlVO vo = new GovPatrolAlignSqlVO();
        List<String> unsupported = new ArrayList<>();
        StringBuilder script = new StringBuilder();
        script.append("-- DBMS schema alignment script\n");
        script.append("-- run: ").append(runId).append('\n');
        script.append("-- target: align PRE (预发) to PROD (生产)\n");
        script.append("-- order: CREATE (prod-only) -> ALTER (mismatch) -> DROP (pre-only)\n\n");

        int tableCount = 0;
        String currentPair = null;
        for (DmGovSchemaPatrolItemDO row : rows) {
            String alignSql = row.getDdlSql();
            if (StringUtils.isBlank(alignSql) || SchemaAlignSqlBuilder.isUnsupportedNote(alignSql)) {
                String reason = SchemaAlignSqlBuilder.unsupportedReason(alignSql);
                String label = row.getPairId() + ":" + row.getTableName();
                unsupported.add(StringUtils.isBlank(reason) ? label : label + " (" + reason + ")");
                continue;
            }
            String pairLabel = row.getPairId() + " (" + row.getPreDbName() + " -> " + row.getProdDbName() + ")";
            if (!pairLabel.equals(currentPair)) {
                currentPair = pairLabel;
                script.append("-- ===== pair ").append(pairLabel).append(" =====\n\n");
            }
            script.append("-- [").append(row.getDiffClass()).append("] ").append(row.getTableName()).append('\n');
            script.append(alignSql).append("\n\n");
            tableCount++;
        }

        vo.setSql(script.toString());
        vo.setTableCount(tableCount);
        vo.setUnsupportedCount(unsupported.size());
        vo.setUnsupportedTables(unsupported);
        return vo;
    }

    private static List<GovPatrolPairVO> toPairVOs(List<DmGovSchemaPatrolItemDO> rows) {
        List<GovPatrolPairVO> result = new ArrayList<>();
        for (DmGovSchemaPatrolItemDO row : rows) {
            GovPatrolPairVO vo = new GovPatrolPairVO();
            vo.setPairId(row.getPairId());
            vo.setPreDbName(row.getPreDbName());
            vo.setProdDbName(row.getProdDbName());
            result.add(vo);
        }
        return result;
    }

    private static GovPatrolRunVO toRunVO(DmGovSchemaPatrolRunDO run) {
        GovPatrolRunVO vo = new GovPatrolRunVO();
        vo.setId(run.getId());
        vo.setGmtCreate(run.getGmtCreate());
        vo.setTriggerType(run.getTriggerType());
        vo.setStatus(run.getStatus());
        vo.setPairsTotal(run.getPairsTotal());
        vo.setPairsDone(run.getPairsDone());
        vo.setUnexplainedCount(run.getUnexplainedCount());
        vo.setError(run.getError());
        vo.setStartedBy(run.getStartedBy());
        return vo;
    }

    // ==================== executeRun (async) ====================

    /** Package-private overload for callers without a trigger context (tests). */
    void executeRun(long runId, List<DmDbPairDO> pairs) {
        executeRun(runId, pairs, null);
    }

    void executeRun(long runId, List<DmDbPairDO> pairs, String triggerType) {
        DmGovSchemaPatrolRunMapper runMapper = govSchemaPatrolDal.runMapper();
        boolean partial = false;
        int totalUnexplained = 0;
        int pairsDone = 0;

        List<String> incompleteReasons = new ArrayList<>();
        List<SchemaArchiveBatch.PairTables> archivePairs = new ArrayList<>();
        try {
            for (DmDbPairDO pair : pairs) {
                if (isCancelRequested(runId)) {
                    break;
                }
                log.info("[SchemaPatrol] run={} progress {}/{}: pair={} start (pre={}/{}, prod={}/{})",
                    runId, pairsDone + 1, pairs.size(), pair.getId(),
                    pair.getPreDsId(), pair.getPreDbName(), pair.getProdDsId(), pair.getProdDbName());
                try {
                    PairResult result = patrolPair(pair, runId, triggerType);
                    totalUnexplained += result.unexplainedCount;
                    if (result.partial) {
                        partial = true;
                        incompleteReasons.addAll(result.partialReasons);
                    }
                    archivePairs.add(toArchivePair(pair, result));
                } catch (Exception e) {
                    log.error("[SchemaPatrol] Pair {} (pre={},prod={}) failed: {}",
                        pair.getId(), pair.getPreDbName(), pair.getProdDbName(), e.getMessage(), e);
                    partial = true;
                    incompleteReasons.add(pairLabel(pair) + ": patrol failed — " + truncate(e.getMessage(), 200));
                }
                try {
                    runMapper.incrementPairsDone(runId);
                } catch (Exception e) {
                    log.warn("[SchemaPatrol] Failed to increment pairs_done for run {}", runId, e);
                }
                pairsDone++;
                log.info("[SchemaPatrol] run={} progress {}/{}: pair={} finished", runId, pairsDone, pairs.size(), pair.getId());
            }

            String status;
            String error = null;
            if (isCancelRequested(runId)) {
                status = STATUS_CANCELLED;
                int notPatrolled = pairs.size() - pairsDone;
                incompleteReasons.add(0, notPatrolled > 0
                    ? "Stopped by user: " + notPatrolled + " of " + pairs.size() + " pairs not patrolled"
                    : "Stopped by user");
            } else {
                status = partial ? STATUS_PARTIAL : STATUS_DONE;
            }
            if (!incompleteReasons.isEmpty()) {
                // error column doubles as the incomplete-parts note (varchar 1024, zero DDL)
                error = truncate(String.join("\n", incompleteReasons), 1000);
            }
            runMapper.updateStatus(runId, status, pairsDone, totalUnexplained, error);

            // Archive after the patrol status is final: the archive is an audit record,
            // not part of patrol semantics, and its failure must not affect the run.
            archiveRunStructures(runId, triggerType, status, pairs.size(), archivePairs, incompleteReasons);

            // Retention cleanup
            int keepRuns = fetchConfig(CFG_KEEP_RUNS, Integer.class, 30);
            try {
                govSchemaPatrolDal.itemMapper().deleteItemsByOldRuns(keepRuns);
                runMapper.deleteOldRuns(keepRuns);
            } catch (Exception e) {
                log.warn("[SchemaPatrol] Retention cleanup failed for run {}", runId, e);
            }

            log.info("[SchemaPatrol] Run {} completed: status={}, pairs={}/{}, unexplained={}",
                runId, status, pairsDone, pairs.size(), totalUnexplained);
        } finally {
            cancelRequestedRunId.compareAndSet(runId, -1);
            activeRunId.compareAndSet(runId, -1);
        }
    }

    private boolean isCancelRequested(long runId) {
        return cancelRequestedRunId.get() == runId;
    }

    private static SchemaArchiveBatch.PairTables toArchivePair(DmDbPairDO pair, PairResult result) {
        SchemaArchiveBatch.PairTables archivePair = new SchemaArchiveBatch.PairTables();
        archivePair.setPairId(pair.getId());
        archivePair.setProdDsId(pair.getProdDsId());
        archivePair.setProdDbName(pair.getProdDbName());
        archivePair.setProdSchemaName(pair.getProdSchemaName());
        archivePair.setMysqlFamily(result.mysqlFamily);
        archivePair.getTables().addAll(result.archiveTables);
        return archivePair;
    }

    /**
     * Persist the production structures this run fetched. Never fails the run: the
     * patrol has already finished, and a broken archive is retried on the next
     * weekly cycle rather than by turning a good patrol into a failed one.
     */
    private void archiveRunStructures(long runId, String triggerType, String status, int pairsTotal,
                                      List<SchemaArchiveBatch.PairTables> archivePairs, List<String> notes) {
        if (archivePairs.isEmpty()) {
            return;
        }
        SchemaArchiveBatch batch = new SchemaArchiveBatch();
        batch.setPatrolRunId(runId);
        batch.setTriggerType(triggerType);
        batch.setPatrolStatus(status);
        batch.setPairsTotal(pairsTotal);
        batch.getPairs().addAll(archivePairs);
        batch.getNotes().addAll(notes);
        try {
            schemaArchiveService.archivePatrolRun(batch);
        } catch (Exception e) {
            log.error("[SchemaPatrol] Failed to archive production structures for run {}", runId, e);
        }
    }

    /** "Pair 3 (pre_db <-> prod_db)" — label used in incomplete-parts notes. */
    private static String pairLabel(DmDbPairDO pair) {
        return "Pair " + pair.getId() + " (" + pair.getPreDbName() + " <-> " + pair.getProdDbName() + ")";
    }

    // ==================== per-pair patrol ====================

    PairResult patrolPair(DmDbPairDO pair, long runId) throws Exception {
        return patrolPair(pair, runId, null);
    }

    PairResult patrolPair(DmDbPairDO pair, long runId, String triggerType) throws Exception {
        PairResult result = new PairResult();

        long preDsId = pair.getPreDsId();
        long prodDsId = pair.getProdDsId();
        String preDb = pair.getPreDbName();
        String prodDb = pair.getProdDbName();

        // Resolve DS identities
        DmDsMapper dsMapper = dsDal.dsMapper();
        DmDsDO preDsDO = dsMapper.queryDsIdentityById(preDsId);
        DmDsDO prodDsDO = dsMapper.queryDsIdentityById(prodDsId);
        if (preDsDO == null || prodDsDO == null) {
            log.warn("[SchemaPatrol] DS not found for pair {}: pre={}, prod={}",
                pair.getId(), preDsId, prodDsId);
            result.partial = true;
            result.partialReasons.add(pairLabel(pair) + ": datasource not found (pre dsId="
                + preDsId + ", prod dsId=" + prodDsId + ")");
            return result;
        }

        // Build levelsParam for both sides
        Map<UmiTypes, Object> preLevelsParam = buildLevelsParam(preDsDO, preDb, pair.getPreSchemaName());
        Map<UmiTypes, Object> prodLevelsParam = buildLevelsParam(prodDsDO, prodDb, pair.getProdSchemaName());

        // Alignment DDL is rendered by the MySQL or PostgreSQL builder. Unsupported or
        // mixed-family pairs are recorded as an explicit unsupported note instead of
        // emitting foreign syntax (or silently nothing).
        String alignUnsupported = alignUnsupportedReason(preDsDO, prodDsDO);
        boolean pgAlign = alignUnsupported == null && SchemaDialectSupport.isPostgresFamily(preDsDO.getDataSourceType());
        String preSchema = pair.getPreSchemaName();
        result.mysqlFamily = SchemaDialectSupport.isMysqlFamily(prodDsDO.getDataSourceType());
        // Only both-MySQL pairs use the MySQL attribute model; a PostgreSQL pair (or a
        // mixed pair, which cannot be equivalent anyway) compares generic + PG attributes.
        boolean fingerprintMysql = SchemaDialectSupport.isMysqlFamily(preDsDO.getDataSourceType())
                                   && SchemaDialectSupport.isMysqlFamily(prodDsDO.getDataSourceType());

        // Log context: environment of each side, so a patrol line can be tied to
        // PRE/PROD (or a custom env name) without joining datasource rows by hand.
        String envPair = envName(preDsDO) + "/" + envName(prodDsDO);

        // Build explain context (EXEMPT_ACTIVE + PENDING_RELEASE table sets)
        ExplainContext ctx = buildExplainContext(pair);

        // Fetch table lists (refreshCache=true to discover out-of-band tables).
        // gh-ost cut-over leftovers (_<table>_<timestamp>_del) are not schema content: keep them
        // out of the drift diff on every run, and let the weekly AUTO run drop expired ones.
        List<String> preTables = new ArrayList<>(listTableNames(preDsDO, preLevelsParam));
        List<String> prodTables = new ArrayList<>(listTableNames(prodDsDO, prodLevelsParam));
        List<String> preGhostOldTables = removeGhostOldTables(preTables);
        List<String> prodGhostOldTables = removeGhostOldTables(prodTables);
        if (TRIGGER_AUTO.equals(triggerType)) {
            LocalDateTime now = LocalDateTime.now();
            this.ghostOldTableCleanupService.cleanupExpired(runId, pair.getId(), "PRE", preDsDO, preDb, preGhostOldTables, now);
            this.ghostOldTableCleanupService.cleanupExpired(runId, pair.getId(), "PROD", prodDsDO, prodDb, prodGhostOldTables, now);
        }

        Set<String> preSet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        preSet.addAll(preTables);
        Set<String> prodSet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        prodSet.addAll(prodTables);

        // Compute diffs
        Set<String> onlyPre = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        onlyPre.addAll(preSet);
        onlyPre.removeAll(prodSet);

        Set<String> onlyProd = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        onlyProd.addAll(prodSet);
        onlyProd.removeAll(preSet);

        Set<String> common = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        common.addAll(preSet);
        common.retainAll(prodSet);

        log.info("[SchemaPatrol] run={} pair={} env={} db={}<->{} tables: pre={}, prod={}, onlyPre={}, onlyProd={}, common={}",
            runId, pair.getId(), envPair, preDb, prodDb, preSet.size(), prodSet.size(), onlyPre.size(), onlyProd.size(), common.size());

        List<DmGovSchemaPatrolItemDO> items = new ArrayList<>();
        int totalTables = onlyPre.size() + onlyProd.size() + common.size();
        int tableIndex = 0;

        // One-sided tables (ONLY_PRE / ONLY_PROD): existence is already known from
        // the two table lists — no live fetch, no throttle, no cancel checkpoint;
        // every one-sided table gets its diff item directly.
        for (String table : onlyPre) {
            String detail = SchemaDriftDetailDiffer.onlyOneSideJson(true, false);
            ExplainResult explain = classifyExplain(table, DIFF_ONLY_PRE, ctx);
            items.add(buildItem(runId, pair, table, DIFF_ONLY_PRE, explain, detail,
                alignUnsupported != null ? SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported))
                    : (pgAlign ? SchemaAlignSqlBuilderPg.buildOnlyPre(preSchema, table)
                        : SchemaAlignSqlBuilder.buildOnlyPre(table))));
            log.info("[SchemaPatrol] run={} pair={} env={} db={}<->{} table={} progress={}/{} diff={}", runId, pair.getId(),
                envPair, preDb, prodDb, table, ++tableIndex, totalTables, DIFF_ONLY_PRE);
        }
        for (String table : onlyProd) {
            if (isCancelRequested(runId)) break;
            String detail = SchemaDriftDetailDiffer.onlyOneSideJson(false, true);
            ExplainResult explain = classifyExplain(table, DIFF_ONLY_PROD, ctx);
            // Fetched once: the same RdbTable feeds the diff item's CREATE text and the archive.
            RdbTable prodTable = fetchTable(prodDsDO, prodLevelsParam, table);
            result.archiveTables.add(archiveEntry(table, prodTable));
            String ddlSql = buildOnlyProdSql(table, prodTable, alignUnsupported, pgAlign, preSchema);
            items.add(buildItem(runId, pair, table, DIFF_ONLY_PROD, explain, detail, ddlSql));
            log.info("[SchemaPatrol] run={} pair={} env={} db={}<->{} table={} progress={}/{} diff={}", runId, pair.getId(),
                envPair, preDb, prodDb, table, ++tableIndex, totalTables, DIFF_ONLY_PROD);
        }

        // Common tables (MISMATCH check): two live structure fetches per table —
        // the only section issuing per-table RPCs, so throttling (sleep / table
        // limit / time budget) and cancel checkpoints apply here only.
        int tableLimit = fetchConfig(CFG_TABLE_LIMIT, Integer.class, 2000);
        long sleepMs = fetchConfig(CFG_SLEEP_MS, Long.class, 50L);
        long budgetMs = fetchConfig(CFG_BUDGET_MIN, Long.class, 30L) * 60_000L;

        long startTime = System.currentTimeMillis();
        int compared = 0;
        boolean budgetExceeded = false;
        for (String table : common) {
            if (isCancelRequested(runId)) break;
            if (compared >= tableLimit || budgetExceeded) break;
            budgetExceeded = checkBudget(startTime, budgetMs);
            if (budgetExceeded) break;
            sleep(sleepMs);

            RdbTable preTable = fetchTable(preDsDO, preLevelsParam, table);
            RdbTable prodTable = fetchTable(prodDsDO, prodLevelsParam, table);
            result.archiveTables.add(archiveEntry(table, prodTable));

            String preFp = fingerprintOf(preTable, fingerprintMysql);
            String prodFp = fingerprintOf(prodTable, fingerprintMysql);

            boolean mismatch = !preFp.equals(prodFp);
            if (mismatch) {
                String preJson = preTable != null ? SchemaFingerprintUtils.canonicalJson(preTable, fingerprintMysql) : null;
                String prodJson = prodTable != null ? SchemaFingerprintUtils.canonicalJson(prodTable, fingerprintMysql) : null;
                String detail = SchemaDriftDetailDiffer.diffTableJson(preJson, prodJson);
                ExplainResult explain = classifyExplain(table, DIFF_MISMATCH, ctx);
                String ddlSql = buildMismatchSql(table, preTable, prodTable, alignUnsupported, pgAlign, preSchema);
                items.add(buildItem(runId, pair, table, DIFF_MISMATCH, explain, detail, ddlSql));
            }
            log.info("[SchemaPatrol] run={} pair={} env={} db={}<->{} table={} progress={}/{} diff={}", runId, pair.getId(),
                envPair, preDb, prodDb, table, ++tableIndex, totalTables, mismatch ? DIFF_MISMATCH : "NONE");
            compared++;
        }

        if (compared >= tableLimit) {
            log.info("[SchemaPatrol] Pair {} hit table limit ({}), marking PARTIAL", pair.getId(), tableLimit);
            result.partial = true;
            result.partialReasons.add(pairLabel(pair) + ": table limit " + tableLimit + " hit, "
                + (common.size() - compared) + " of " + common.size() + " common tables not compared");
        }
        if (budgetExceeded) {
            log.info("[SchemaPatrol] Pair {} exceeded time budget ({}ms), marking PARTIAL", pair.getId(), budgetMs);
            result.partial = true;
            result.partialReasons.add(pairLabel(pair) + ": time budget " + (budgetMs / 60_000L)
                + " min exhausted, " + (common.size() - compared) + " of " + common.size() + " common tables not compared");
        }

        // Batch insert items
        if (!items.isEmpty()) {
            govSchemaPatrolDal.itemMapper().batchInsert(items);
        }

        // Count unexplained
        for (DmGovSchemaPatrolItemDO item : items) {
            if (EXPLAIN_UNEXPLAINED.equals(item.getExplainClass())) {
                result.unexplainedCount++;
            }
        }

        log.info("[SchemaPatrol] Pair {} (pre={}/{}, prod={}/{}) done: {} diff items, {} unexplained",
            pair.getId(), preDsId, preDb, prodDsId, prodDb, items.size(), result.unexplainedCount);

        return result;
    }

    // ==================== explain context ====================

    private ExplainContext buildExplainContext(DmDbPairDO pair) {
        Map<String, String> exemptActiveTables = new TreeMapCI<>();
        Map<String, String> pendingReleaseTables = new TreeMapCI<>();

        // EXEMPT_ACTIVE: active releases touching this pair's prod DB
        List<DmProdReleaseDO> activeReleases = prodReleaseDal.releaseMapper().listActive();
        for (DmProdReleaseDO release : activeReleases) {
            List<DmProdReleaseStmtDO> stmts = prodReleaseDal.stmtMapper().queryByReleaseId(release.getId());
            for (DmProdReleaseStmtDO stmt : stmts) {
                // Filter to this pair's prod DB
                if (!pair.getProdDsId().equals(stmt.getProdDsId()) ||
                    !pair.getProdDbName().equals(stmt.getProdDbName())) {
                    continue;
                }
                // Get tables from schema snapshot rows
                List<DmProdReleaseStmtSchemaDO> schemaRows = prodReleaseDal.schemaMapper()
                    .queryByReleaseStmtId(stmt.getId());
                if (!schemaRows.isEmpty()) {
                    for (DmProdReleaseStmtSchemaDO row : schemaRows) {
                        exemptActiveTables.put(row.getTableName(), release.getReleaseNo());
                    }
                } else {
                    // No snapshot rows — extract tables from SQL content
                    Set<String> extracted = precheckService.extractTables(stmt.getSqlContent());
                    for (String table : extracted) {
                        exemptActiveTables.put(table, release.getReleaseNo());
                    }
                }
            }
        }

        // PENDING_RELEASE: SUCCESS pre stmts not merged into any release
        List<DmTicketDbStmtDO> preStmts = ticketDbStmtDal.stmtMapper()
            .queryByDsAndDb(pair.getPreDsId(), pair.getPreDbName());
        for (DmTicketDbStmtDO stmt : preStmts) {
            if (!"SUCCESS".equals(stmt.getExecStatus())) {
                continue;
            }
            // Check if merged
            DmProdReleaseStmtDO merged = prodReleaseDal.stmtMapper()
                .queryBySourceStmtId(stmt.getId());
            if (merged != null) {
                continue; // already merged — not pending
            }
            // Get snapshot tables
            List<DmTicketStmtSchemaDO> snapshotRows = ticketDbStmtDal.schemaMapper()
                .queryByStmtId(stmt.getId());
            for (DmTicketStmtSchemaDO row : snapshotRows) {
                pendingReleaseTables.put(row.getTableName(), String.valueOf(stmt.getTicketId()));
            }
        }

        return new ExplainContext(exemptActiveTables, pendingReleaseTables);
    }

    private ExplainResult classifyExplain(String tableName, String diffClass, ExplainContext ctx) {
        // 1. EXEMPT_ACTIVE takes priority
        String releaseNo = ctx.exemptActiveTables.get(tableName);
        if (releaseNo != null) {
            return new ExplainResult(EXPLAIN_EXEMPT, releaseNo);
        }
        // 2. ONLY_PROD is always prod-leading — never PENDING_RELEASE
        if (DIFF_ONLY_PROD.equals(diffClass)) {
            return new ExplainResult(EXPLAIN_UNEXPLAINED, null);
        }
        // 3. ONLY_PRE or MISMATCH — check PENDING_RELEASE (pre-leading only)
        String ticketRef = ctx.pendingReleaseTables.get(tableName);
        if (ticketRef != null) {
            return new ExplainResult(EXPLAIN_PENDING, ticketRef);
        }
        // 4. No explanation source — real drift
        return new ExplainResult(EXPLAIN_UNEXPLAINED, null);
    }

    // ==================== helper methods ====================

    private List<DmDbPairDO> listEnabledPairs() {
        LambdaQueryWrapper<DmDbPairDO> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(DmDbPairDO::getStatus, "ENABLED");
        return dbPairDal.pairMapper().selectList(wrapper);
    }

    private Map<UmiTypes, Object> buildLevelsParam(DmDsDO dsDO, String dbName, String schemaName) {
        return SchemaLevels.param(configService, dsDO, dbName, schemaName);
    }

    private List<String> listTableNames(DmDsDO dsDO, Map<UmiTypes, Object> levelsParam) {
        List<DsElement> elements = dsSchemaService.listLeaf(dsDO, levelsParam, UmiTypes.Table, null, true);
        if (elements == null || elements.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (DsElement e : elements) {
            if (e.getObjName() != null && !e.getObjName().isEmpty()) {
                names.add(e.getObjName());
            }
        }
        return names;
    }

    /** Removes gh-ost old tables from {@code tables} and returns the removed names. */
    private static List<String> removeGhostOldTables(List<String> tables) {
        List<String> removed = new ArrayList<>();
        tables.removeIf(name -> {
            if (!GhostOldTableNames.isGhostOldTable(name)) {
                return false;
            }
            removed.add(name);
            return true;
        });
        return removed;
    }

    private RdbTable fetchTable(DmDsDO dsDO, Map<UmiTypes, Object> levelsParam, String tableName) {
        try {
            Value value = dsSchemaService.realTimeFetchSelectObject(dsDO, levelsParam, tableName);
            if (value instanceof RdbTable) {
                return (RdbTable) value;
            }
        } catch (Exception e) {
            log.warn("[SchemaPatrol] Failed to fetch table {} from DS {}: {}",
                tableName, dsDO.getId(), e.getMessage());
        }
        return null;
    }

    private static String fingerprintOf(RdbTable table, boolean mysqlFamily) {
        if (table == null) {
            return SchemaFingerprintUtils.NON_EXISTENT_FINGERPRINT;
        }
        return SchemaFingerprintUtils.fingerprint(table, mysqlFamily);
    }

    private boolean checkBudget(long startTime, long budgetMs) {
        return (System.currentTimeMillis() - startTime) >= budgetMs;
    }

    private void sleep(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private DmGovSchemaPatrolItemDO buildItem(long runId, DmDbPairDO pair, String tableName,
                                               String diffClass, ExplainResult explain, String detailJson, String ddlSql) {
        DmGovSchemaPatrolItemDO item = new DmGovSchemaPatrolItemDO();
        item.setRunId(runId);
        item.setPairId(pair.getId());
        item.setPreDsId(pair.getPreDsId());
        item.setPreDbName(pair.getPreDbName());
        item.setProdDsId(pair.getProdDsId());
        item.setProdDbName(pair.getProdDbName());
        item.setTableName(tableName);
        item.setDiffClass(diffClass);
        item.setExplainClass(explain.explainClass);
        item.setExplainRef(explain.ref);
        item.setDetailJson(detailJson);
        item.setDdlSql(ddlSql);
        return item;
    }

    /**
     * PROD-only table: emit the CREATE TABLE from the structure already fetched for
     * the archive. A missing structure is not fatal — the diff item is still
     * reported, only without SQL.
     */
    private String buildOnlyProdSql(String table, RdbTable prodTable, String alignUnsupported,
                                    boolean pgAlign, String preSchema) {
        if (alignUnsupported != null) {
            return SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported));
        }
        List<String> reasons = new ArrayList<>();
        try {
            String sql = pgAlign ? SchemaAlignSqlBuilderPg.buildOnlyProd(preSchema, prodTable, reasons)
                : SchemaAlignSqlBuilder.buildOnlyProd(prodTable, reasons);
            return sql != null ? sql : SchemaAlignSqlBuilder.unsupportedComment(reasons);
        } catch (Exception e) {
            log.warn("[SchemaPatrol] Failed to build create SQL for table {}, msg={}", table, ExceptionUtils.getRootCauseMessage(e));
            return SchemaAlignSqlBuilder.unsupportedComment(List.of("failed to build DDL: " + ExceptionUtils.getRootCauseMessage(e)));
        }
    }

    private String buildMismatchSql(String table, RdbTable preTable, RdbTable prodTable, String alignUnsupported,
                                    boolean pgAlign, String preSchema) {
        if (alignUnsupported != null) {
            return SchemaAlignSqlBuilder.unsupportedComment(List.of(alignUnsupported));
        }
        List<String> reasons = new ArrayList<>();
        try {
            String sql = pgAlign ? SchemaAlignSqlBuilderPg.buildMismatch(preSchema, preTable, prodTable, reasons)
                : SchemaAlignSqlBuilder.buildMismatch(preTable, prodTable, reasons);
            return sql != null ? sql : SchemaAlignSqlBuilder.unsupportedComment(reasons);
        } catch (Exception e) {
            log.warn("[SchemaPatrol] Failed to build alter SQL for table {}, msg={}", table, ExceptionUtils.getRootCauseMessage(e));
            return SchemaAlignSqlBuilder.unsupportedComment(List.of("failed to build DDL: " + ExceptionUtils.getRootCauseMessage(e)));
        }
    }

    /** Reason the PRE→PROD script cannot be rendered, or null when a builder exists for both sides. */
    private static String alignUnsupportedReason(DmDsDO preDsDO, DmDsDO prodDsDO) {
        String reason = SchemaDialectSupport.alignmentUnsupportedReason(preDsDO.getDataSourceType(),
            prodDsDO.getDataSourceType());
        if (reason == null) {
            return null;
        }
        return "PRE " + preDsDO.getDataSourceType() + " / PROD " + prodDsDO.getDataSourceType() + ": " + reason;
    }

    /** One archive entry per production table the patrol saw; a failed fetch is recorded explicitly. */
    private static SchemaArchiveBatch.TableStructure archiveEntry(String table, RdbTable prodTable) {
        SchemaArchiveBatch.TableStructure entry = new SchemaArchiveBatch.TableStructure();
        entry.setTableName(table);
        entry.setTable(prodTable);
        if (prodTable == null) {
            entry.setError("structure not fetched");
        }
        return entry;
    }

    private <T> T fetchConfig(String key, Class<T> type, T defaultValue) {
        try {
            return systemDal.fetchSystemConf(key, type, defaultValue);
        } catch (Exception e) {
            log.warn("[SchemaPatrol] Failed to read config {}: {}", key, e.getMessage());
            return defaultValue;
        }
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

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    // ==================== inner types ====================

    static class PairResult {
        int  unexplainedCount;
        boolean partial;
        /** Production structures seen by this pair — handed to the long-term archive after the run. */
        final List<SchemaArchiveBatch.TableStructure> archiveTables = new ArrayList<>();
        /** False when the production dialect has no MySQL-family archive DDL rendering. */
        boolean mysqlFamily = true;
        /** Human-readable reasons for partial completion (surfaced via run.error → detail modal). */
        final List<String> partialReasons = new ArrayList<>();
    }

    static class ExplainResult {
        final String explainClass;
        final String ref;

        ExplainResult(String explainClass, String ref) {
            this.explainClass = explainClass;
            this.ref = ref;
        }
    }

    static class ExplainContext {
        final Map<String, String> exemptActiveTables;
        final Map<String, String> pendingReleaseTables;

        ExplainContext(Map<String, String> exemptActiveTables, Map<String, String> pendingReleaseTables) {
            this.exemptActiveTables = exemptActiveTables;
            this.pendingReleaseTables = pendingReleaseTables;
        }
    }

    /** Case-insensitive TreeMap for table name lookups. */
    static class TreeMapCI<V> extends java.util.TreeMap<String, V> {
        TreeMapCI() {
            super(String.CASE_INSENSITIVE_ORDER);
        }
    }
}
