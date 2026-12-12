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
package com.clougence.clouddm.console.web.component.execute.impl;

import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.sql.Timestamp;
import com.clougence.clouddm.console.web.component.governance.ReleaseExecutionPolicy;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.api.common.GlobalConfUtils;
import com.clougence.clouddm.api.common.exception.DmErrorCode;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.console.autoexec.AutoExecTaskPackageInfo;
import com.clougence.clouddm.api.console.autoexec.ErrorStrategy;
import com.clougence.clouddm.api.sidecar.autoexec.AutoExecJobDTO;
import com.clougence.clouddm.api.sidecar.autoexec.AutoExecRService;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.comm.model.RSocketSendDTO;
import com.clougence.clouddm.comm.model.RSocketSendType;
import com.clougence.clouddm.console.web.component.analysis.AnalysisQueryOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisFeature;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.model.AutoExecCreateMO;
import com.clougence.clouddm.console.web.component.file.LocalFileService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.vo.DmPageVO;
import com.clougence.clouddm.console.web.model.vo.ticket.DmAutoExecJobVO;
import com.clougence.clouddm.console.web.model.vo.ticket.DmAutoExecTaskVO;
import com.clougence.clouddm.console.web.service.security.AuditService;
import com.clougence.clouddm.console.web.util.CallUtils;
import com.clougence.clouddm.console.web.util.DmDsUtils;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.console.web.util.MessageUtils;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ObjectCacheDao;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.entry.DsCacheEntry;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysWorkerDO;
import com.clougence.clouddm.platform.dal.model.system.SysAttachmentType;
import com.clougence.clouddm.platform.dal.util.PageObj;
import com.clougence.clouddm.platform.dal.util.PageUtils;
import com.clougence.clouddm.platform.plugin.PluginManager;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.execute.session.QueryResultConf;
import com.clougence.clouddm.sdk.execute.session.SessionContextDTO;
import com.clougence.clouddm.sdk.execute.session.SessionSpi;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.format.DateFormatType;
import com.fasterxml.jackson.core.JsonGenerator;
import com.google.common.base.Utf8;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class AutoExecServiceImpl implements AutoExecService {
    private static final int           AUTO_EXEC_TASK_INSERT_BATCH_SIZE = 100;
    private static final long          AUTO_EXEC_TASK_INSERT_MAX_BYTES  = 4L * 1024 * 1024;
    private static final String        TICKET_TYPE_PROD_DML = "PROD_DML";
    private static final String        SYSTEM_OPERATOR = "SYSTEM";
    private static final int           TASK_FETCH_BATCH_SIZE            = 100;
    @Resource
    private com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter sqlUnitJobAdapter;
    @Resource
    private com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService sqlExecutionStates;
    @Resource
    private com.clougence.clouddm.api.sidecar.autoexec.SqlUnitExecRService sqlUnitExecRService;
    @Resource
    private SystemDal                  systemDal;
    @Resource
    private ExecutionDal               execDal;
    @Resource
    private com.clougence.clouddm.platform.dal.access.ApprovalDal approvalDal;
    @Resource
    private DataSourceDal              dsDal;
    @Resource
    private ObjectCacheDao             cacheDao;
    @Resource
    private AutoExecRService           execRService;
    @Resource
    private DmDsConfigService          configService;
    @Resource
    private ApprovalStateService       approvalStateService;
    @Resource
    private QueryAnalysisService       analysisService;
    @Resource
    private AuditService               auditService;
    @Resource
    private LocalFileService           localFileService;
    @Resource
    private PlatformTransactionManager txManager;
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.service.approval.ApprovalControlService approvalControlService;
    // @Lazy: B6 M2 segment orchestration — the orchestrator lazy-reaches this service back
    //   (chain-dispatch of the next AUTOEXEC segment) — safe-side proxy injection (iron rule).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.TicketSegmentService ticketSegmentService;
    // @Lazy: ADR-013 M2 release-chain segment orchestration — the orchestrator lazy-reaches this
    //   service back (createReleaseSegmentJob / startJob / advanceReleaseChainUnderLock) — safe-side
    //   proxy injection (iron rule). SEPARATE from ticketSegmentService (two-chain writer isolation).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ReleaseSegmentService releaseSegmentService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService releaseUnitRouteService;
    // POC env sync capture hook. The service never throws and is null-guarded for unit tests
    // that instantiate this class without Spring injection.
    @Resource
    private com.clougence.clouddm.console.web.component.pocsync.PocReleaseCaptureService pocReleaseCaptureService;
    @Resource
    private com.clougence.clouddm.console.web.service.governance.GovExecutionGuardService govExecutionGuardService;
    @Resource
    private com.clougence.clouddm.platform.dal.access.TicketDbStmtDal ticketDbStmtDal;
    @Resource
    private com.clougence.clouddm.platform.dal.access.ProdReleaseDal prodReleaseDal;
    @Resource
    private com.clougence.clouddm.platform.dal.access.DbChangeEventDal dbChangeEventDal;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine releaseStateMachine;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService releaseSchemaPrecheckService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService releaseSchemaDiffService;
    // ADR-011: governed override consumption at the chain-advance schema gates (single-use CAS)
    @Resource
    private com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService schemaGateOverrideService;

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void createJob(AutoExecCreateMO request, Stream<SplitScript> scripts) {
        if (StringUtils.isBlank(request.getJobBizId())) {
            throw new IllegalArgumentException("Auto execution job biz id is required.");
        }
        if (request.getErrorStrategy() == ErrorStrategy.RETRY) {
            if (request.getRetryWaitTime() == null || request.getRetryCount() == null) {
                throw new ErrorMessageException("retry wait time or retry count not should be null");
            }
            if (request.getRetryWaitTime() < 0 || request.getRetryCount() < 0) {
                throw new ErrorMessageException("retry wait time or retry count should be greater than 0");
            }
        }

        String bizId = request.getBizId();
        DmExecAutoJobDO job = new DmExecAutoJobDO();
        job.setLevels(request.getDsLevels().dbLevels());
        job.setDataSourceId(request.getDsLevels().dsDO().getId());
        job.setDependOnBizId(bizId);
        job.setBizId(request.getJobBizId());
        job.setExecType(request.getExecType());
        job.setStatus(AutoExecJobStatus.PREPARING);

        RsExecAutoJobConfigObj jobConfig = new RsExecAutoJobConfigObj();
        jobConfig.setEnableTransactional(request.isTransactional());
        jobConfig.setRetryWaitTime(request.getRetryWaitTime());
        jobConfig.setErrorStrategy(request.getErrorStrategy());
        jobConfig.setRetryCount(request.getRetryCount());
        jobConfig.setLanguageTag(request.getLanguageTag());
        job.setConfig(jobConfig);
        if (job.getExecType() == AutoExecType.IMMEDIATE) {
            job.setScheduleTime(new Date());
        } else {
            job.setScheduleTime(new Date(request.getExecTime()));
        }

        this.execDal.autoJobMapper().insert(job);

        try {
            int order = 1;
            long taskBatchBytes = 0;
            List<DmExecAutoTaskDO> taskBatch = new ArrayList<>(AUTO_EXEC_TASK_INSERT_BATCH_SIZE);
            Iterator<SplitScript> iterator = scripts.iterator();
            while (iterator.hasNext()) {
                SplitScript script = iterator.next();
                long scriptBytes = Utf8.encodedLength(script.getScript());
                if (!taskBatch.isEmpty() && taskBatchBytes + scriptBytes > AUTO_EXEC_TASK_INSERT_MAX_BYTES) {
                    if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                        throw new IllegalStateException("Batch insert auto execution tasks failed.");
                    }
                    taskBatch.clear();
                    taskBatchBytes = 0;
                }

                DmExecAutoTaskDO execTask = new DmExecAutoTaskDO();
                execTask.setExecSql(script.getScript());
                execTask.setExecOrder(order++);
                execTask.setStatus(AutoExecTaskStatus.WAIT_EXEC);
                execTask.setAutoExecJobId(job.getId());
                execTask.setBizId(DmTeamUtils.nextExecTaskBizId());
                execTask.setQueryId(UUID.randomUUID().toString());
                taskBatch.add(execTask);
                taskBatchBytes += scriptBytes;
                if (taskBatch.size() == AUTO_EXEC_TASK_INSERT_BATCH_SIZE) {
                    if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                        throw new IllegalStateException("Batch insert auto execution tasks failed.");
                    }
                    taskBatch.clear();
                    taskBatchBytes = 0;
                }
            }

            if (order == 1) {
                throw new IllegalStateException("Auto execution job must contain at least one SQL statement.");
            }

            if (!taskBatch.isEmpty()) {
                if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                    throw new IllegalStateException("Batch insert auto execution tasks failed.");
                }
            }
        } catch (RuntimeException e) {
            try {
                TransactionTemplate cleanup = new TransactionTemplate(this.txManager);
                cleanup.executeWithoutResult(status -> this.doDeleteJob(job.getId()));
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup partially created auto execution job failed, jobId={}", job.getId(), cleanupError);
            }
            throw e;
        }
    }

    // ==================== V2 group job creation ====================

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void createGroupJob(DmTicketDbStmtDO group, String jobBizId, boolean transactional,
                               ErrorStrategy errorStrategy, String languageTag, String uid) {
        // N0 additive extension: the SYSTEM-driven chains (auto-advance / segment chain /
        // retryGroup / External resubmit) are IMMEDIATE/NONE by construction — delegate with the
        // byte-identical defaults so their job rows never change (regression pin).
        this.createGroupJob(group, jobBizId, transactional, errorStrategy, null, null,
            AutoExecType.IMMEDIATE, null, languageTag, uid);
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void createGroupJob(DmTicketDbStmtDO group, String jobBizId, boolean transactional,
                               ErrorStrategy errorStrategy, Long retryWaitTime, Long retryCount,
                               AutoExecType execType, Long execTime, String languageTag, String uid) {
        // B7 N0 (human-confirm chain migration): RETRY validation mirrors createJob verbatim —
        // the human confirm dialog can carry RETRY/errorStrategy, which the SYSTEM chains never do.
        if (errorStrategy == ErrorStrategy.RETRY) {
            if (retryWaitTime == null || retryCount == null) {
                throw new ErrorMessageException("retry wait time or retry count not should be null");
            }
            if (retryWaitTime < 0 || retryCount < 0) {
                throw new ErrorMessageException("retry wait time or retry count should be greater than 0");
            }
        }
        // Idempotency: if a previous job exists for this group (e.g. from a failed attempt),
        // delete it first to free the uk_exec_auto_job_group unique constraint slot.
        DmExecAutoJobDO oldJob = this.execDal.autoJobMapper().queryByDependOnGroupId(group.getId());
        if (oldJob != null) {
            this.doDeleteJob(oldJob.getId());
        }

        // Fetch DS config
        DmDsDO dsDO = this.dsDal.dsMapper().queryDsIdentityById(group.getDsId());
        DataSourceConfig dsConfig = this.configService.fetchDsConfigFromExists(dsDO.getId());

        // Build levels: [envId, dsId, dbName]
        List<String> levels = new ArrayList<>();
        levels.add(dsDO.getDsEnvId().toString());
        levels.add(dsDO.getId().toString());
        levels.add(group.getDbName());
        DsLevels dsLevels = this.configService.parseLevels(levels);

        // Create job
        DmExecAutoJobDO job = new DmExecAutoJobDO();
        job.setLevels(dsLevels.dbLevels());
        job.setDataSourceId(dsDO.getId());
        job.setDependOnBizId(null);          // v2: no ticket bizId link on job
        job.setDependOnGroupId(group.getId()); // v2: link to statement group
        job.setBizId(jobBizId);
        job.setUid(uid);
        job.setExecType(execType);
        job.setStatus(AutoExecJobStatus.PREPARING);

        RsExecAutoJobConfigObj jobConfig = new RsExecAutoJobConfigObj();
        jobConfig.setEnableTransactional(transactional);
        jobConfig.setErrorStrategy(errorStrategy);
        jobConfig.setRetryWaitTime(retryWaitTime);
        jobConfig.setRetryCount(retryCount);
        jobConfig.setLanguageTag(languageTag);
        job.setConfig(jobConfig);
        // N0: execType/scheduleTime projection mirrors createJob verbatim — IMMEDIATE (and the
        // delegating 6-arg overload) keeps scheduleTime=now byte-identical; SPECIFY_TIME parks
        // the INIT job until execTime (the scheduler scan filters on schedule_time).
        if (execType == AutoExecType.IMMEDIATE) {
            job.setScheduleTime(new Date());
        } else {
            job.setScheduleTime(new Date(execTime));
        }

        this.execDal.autoJobMapper().insert(job);

        // Inheritance fix (design §8): EXECUTING mark moved AFTER job insert succeeds.
        // Previously it was before insert, leaving the group in EXECUTING with no job if insert failed.
        this.ticketDbStmtDal.stmtMapper().updateExecStatus(group.getId(), "EXECUTING", null);

        // B6 M2 segment-aware task construction (design §6.3): with a segment runtime present,
        // ONLY the current AUTOEXEC segment's stmtRange becomes task rows — exec_order keeps the
        // GLOBAL numbering WITH HOLES (ghost statements consume their number without a row), so
        // "exec_order = SplitScript.index + 1" still holds for every task row that exists
        // (stmt_index contract, M2 revision). The plan↔task join key stays globally consistent.
        // Unsegmented groups run the original loop bit-for-bit (range [1,∞) — regression pin).
        final int segFrom;
        final int segTo;
        if (StringUtils.isNotBlank(group.getExecSegments())) {
            List<com.clougence.clouddm.console.web.component.governance.TicketSegment> runtime
                = com.clougence.clouddm.console.web.component.governance.TicketSegment.parseRuntime(group.getExecSegments());
            if (runtime == null) {
                // a runtime we wrote cannot corrupt — refuse rather than execute the WHOLE text
                // (that would run the ghost ALTERs directly, the exact accident segmentation prevents)
                throw new IllegalStateException("Unparsable segment runtime for group " + group.getId());
            }
            com.clougence.clouddm.console.web.component.governance.TicketSegment current
                = com.clougence.clouddm.console.web.component.governance.TicketSegment.firstNonTerminal(runtime);
            if (current == null
                || !com.clougence.clouddm.console.web.component.governance.TicketSegment.TYPE_AUTOEXEC.equals(current.getType())
                || current.getStmtRange() == null || current.getStmtRange().size() < 2) {
                throw new IllegalStateException(
                    "Segmented group dispatched without a current AUTOEXEC segment, groupId: " + group.getId());
            }
            segFrom = current.getStmtRange().get(0);
            segTo = current.getStmtRange().get(1);
        } else {
            segFrom = 1;
            segTo = Integer.MAX_VALUE;
        }

        if (Integer.valueOf(2).equals(group.getExecutionModelVersion())) {
            // A segmented group latched into the unit model (its DML_BATCH failure seeded a
            // revision boundary) still executes through the segment chain: the AUTOEXEC segment
            // job is built from the resumed statement range below, never bound to the unit plan.
            if (StringUtils.isBlank(group.getExecSegments())) {
                this.sqlUnitJobAdapter.bindGroup(job, group, uid);
                return;
            }
        }

        // Split SQL and create tasks
        try (StringReader reader = new StringReader(group.getSqlContent());
             Stream<SplitScript> scripts = this.analysisService.analysisSplitStream(
                 dsConfig, reader, Collections.emptyList(), 1, 0)) {

            int order = 1;
            int taskCount = 0;
            List<DmExecAutoTaskDO> taskBatch = new ArrayList<>(AUTO_EXEC_TASK_INSERT_BATCH_SIZE);
            Iterator<SplitScript> iterator = scripts.iterator();
            while (iterator.hasNext()) {
                SplitScript script = iterator.next();
                int execOrder = order++;
                if (execOrder < segFrom || execOrder > segTo) {
                    continue; // outside the current segment (a GHOST segment's statement consumes
                              // its global number without a task row — the exec_order hole)
                }
                DmExecAutoTaskDO execTask = new DmExecAutoTaskDO();
                execTask.setExecSql(script.getScript());
                execTask.setExecOrder(execOrder);
                execTask.setStatus(AutoExecTaskStatus.WAIT_EXEC);
                execTask.setAutoExecJobId(job.getId());
                execTask.setBizId(DmTeamUtils.nextExecTaskBizId());
                execTask.setQueryId(UUID.randomUUID().toString());
                taskBatch.add(execTask);
                taskCount++;
                if (taskBatch.size() == AUTO_EXEC_TASK_INSERT_BATCH_SIZE) {
                    if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                        throw new IllegalStateException("Batch insert auto execution tasks failed.");
                    }
                    taskBatch.clear();
                }
            }

            if (taskCount == 0) {
                throw new IllegalStateException("Auto execution job must contain at least one SQL statement.");
            }

            if (!taskBatch.isEmpty()) {
                if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                    throw new IllegalStateException("Batch insert auto execution tasks failed.");
                }
            }
        } catch (RuntimeException e) {
            try {
                TransactionTemplate cleanup = new TransactionTemplate(this.txManager);
                cleanup.executeWithoutResult(status -> {
                    this.doDeleteJob(job.getId());
                    // Restore group to PENDING (inheritance fix: failure path resets)
                    this.ticketDbStmtDal.stmtMapper().updateExecStatus(group.getId(), "PENDING", e.getMessage());
                });
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup partially created v2 group job failed, jobId={}", job.getId(), cleanupError);
            }
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ==================== P3 release stmt job creation ====================

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public boolean createReleaseStmtJob(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO stmt,
                                      String jobBizId, boolean transactional, ErrorStrategy errorStrategy,
                                      String languageTag, String uid) {
        // ADR-013 M2 segment-aware dispatch (design D3): the frozen manifest decides the shape.
        // segments → the orchestrator owns the WHOLE dispatch (AUTOEXEC segment job built+started /
        // GHOST launched / DML_BATCH blocked) and there is NO whole-stmt job for the caller to start;
        // empty manifest → the legacy whole-text DIRECT job below (byte-identical, caller starts it).
        // A manifest-carrying stmt has NO DIRECT fallback here (red line 1 — structural).
        List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO> manifest
            = this.prodReleaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId());
        if (manifest != null && !manifest.isEmpty()) {
            // the orchestrator resolves the AUTOEXEC exec-config itself (self-contained mid-chain parity)
            this.releaseSegmentService.dispatchFirstReleaseSegment(stmt, uid);
            return false;
        }

        // Idempotency: clear old job for this stmt (both shapes — a retry/re-dispatch replaces the
        // prior segment job; the segment runtime reset lives in ReleaseSegmentService.prepareRetry).
        DmExecAutoJobDO oldJob = this.execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
        if (oldJob != null) {
            this.doDeleteJob(oldJob.getId());
        }

        // Fetch DS config
        DmDsDO dsDO = this.dsDal.dsMapper().queryDsIdentityById(stmt.getProdDsId());
        DataSourceConfig dsConfig = this.configService.fetchDsConfigFromExists(dsDO.getId());

        // Build levels: [envId, dsId, dbName]
        List<String> levels = new ArrayList<>();
        levels.add(dsDO.getDsEnvId().toString());
        levels.add(dsDO.getId().toString());
        levels.add(stmt.getProdDbName());
        DsLevels dsLevels = this.configService.parseLevels(levels);

        // Create job
        DmExecAutoJobDO job = new DmExecAutoJobDO();
        job.setLevels(dsLevels.dbLevels());
        job.setDataSourceId(dsDO.getId());
        job.setDependOnBizId(null);
        job.setDependOnGroupId(null);
        job.setDependOnReleaseStmtId(stmt.getId());
        job.setBizId(jobBizId);
        job.setUid(uid);
        job.setExecType(AutoExecType.IMMEDIATE);
        job.setStatus(AutoExecJobStatus.PREPARING);

        RsExecAutoJobConfigObj jobConfig = new RsExecAutoJobConfigObj();
        jobConfig.setEnableTransactional(transactional);
        jobConfig.setErrorStrategy(errorStrategy);
        jobConfig.setLanguageTag(languageTag);
        job.setConfig(jobConfig);
        job.setScheduleTime(new Date());

        this.execDal.autoJobMapper().insert(job);

        // EXECUTING mark after job insert succeeds (design §8 inheritance fix)
        this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "EXECUTING", null);

        if (this.sqlUnitJobAdapter.isUnitRelease(stmt)) {
            this.sqlUnitJobAdapter.bindRelease(job, stmt, uid);
            return true;
        }

        // Split SQL and create tasks
        try (StringReader reader = new StringReader(stmt.getSqlContent());
             Stream<SplitScript> scripts = this.analysisService.analysisSplitStream(
                 dsConfig, reader, Collections.emptyList(), 1, 0)) {

            int order = 1;
            List<DmExecAutoTaskDO> taskBatch = new ArrayList<>(AUTO_EXEC_TASK_INSERT_BATCH_SIZE);
            Iterator<SplitScript> iterator = scripts.iterator();
            while (iterator.hasNext()) {
                SplitScript script = iterator.next();
                DmExecAutoTaskDO execTask = new DmExecAutoTaskDO();
                execTask.setExecSql(script.getScript());
                execTask.setExecOrder(order++);
                execTask.setStatus(AutoExecTaskStatus.WAIT_EXEC);
                execTask.setAutoExecJobId(job.getId());
                execTask.setBizId(DmTeamUtils.nextExecTaskBizId());
                execTask.setQueryId(UUID.randomUUID().toString());
                taskBatch.add(execTask);
                if (taskBatch.size() == AUTO_EXEC_TASK_INSERT_BATCH_SIZE) {
                    if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                        throw new IllegalStateException("Batch insert auto execution tasks failed.");
                    }
                    taskBatch.clear();
                }
            }

            if (order == 1) {
                throw new IllegalStateException("Auto execution job must contain at least one SQL statement.");
            }

            if (!taskBatch.isEmpty()) {
                if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                    throw new IllegalStateException("Batch insert auto execution tasks failed.");
                }
            }
        } catch (RuntimeException e) {
            try {
                TransactionTemplate cleanup = new TransactionTemplate(this.txManager);
                cleanup.executeWithoutResult(status -> {
                    this.doDeleteJob(job.getId());
                    this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "PENDING", e.getMessage());
                });
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup partially created release stmt job failed, jobId={}", job.getId(), cleanupError);
            }
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        // legacy whole-stmt job created — the CALLER starts it (byte-identical to the pre-M2 shape)
        return true;
    }

    /**
     * ADR-013 M2 (design D3): the AUTOEXEC SEGMENT job builder of a manifest-carrying release stmt —
     * the release twin of {@link #createGroupJob}'s segment-aware task construction. Re-splits
     * {@code stmt.sqlContent} and emits task rows ONLY within the segment's {@code [from,to]} bounds,
     * keeping the GLOBAL exec_order numbering WITH HOLES (a GHOST/DML_BATCH statement consumes its
     * global number without a task row — per-segment re-densing FORBIDDEN, stmt_index alignment).
     * Sets {@code depend_on_release_stmt_id} + the additive {@code segmentIdx} config key. The
     * EXECUTING mark rides AFTER the job insert (design §8 inheritance fix); the failure path resets
     * the stmt to PENDING. Caller ({@code ReleaseSegmentService}) {@link #startJob}s the built job.
     */
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void createReleaseSegmentJob(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO stmt,
                                      com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO segment,
                                      String jobBizId, boolean transactional, ErrorStrategy errorStrategy,
                                      String languageTag, String uid) {
        // Idempotency: one job row per release stmt AT A TIME (the uk_exec_auto_job_release_stmt
        // single-row ruling mirrored) — the next AUTOEXEC segment's job replaces the prior segment's.
        DmExecAutoJobDO oldJob = this.execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
        if (oldJob != null) {
            this.doDeleteJob(oldJob.getId());
        }

        DmDsDO dsDO = this.dsDal.dsMapper().queryDsIdentityById(stmt.getProdDsId());
        DataSourceConfig dsConfig = this.configService.fetchDsConfigFromExists(dsDO.getId());

        List<String> levels = new ArrayList<>();
        levels.add(dsDO.getDsEnvId().toString());
        levels.add(dsDO.getId().toString());
        levels.add(stmt.getProdDbName());
        DsLevels dsLevels = this.configService.parseLevels(levels);

        DmExecAutoJobDO job = new DmExecAutoJobDO();
        job.setLevels(dsLevels.dbLevels());
        job.setDataSourceId(dsDO.getId());
        job.setDependOnBizId(null);
        job.setDependOnGroupId(null);
        job.setDependOnReleaseStmtId(stmt.getId());
        job.setBizId(jobBizId);
        job.setUid(uid);
        job.setExecType(AutoExecType.IMMEDIATE);
        job.setStatus(AutoExecJobStatus.PREPARING);

        RsExecAutoJobConfigObj jobConfig = new RsExecAutoJobConfigObj();
        jobConfig.setEnableTransactional(transactional);
        jobConfig.setErrorStrategy(errorStrategy);
        jobConfig.setLanguageTag(languageTag);
        jobConfig.setSegmentIdx(segment.getSegIdx()); // additive config key (no new column)
        job.setConfig(jobConfig);
        job.setScheduleTime(new Date());

        this.execDal.autoJobMapper().insert(job);
        this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "EXECUTING", null);

        // Segment-filtered task construction: GLOBAL exec_order WITH HOLES (stmt_index alignment).
        // An AUTOEXEC segment carries [stmtRangeFrom,stmtRangeTo]; an override-released GHOST/
        // DML_BATCH segment (ADR-013 M3, design D5/D8 — explicit risk acceptance → DIRECT replay)
        // carries only its single stmtIndex → the degenerate range [stmtIndex,stmtIndex] (ONE task
        // row, exec_order = stmtIndex). Neither bound present = a corrupt plan row: FAIL CLOSED,
        // never a whole-text replay (red line 1 — the throw precedes every task-row insert and
        // startJob, and the already-executed job-row INSERT + EXECUTING mark roll back with the
        // enclosing transaction (rollbackFor = Throwable): zero PERSISTENT side effects; the
        // plan-drift gate already denies reachable tampering since stmtIndex rides the plan hash).
        Integer rangeFrom = segment.getStmtRangeFrom();
        Integer rangeTo = segment.getStmtRangeTo();
        if (rangeFrom == null && rangeTo == null) {
            rangeFrom = segment.getStmtIndex();
            rangeTo = segment.getStmtIndex();
        }
        if (rangeFrom == null || rangeTo == null) {
            throw new IllegalStateException("Release segment " + segment.getSegIdx()
                + " carries neither stmtRange nor stmtIndex — refusing to build the segment job");
        }
        final int segFrom = rangeFrom;
        final int segTo = rangeTo;
        try (StringReader reader = new StringReader(stmt.getSqlContent());
             Stream<SplitScript> scripts = this.analysisService.analysisSplitStream(
                 dsConfig, reader, Collections.emptyList(), 1, 0)) {

            int order = 1;
            int taskCount = 0;
            List<DmExecAutoTaskDO> taskBatch = new ArrayList<>(AUTO_EXEC_TASK_INSERT_BATCH_SIZE);
            Iterator<SplitScript> iterator = scripts.iterator();
            while (iterator.hasNext()) {
                SplitScript script = iterator.next();
                int execOrder = order++;
                if (execOrder < segFrom || execOrder > segTo) {
                    continue; // outside this AUTOEXEC segment (a routed statement's exec_order hole)
                }
                DmExecAutoTaskDO execTask = new DmExecAutoTaskDO();
                execTask.setExecSql(script.getScript());
                execTask.setExecOrder(execOrder);
                execTask.setStatus(AutoExecTaskStatus.WAIT_EXEC);
                execTask.setAutoExecJobId(job.getId());
                execTask.setBizId(DmTeamUtils.nextExecTaskBizId());
                execTask.setQueryId(UUID.randomUUID().toString());
                taskBatch.add(execTask);
                taskCount++;
                if (taskBatch.size() == AUTO_EXEC_TASK_INSERT_BATCH_SIZE) {
                    if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                        throw new IllegalStateException("Batch insert auto execution tasks failed.");
                    }
                    taskBatch.clear();
                }
            }
            if (taskCount == 0) {
                throw new IllegalStateException("Release segment job must contain at least one SQL statement.");
            }
            if (!taskBatch.isEmpty()) {
                if (this.execDal.autoTaskMapper().batchInsert(taskBatch) != taskBatch.size()) {
                    throw new IllegalStateException("Batch insert auto execution tasks failed.");
                }
            }
        } catch (RuntimeException e) {
            try {
                TransactionTemplate cleanup = new TransactionTemplate(this.txManager);
                cleanup.executeWithoutResult(status -> {
                    this.doDeleteJob(job.getId());
                    this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "PENDING", e.getMessage());
                });
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup partially created release segment job failed, jobId={}", job.getId(), cleanupError);
            }
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ==================== P3 release job completion aggregation ====================

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public void pauseReleaseJobsUnderLock(DmProdReleaseDO release) {
        List<DmProdReleaseStmtDO> statements = prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(release.getId());
        for (var stmt : statements) {
            if (!"EXECUTING".equals(stmt.getExecStatus())) continue;
            var hint = execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
            if (hint == null) continue; // an external segment finishes at its normal completion boundary
            var job = execDal.autoJobMapper().queryByIdForUpdate(hint.getId());
            if (job == null || Set.of(AutoExecJobStatus.FINISH, AutoExecJobStatus.FAILED, AutoExecJobStatus.TERMINATION).contains(job.getStatus())) continue;
            if (job.getStatus() == AutoExecJobStatus.PAUSE) {
                prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "PENDING", null);
                continue;
            }
            boolean unitJob = job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion());
            if (job.getWorkerSeqNumber() == null) {
                if (unitJob) sqlExecutionStates.pauseUndispatched(job.getId());
                execDal.autoJobMapper().pauseJobIfActive(job.getId());
                prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "PENDING", null);
            } else {
                // Commit the fence before the worker asks permission for its next unit.
                execDal.autoJobMapper().updateJobStatus(job.getId(), AutoExecJobStatus.PAUSING);
                // Versioned workers consult this persisted fence before each unit. Legacy
                // workers receive a dedicated graceful-stop signal, never the cancel RPC.
                if (!unitJob) execRService.pauseReleaseJob(CallUtils.buildSendDTO(job.getWorkerSeqNumber()), job.getId());
            }
        }
        settleReleaseUnderLock(release);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public void handleReleaseJobPaused(long jobId) {
        var job = execDal.autoJobMapper().queryById(jobId);
        if (job == null || job.getDependOnReleaseStmtId() == null) return;
        var hint = prodReleaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        if (hint == null) return;
        var release = prodReleaseDal.releaseMapper().selectByIdForUpdate(hint.getReleaseId());
        var stmt = prodReleaseDal.stmtMapper().queryByIdForUpdate(hint.getId());
        if (release == null || stmt == null || !"PAUSING".equals(release.getStatus())) return;
        prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "PENDING", null);
        settleReleaseUnderLock(release);
    }

    @Override
    public void markJobExecutionRunning(long jobId) {
        var job = execDal.autoJobMapper().queryById(jobId);
        if (job == null) return;
        Long ticketId = null;
        if (job.getDependOnReleaseStmtId() != null) {
            var stmt = prodReleaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
            var release = stmt == null ? null : prodReleaseDal.releaseMapper().queryById(stmt.getReleaseId());
            if (release != null) ticketId = release.getApprovalId();
        } else if (job.getDependOnGroupId() != null) {
            var group = ticketDbStmtDal.stmtMapper().queryById(job.getDependOnGroupId());
            if (group != null) ticketId = group.getTicketId();
        }
        if (ticketId != null) {
            var ticket = approvalDal.approvalMapper().queryById(ticketId);
            if (ticket != null) approvalStateService.markExecutionRunningActivities(ticket.getBizId());
        }
    }

    @Override
    public boolean resumePausedReleaseStmt(DmProdReleaseStmtDO stmt, String uid) {
        var hint = execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
        if (hint == null || !Set.of(AutoExecJobStatus.PAUSE, AutoExecJobStatus.FAILED).contains(hint.getStatus())) return false;
        var job = execDal.autoJobMapper().queryByIdForUpdate(hint.getId());
        if (job == null || !Set.of(AutoExecJobStatus.PAUSE, AutoExecJobStatus.FAILED).contains(job.getStatus())) return false;
        if (job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())) return false;
        var manifest = prodReleaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId());
        if (!manifest.isEmpty()) {
            // Only the segment orchestrator may resume the matching failed segment job.
            var target = manifest.stream().filter(seg -> !"SUCCESS".equals(seg.getStatus())).findFirst().orElse(null);
            if (target == null || !"EXECUTING".equals(target.getStatus()) || job.getConfig() == null
                || !Objects.equals(target.getSegIdx(), job.getConfig().getSegmentIdx())) return false;
        }
        // Reuse legacy task rows: retryTask excludes committed FINISH rows.
        if (execDal.autoJobMapper().retryJob(job.getId()) != 1) throw new IllegalStateException("Release job retry rejected");
        execDal.autoTaskMapper().retryTask(job.getId());
        prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "EXECUTING", null);
        return true;
    }

    /** All active chains must stop before exposing failure/revision or acknowledging pause. */
    private void settleReleaseUnderLock(DmProdReleaseDO release) {
        List<DmProdReleaseStmtDO> all = prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(release.getId());
        if (all.isEmpty() || all.stream().anyMatch(row -> "EXECUTING".equals(row.getExecStatus()))) return;
        boolean failed = all.stream().anyMatch(row -> "FAILED".equals(row.getExecStatus()));
        if ("PAUSING".equals(release.getStatus())) {
            if (failed) {
                aggregateReleaseCompletion(release, false);
            } else if (releaseStateMachine.transit(release.getId(), Set.of(ProdReleaseStatus.PAUSING), ProdReleaseStatus.PAUSED)) {
                appendReleaseEvent(release.getId(), com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_PAUSED,
                    "PAUSING", "PAUSED", null, null);
            }
        } else if ("EXECUTING".equals(release.getStatus())) {
            boolean done = all.stream().allMatch(row -> "SUCCESS".equals(row.getExecStatus()));
            if (failed || done) {
                aggregateReleaseCompletion(release, done);
            } else if (ReleaseExecutionPolicy.activeTicketComplete(release, all)
                && releaseStateMachine.transit(release.getId(), Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PAUSED)) {
                appendReleaseEvent(release.getId(), com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_PAUSED,
                    "EXECUTING", "PAUSED", null, com.clougence.utils.JsonUtils.toJson(Map.of(
                        "reason", "TICKET_CONFIRMATION_REQUIRED", "sourceTicketId", release.getActiveTicketId())));
                if (release.getApprovalId() != null) {
                    approvalStateService.updateProcessStatus(release.getApprovalId(),
                        com.clougence.clouddm.platform.dal.model.approval.ApprovalStage.EXECUTION,
                        com.clougence.clouddm.platform.dal.model.approval.ApprovalProcessStatus.PAUSE, null);
                    approvalStateService.updateApprovalStatus(release.getApprovalId(),
                        com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus.EXEC_PAUSE, null);
                }
                log.info("[ProdRelease] stage=ticket_execution_paused, releaseId={}, sourceTicketId={}", release.getId(), release.getActiveTicketId());
            }
        }
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void handleReleaseJobCompletion(long jobId, boolean success, String errorDetail) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryById(jobId);
        if (job == null || job.getDependOnReleaseStmtId() == null) {
            return; // not a release job
        }

        DmProdReleaseStmtDO stmt = this.prodReleaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        if (stmt == null) {
            return;
        }

        // Serialize concurrent completion callbacks per release: take the release row
        // lock BEFORE writing the stmt status (completion-aggregation race fix,
        // 2026-09-12 — same convention as the v2 group path's ticket-row lock).
        DmProdReleaseDO release = this.prodReleaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId());
        if (release == null) {
            return;
        }

        stmt = this.prodReleaseDal.stmtMapper().queryByIdForUpdate(job.getDependOnReleaseStmtId());
        if (stmt == null || "REVISION".equals(stmt.getExecStatus())
            || (ReleaseExecutionPolicy.perTicket(release)
                && (!ReleaseExecutionPolicy.allows(release, stmt) || !"EXECUTING".equals(stmt.getExecStatus())))) {
            return;
        }
        if (this.sqlUnitJobAdapter.forRelease(stmt) != null) {
            if (!"EXECUTING".equals(stmt.getExecStatus())) return;
            // Recovery deletes the previous job. Use a current locking read, rather than
            // this transaction's earlier RR snapshot, to reject its delayed callback.
            DmExecAutoJobDO current = this.execDal.autoJobMapper().queryByIdForUpdate(jobId);
            if (current == null || !java.util.Objects.equals(current.getDependOnReleaseStmtId(), stmt.getId())) return;
        }

        if (!success) {
            log.error("[ProdRelease] stage=statement_execution_failed, releaseId={}, stmtId={}, sourceTicketId={}, sqlLength={}, error={}",
                release.getId(), stmt.getId(), stmt.getSourceTicketId(), stmt.getSqlContent() == null ? 0 : stmt.getSqlContent().length(), errorDetail);
        }

        // ADR-013 M2 segment-aware completion (design D3/D9): a manifest-carrying stmt's job is ONE
        // AUTOEXEC segment — delegate the segment terminal + next-segment dispatch to the release
        // orchestrator (fresh under-lock re-read + segment CAS + jobBizId cross-check). Only when the
        // STMT reached terminal (last segment landed / a segment FAILED / a mid-chain DML_BATCH block)
        // does the shared chain-advance+aggregation tail run; a CAS skip or a dispatched next segment
        // returns WITHOUT re-driving the tail (exactly-once, the first writer owns it).
        List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO> manifest
            = this.prodReleaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId());
        if (manifest != null && !manifest.isEmpty()) {
            boolean stmtTerminal = this.releaseSegmentService.completeReleaseAutoexecSegmentUnderLock(
                release, stmt, job.getBizId(), success, errorDetail, job.getUid());
            if (!stmtTerminal) {
                return;
            }
            DmProdReleaseStmtDO fresh = this.prodReleaseDal.stmtMapper().queryById(stmt.getId());
            boolean stmtSuccess = fresh != null && "SUCCESS".equals(fresh.getExecStatus());
            appendReleaseStmtEvent(release.getId(), stmt.getId(),
                stmtSuccess ? com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_STMT_SUCCESS
                            : com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_STMT_FAILED,
                stmtSuccess ? "SUCCESS" : "FAILED", errorDetail);
            advanceReleaseChainUnderLock(release, fresh == null ? stmt : fresh, stmtSuccess, job.getUid());
            return;
        }

        // Legacy null-plan shape (byte-identical): write the stmt terminal, then the shared tail.
        String stmtStatus = success ? "SUCCESS" : "FAILED";
        this.prodReleaseDal.stmtMapper().updateExecStatus(job.getDependOnReleaseStmtId(), stmtStatus, errorDetail);
        appendReleaseStmtEvent(release.getId(), stmt.getId(),
            success ? com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_STMT_SUCCESS
                   : com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_STMT_FAILED,
            stmtStatus, errorDetail);
        advanceReleaseChainUnderLock(release, stmt, success, job.getUid());
    }

    /**
     * ADR-013 M2 (design D4): the release serial-chain successor dispatch + aggregation tail,
     * extracted VERBATIM from the pre-M2 {@code handleReleaseJobCompletion} so the AUTOEXEC callback,
     * the GHOST terminal hook ({@code ReleaseSegmentService.onReleaseGhostTerminal}) and the sweep
     * re-drive share ONE implementation (the legacy null-plan behavior is byte-identical). Assumes the
     * CALLER holds the release row lock and the stmt terminal is already written.
     */
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void advanceReleaseChainUnderLock(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release,
                                             com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO stmt,
                                             boolean stmtSuccess, String uid) {
        // POC env sync: append the successful production statement to the tenant's open weekly
        // POC ticket. Side-effect only — the capture service swallows every exception, so the
        // production release chain is never affected.
        if (stmtSuccess && this.pocReleaseCaptureService != null) {
            this.pocReleaseCaptureService.captureQuietly(release, stmt);
        }
        // Chained execution: on success, start the next PENDING stmt for the same DB
        if (stmtSuccess && "EXECUTING".equals(release.getStatus())) {
            DmProdReleaseStmtDO next = this.prodReleaseDal.stmtMapper().nextPendingStmt(
                release.getId(), stmt.getProdDsId(), stmt.getProdDbName(), stmt.getSeq());
            if (next != null && ReleaseExecutionPolicy.allows(release, next)) {
                boolean running = dispatchReleaseStmtUnderLock(release, next, uid);
                if (running) {
                    return; // successor dispatched (job running / GHOST launched) — its callback owns the tail
                }
                // gate-denied OR blocked-at-dispatch (DML_BATCH / GHOST capability → next FAILED): the
                // serial chain stops here — force PARTIAL_FAILED (never leave the release stuck EXECUTING).
                settleReleaseUnderLock(release);
                return;
            }
        }

        settleReleaseUnderLock(release);
    }

    /**
     * ADR-013 M2: gate + dispatch ONE release stmt (the shared body of the chain-advance successor and
     * the sweep re-drive). Gate order hash → B precheck → A diff (governance-contracts P3, ADR-011
     * fail-closed), then the segment-aware {@link #createReleaseStmtJob}. Assumes the CALLER holds the
     * release row lock. The legacy null-plan behavior is byte-identical to the pre-M2 inline chain gate.
     *
     * @return true ONLY when the stmt was dispatched and is left EXECUTING (legacy job started /
     *         segment AUTOEXEC job started / GHOST launched) — its completion callback owns the tail;
     *         false when NOT dispatched (hash drift / gate denial / segment block → stmt FAILED).
     */
    private boolean dispatchReleaseStmtUnderLock(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release,
                                                 DmProdReleaseStmtDO stmt, String uid) {
        if (!ReleaseExecutionPolicy.allows(release, stmt)) return false;
        // Gate: re-hash before building job (anti-drift, design §4)
        String recomputed = com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils.hash(stmt.getSqlContent());
        if (!recomputed.equals(stmt.getHash())) {
            this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "FAILED",
                "Hash drift: stored=" + stmt.getHash() + " recomputed=" + recomputed);
            appendReleaseStmtEvent(release.getId(), stmt.getId(),
                com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_HASH_DRIFT,
                "FAILED", "Hash drift detected");
            return false;
        }
        // Gate: frozen-plan integrity (ADR-013 M3, design D7 — order hash → PLAN → B precheck → A
        // diff; NEVER overridable — the hash-drift twin)
        if (!passChainPlanGate(release, stmt)) {
            return false;
        }
        // Gate: schema precondition check + schema drift diff (design §6; ADR-011 fail-closed — deny
        // unless a governed override is consumed). Unit-managed statements skip both: their units pass
        // the security rules right before running, and schema failures stay revisable per unit.
        boolean unitManaged = this.sqlUnitJobAdapter.isUnitManagedRelease(stmt);
        if (!unitManaged && !passChainSchemaGate(release, stmt,
            com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK,
            this.releaseSchemaPrecheckService.precheck(stmt))) {
            return false;
        }
        if (!unitManaged && !passChainSchemaGate(release, stmt,
            com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_DIFF,
            this.releaseSchemaDiffService.diff(stmt))) {
            return false;
        }
        String jobBizId = com.clougence.clouddm.console.web.util.DmTeamUtils.nextExecJobBizId();
        String languageTag = com.clougence.clouddm.console.web.global.i18n.DmI18nUtils.getLocale().toLanguageTag();
        boolean mustStart = this.createReleaseStmtJob(stmt, jobBizId,
            resolveStmtTransactional(stmt.getSourceTicketId(), new HashMap<>()),
            com.clougence.clouddm.api.console.autoexec.ErrorStrategy.NONE, languageTag, uid);
        if (mustStart) {
            this.startJob(jobBizId, uid);
            return true; // legacy whole-stmt job dispatched
        }
        // segment shape: the orchestrator owned the dispatch — EXECUTING means in flight (AUTOEXEC job /
        // GHOST launched, its callback owns the tail); FAILED means blocked (DML_BATCH / capability).
        DmProdReleaseStmtDO fresh = this.prodReleaseDal.stmtMapper().queryById(stmt.getId());
        return fresh != null && "EXECUTING".equals(fresh.getExecStatus());
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void recoverReleaseCompletionIfDue(long releaseId) {
        // WAIT_EXEC sweep safety net (mirrors ChangeApprovalHandler.recoverV2CompletionIfDue):
        // a release left EXECUTING with every stmt terminal means the aggregation was
        // skipped (pre-fix binary, or an unforeseen callback loss) — finish it here.
        DmProdReleaseDO release = this.prodReleaseDal.releaseMapper().selectByIdForUpdate(releaseId);
        if (release == null || !Set.of("EXECUTING", "PAUSING").contains(release.getStatus())) {
            return; // not executing: nothing to recover (end-status guard vs a concurrent callback)
        }
        List<DmProdReleaseStmtDO> allStmts = this.prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(releaseId);
        if (allStmts.isEmpty()) {
            return;
        }

        // ADR-013 M2 (design D4 sweep): segment-level liveness probe of every EXECUTING manifest stmt
        // — a GHOST segment whose terminal writeback was lost (the hook died) is repaired here
        // (REQUIRES_NEW fresh-read inner, per-stmt failures caught and retried next cycle). The inner
        // never re-takes the release row lock (this sweep holds it — self-deadlock guard, check F1).
        boolean probed = false;
        for (DmProdReleaseStmtDO s : allStmts) {
            if (!"EXECUTING".equals(s.getExecStatus())) {
                continue;
            }
            List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO> manifest
                = this.prodReleaseDal.segmentMapper().queryByReleaseStmtId(s.getId());
            if (manifest == null || manifest.isEmpty()) {
                // a unit routed to gh-ost / DML batch whose terminal writeback was lost is replayed here
                try {
                    this.releaseUnitRouteService.probeUnderLock(release, s);
                } catch (RuntimeException e) {
                    log.warn("[AutoExec] release unit route probe failed for stmt {} (retried next cycle)", s.getId(), e);
                }
                continue; // legacy null-plan stmt — its job callback + the aggregation below backstop it
            }
            try {
                this.releaseSegmentService.probeReleaseSegmentUnderLock(release, s);
                probed = true;
            } catch (RuntimeException e) {
                log.warn("[AutoExec] release segment sweep probe failed for stmt {} (retried next cycle)", s.getId(), e);
            }
        }
        if (probed) {
            // fresh locking re-read (sees the probe's committed stmt terminals) + chain re-drive: a
            // probe-recovered SUCCESS stmt whose serial successor was never dispatched (the lost hook
            // owned that dispatch) is re-driven here so the chain does not stall.
            allStmts = this.prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(releaseId);
            if ("EXECUTING".equals(release.getStatus()) && !ReleaseExecutionPolicy.perTicket(release)) {
                redriveStalledReleaseChains(release, allStmts);
            }
            allStmts = this.prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(releaseId);
        }

        if ("EXECUTING".equals(release.getStatus()) && ReleaseExecutionPolicy.perTicket(release)) {
            redriveStalledReleaseChains(release, allStmts);
        }
        settleReleaseUnderLock(release);
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void continueReleaseStmtUnderLock(DmProdReleaseDO release, DmProdReleaseStmtDO stmt, String uid) {
        if (!dispatchReleaseStmtUnderLock(release, stmt, uid)) {
            settleReleaseUnderLock(release);
        }
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void redriveReleaseUnderLock(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release) {
        redriveStalledReleaseChains(release, this.prodReleaseDal.stmtMapper().queryByReleaseIdForUpdate(release.getId()));
        settleReleaseUnderLock(release);
    }

    /**
     * ADR-013 M2 sweep chain re-drive: for each (prodDsId, prodDbName) serial chain with NO EXECUTING
     * stmt (the live body died / its writeback was lost and the probe recovered the predecessor to a
     * terminal), dispatch the first PENDING successor whose predecessors are all SUCCESS — the chain
     * stalled because the lost hook owned that dispatch. Caller holds the release row lock; the gate +
     * dispatch reuse {@link #dispatchReleaseStmtUnderLock} (no aggregation here — the caller's single
     * aggregation tail owns it). A chain with an EXECUTING stmt or a FAILED predecessor is left alone
     * (a live callback drives the former; the latter already stopped the chain).
     */
    private void redriveStalledReleaseChains(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release,
                                             List<DmProdReleaseStmtDO> allStmts) {
        Map<String, List<DmProdReleaseStmtDO>> byDb = new HashMap<>();
        for (DmProdReleaseStmtDO s : allStmts) {
            if (!ReleaseExecutionPolicy.allows(release, s)) continue;
            byDb.computeIfAbsent(s.getProdDsId() + "|" + s.getProdDbName(), k -> new ArrayList<>()).add(s);
        }
        for (List<DmProdReleaseStmtDO> group : byDb.values()) {
            boolean anyExecuting = group.stream().anyMatch(s -> "EXECUTING".equals(s.getExecStatus()));
            if (anyExecuting) {
                continue; // a live body owns this chain — its callback advances it
            }
            DmProdReleaseStmtDO firstPending = group.stream()
                .filter(s -> "PENDING".equals(s.getExecStatus()))
                .min(java.util.Comparator.comparingInt(DmProdReleaseStmtDO::getSeq))
                .orElse(null);
            if (firstPending == null) {
                continue; // nothing left to dispatch in this chain
            }
            // every predecessor (smaller seq) must be SUCCESS — a FAILED predecessor means the chain
            // legitimately stopped (the aggregation tail owns the PARTIAL_FAILED), not a lost dispatch
            boolean predecessorsAllSuccess = group.stream()
                .filter(s -> s.getSeq() < firstPending.getSeq())
                .allMatch(s -> "SUCCESS".equals(s.getExecStatus()));
            if (!predecessorsAllSuccess) {
                continue;
            }
            log.warn("[AutoExec] sweep re-driving the stalled release chain: release {} stmt {} (seq {})",
                release.getId(), firstPending.getId(), firstPending.getSeq());
            dispatchReleaseStmtUnderLock(release, firstPending, SYSTEM_OPERATOR);
        }
    }

    private void aggregateReleaseCompletion(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release, boolean allSuccess) {
        if (allSuccess) {
            this.releaseStateMachine.transit(release.getId(),
                java.util.Set.of(com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus.EXECUTING),
                com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus.DONE);
            appendReleaseEvent(release.getId(),
                com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_DONE,
                "EXECUTING", "DONE", null, null);

            // PROD_DML source ticket writeback (design §6 Q4): all release stmts succeeded →
            // write back PROD_DML source tickets from WAIT_RELEASE to FINISHED. This covers both
            // approval modes — DIRECT (auto-created single-ticket release) and VIA_RELEASE
            // (ledger merge). PRE_DDL source tickets are zero-touched (already FINISHED before merge).
            writeBackViaReleaseSourceTickets(release);
        } else {
            this.releaseStateMachine.transit(release.getId(),
                java.util.Set.of(com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus.valueOf(release.getStatus())),
                com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus.PARTIAL_FAILED);
            // PARTIAL_FAILED: no writeback — release is still active (occupied), recovery via retry/returnStmt.
        }

        // Update approval ticket status
        if (release.getApprovalId() != null) {
            DmApprovalDO ticket = this.approvalDal.approvalMapper().queryById(release.getApprovalId());
            if (ticket != null) {
                if (allSuccess) {
                    this.approvalStateService.completeExecution(ticket.getBizId());
                } else {
                    this.approvalStateService.failExecution(ticket.getBizId(),
                        "One or more release statements failed execution");
                }
            }
        }
    }

    /**
     * Write back PROD_DML source tickets (DIRECT and VIA_RELEASE) from WAIT_RELEASE to FINISHED
     * after a release completes successfully (design §6 Q4). Idempotent: only tickets currently
     * in WAIT_RELEASE are touched; PRE_DDL source tickets (already FINISHED) are skipped.
     */
    private void writeBackViaReleaseSourceTickets(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release) {
        List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO> stmts
            = this.prodReleaseDal.stmtMapper().queryByReleaseId(release.getId());
        if (stmts == null || stmts.isEmpty()) {
            return;
        }
        // Distinct source ticket IDs
        Set<Long> sourceTicketIds = new LinkedHashSet<>();
        for (com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO s : stmts) {
            if (s.getSourceTicketId() != null) {
                sourceTicketIds.add(s.getSourceTicketId());
            }
        }
        for (Long tid : sourceTicketIds) {
            DmApprovalDO sourceTicket = this.approvalDal.approvalMapper().queryById(tid);
            if (sourceTicket == null) continue;
            // Idempotent guard: only WAIT_RELEASE tickets are eligible for writeback
            if (sourceTicket.getTicketStatus() != ApprovalStatus.WAIT_RELEASE) continue;
            ApprovalMO mo = JsonUtils.toObj(sourceTicket.getTicketInfo(), ApprovalMO.class);
            if (mo == null) continue;
            // Both PROD_DML routes execute through a release: DIRECT auto-creates one for the single
            // ticket, VIA_RELEASE is merged by the release orchestrator. Either way, a completed
            // release finishes its source ticket; the approval mode must not gate this writeback.
            if (!TICKET_TYPE_PROD_DML.equals(mo.getTicketType())) continue;

            this.approvalStateService.updateApprovalStatus(tid, ApprovalStatus.FINISHED,
                "Completed via release " + release.getReleaseNo());

            // TICKET_VIA_RELEASE_DONE event (SYSTEM operator; eventData{releaseId, releaseNo})
            com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO event
                = new com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO();
            event.setTicketId(tid);
            event.setReleaseId(release.getId());
            event.setEventType(com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.TICKET_VIA_RELEASE_DONE.name());
            event.setFromStatus(ApprovalStatus.WAIT_RELEASE.name());
            event.setToStatus(ApprovalStatus.FINISHED.name());
            event.setOperatorUid(SYSTEM_OPERATOR);
            Map<String, Object> data = new HashMap<>();
            data.put("releaseId", release.getId());
            data.put("releaseNo", release.getReleaseNo());
            event.setEventData(JsonUtils.toJson(data));
            this.dbChangeEventDal.eventMapper().insert(event);
        }
    }

    /**
     * Resolve whether a release stmt job should execute transactionally based on the source
     * ticket type (design §6 Q3): PROD_DML source → true (aligns with direct-execution path);
     * PRE_DDL / unknown / query failure → false (fail-safe, preserves legacy semantics).
     * Uses a local cache map so each source ticket is queried at most once per chain-advance
     * callback.
     */
    private boolean resolveStmtTransactional(Long sourceTicketId, Map<Long, Boolean> cache) {
        if (sourceTicketId == null) {
            return false;
        }
        if (cache.containsKey(sourceTicketId)) {
            return cache.get(sourceTicketId);
        }
        boolean transactional = false;
        try {
            DmApprovalDO sourceTicket = this.approvalDal.approvalMapper().queryById(sourceTicketId);
            if (sourceTicket != null) {
                ApprovalMO mo = JsonUtils.toObj(sourceTicket.getTicketInfo(), ApprovalMO.class);
                if (mo != null && TICKET_TYPE_PROD_DML.equals(mo.getTicketType())) {
                    transactional = true;
                }
            }
        } catch (Exception e) {
            log.warn("[AutoExec] Failed to resolve transactional for source ticket {}: {}",
                sourceTicketId, e.getMessage());
        }
        cache.put(sourceTicketId, transactional);
        return transactional;
    }

    private void appendReleaseEvent(long releaseId,
                                     com.clougence.clouddm.platform.dal.model.dbchange.GovEventType type,
                                     String fromStatus, String toStatus, String operatorUid, String eventData) {
        com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO event
            = new com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO();
        event.setReleaseId(releaseId);
        event.setEventType(type.name());
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        // operator_uid is NOT NULL without default and MyBatis-Plus inline insert skips
        // null fields; job-completion aggregation has no operator in scope — fall back
        // to SYSTEM (same convention as GovAutoAdvanceServiceImpl).
        event.setOperatorUid(operatorUid == null || operatorUid.isBlank() ? "SYSTEM" : operatorUid);
        event.setEventData(eventData);
        this.dbChangeEventDal.eventMapper().insert(event);
    }

    private void appendReleaseStmtEvent(long releaseId, long stmtId,
                                         com.clougence.clouddm.platform.dal.model.dbchange.GovEventType type,
                                         String status, String detail) {
        try {
            java.util.Map<String, Object> data = new java.util.HashMap<>();
            data.put("stmtId", stmtId);
            data.put("status", status);
            if (detail != null) data.put("detail", detail);
            appendReleaseEvent(releaseId, type, null, status, null, com.clougence.utils.JsonUtils.toJson(data));
        } catch (Exception e) {
            log.warn("Failed to append release stmt event", e);
        }
    }

    /**
     * Distinguish SNAPSHOT_MISSING (no pre-before snapshot) from DRIFT_WARN
     * (shared table or WARN-level-only drift) based on the WARN_SKIP reason.
     * Dead-code defense path only — no WARN_SKIP producer remains since ADR-011.
     */
    private static com.clougence.clouddm.platform.dal.model.dbchange.GovEventType diffWarnEventType(
        com.clougence.clouddm.console.web.component.governance.PrecheckConclusion conclusion) {
        String reason = conclusion.getSkipReason();
        if (reason != null && reason.contains("No pre-before schema snapshot")) {
            return com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_SNAPSHOT_MISSING;
        }
        return com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_DRIFT_WARN;
    }

    /**
     * ADR-013 M3 frozen-plan integrity gate at the chain-advance dispatch point (the
     * ProdReleaseServiceImpl.passPlanGate twin; its distinct disposal semantics are preserved: a
     * denial stops the chain and the release goes PARTIAL_FAILED immediately via the caller's
     * aggregateReleaseCompletion). Recomputes the canonical manifest hash (ReleasePlanHashUtils)
     * and compares against the stmt-level plan_hash pin — order hash → PLAN → B precheck → A diff.
     * NEVER overridable (integrity class — no override service is consulted; the text-hash-drift
     * twin). Operator falls back to SYSTEM (callback scope has no user).
     * <p>
     * C8 M5.2 (O-C7-5 residual face — the console twin's REVISED null-plan semantics verbatim):
     * a null-plan stmt reads the manifest ONCE — EMPTY = genuine legacy pass (byte-identical),
     * NON-EMPTY = the pin was lost/dirty-written → drift.
     *
     * @return true → chain proceeds; false → stmt FAILED + RELEASE_PLAN_DRIFT recorded.
     */
    private boolean passChainPlanGate(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release,
                                      DmProdReleaseStmtDO stmt) {
        java.util.List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO> manifest
            = this.prodReleaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId());
        if (stmt.getPlanHash() == null && (manifest == null || manifest.isEmpty())) {
            return true; // null-plan legacy — no pin, no plan
        }
        String recomputedPlan = com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils
            .hash(manifest); // null when the manifest is empty
        if (java.util.Objects.equals(stmt.getPlanHash(), recomputedPlan)) {
            return true;
        }
        this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "FAILED",
            "Plan drift: stored=" + stmt.getPlanHash() + " recomputed=" + recomputedPlan);
        Map<String, Object> data = new HashMap<>();
        data.put("stmtId", stmt.getId());
        data.put("storedPlanHash", stmt.getPlanHash());
        data.put("recomputedPlanHash", recomputedPlan);
        appendReleaseEvent(release.getId(),
            com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_PLAN_DRIFT,
            null, "FAILED", null, JsonUtils.toJson(data));
        return false;
    }

    /**
     * ADR-011 unified schema-gate disposal at the chain-advance gate point (the third gate;
     * its distinct semantics are preserved: a denial stops the chain and the release goes
     * PARTIAL_FAILED immediately via the caller's aggregateReleaseCompletion). Same
     * deny / governed-override-consumption / event selection as the console-side twin
     * ProdReleaseServiceImpl.passSchemaGate — operator falls back to SYSTEM (callback scope has
     * no user; the grantor trail lives in eventData.operator).
     *
     * @return true → chain proceeds; false → stmt FAILED + denial event recorded.
     */
    private boolean passChainSchemaGate(com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO release,
                                        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO stmt,
                                        String gateType,
                                        com.clougence.clouddm.console.web.component.governance.PrecheckConclusion result) {
        if (result.isDeny()) {
            com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override
                = this.schemaGateOverrideService.findAndConsume(release.getId(), stmt.getId(), gateType,
                    buildGateConsumeDetail(gateType, stmt, result));
            if (override != null) {
                appendReleaseEvent(release.getId(),
                    com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_GATE_OVERRIDE,
                    null, null, null, gateOverrideEventData(override, gateType, result, stmt.getId()));
                return true;
            }
            this.prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), "FAILED", result.toDetailText());
            com.clougence.clouddm.platform.dal.model.dbchange.GovEventType denyEvent;
            if (result.isBlock()) {
                denyEvent = com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)
                    ? com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_PRECHECK_FAILED
                    : com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_DRIFT;
            } else {
                denyEvent = com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_GATE_UNVERIFIABLE;
            }
            appendReleaseEvent(release.getId(), denyEvent, null, "FAILED", null,
                result.toEventData(stmt.getId(), gateType));
            return false;
        }
        if (!result.getNotes().isEmpty()) {
            appendReleaseEvent(release.getId(), gateNoteEventType(gateType, result),
                null, null, null, result.toEventData(stmt.getId(), gateType));
        } else if (result.isWarnSkip()) {
            // Dead-code defense — no WARN_SKIP producer remains since ADR-011
            appendReleaseEvent(release.getId(),
                com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)
                    ? com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_PRECHECK_SKIPPED
                    : diffWarnEventType(result),
                null, null, null, result.toEventData(stmt.getId(), gateType));
        }
        return true;
    }

    /** PASS-note → WARN-class event mapping — twin of ProdReleaseServiceImpl.gateNoteEventType. */
    private static com.clougence.clouddm.platform.dal.model.dbchange.GovEventType gateNoteEventType(
        String gateType, com.clougence.clouddm.console.web.component.governance.PrecheckConclusion result) {
        if (com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)) {
            return com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_PRECHECK_UNCERTAIN;
        }
        if (result.hasNote(com.clougence.clouddm.console.web.component.governance.PrecheckConclusion.Note.SNAPSHOT_MISSING_LEGACY)) {
            return com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_SNAPSHOT_MISSING;
        }
        return com.clougence.clouddm.platform.dal.model.dbchange.GovEventType.RELEASE_SCHEMA_DRIFT_WARN;
    }

    private static String buildGateConsumeDetail(String gateType,
        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO stmt,
        com.clougence.clouddm.console.web.component.governance.PrecheckConclusion result) {
        String reason = result.isBlock() ? result.toDetailText() : result.getSkipReason();
        String detail = "gate=" + gateType + " stmt=" + stmt.getId() + " result=" + result.getType()
            + (reason == null ? "" : " reason=" + reason);
        return detail.length() > 512 ? detail.substring(0, 512) : detail;
    }

    private static String gateOverrideEventData(
        com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override,
        String gateType, com.clougence.clouddm.console.web.component.governance.PrecheckConclusion result, long stmtId) {
        Map<String, Object> data = new HashMap<>();
        data.put("stmtId", stmtId);
        data.put("gateType", gateType);
        data.put("overrideId", override.getId());
        data.put("reason", override.getReason());
        data.put("expireAt", override.getExpireAt());
        data.put("operator", override.getOperatorUid());
        data.put("checkResult", result.getType().name());
        return JsonUtils.toJson(data);
    }

    // ==================== V2 job completion aggregation ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void handleV2JobCompletion(long jobId, boolean success, String errorDetail) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryById(jobId);
        if (job == null || job.getDependOnGroupId() == null) {
            return; // not a v2 job
        }

        // Lock the ticket row BEFORE writing group status: parallel group jobs finish within
        // the same second, and under RR isolation two concurrent transactions would each see
        // the other group still non-terminal in their own snapshot — both then skip the
        // completion below and the ticket sticks at WAIT_EXEC forever. The row lock serializes
        // them, so the later transaction always reads the earlier one's committed group status.
        DmTicketDbStmtDO group = this.ticketDbStmtDal.stmtMapper().queryById(job.getDependOnGroupId());
        if (group == null) {
            return;
        }
        DmApprovalDO ticket = this.approvalDal.approvalMapper().selectByIdForUpdate(group.getTicketId());
        if (ticket == null) {
            return;
        }

        // B6 M2: segment-aware completion — a group carrying a segment runtime delegates to the
        // orchestrator (fresh under-lock re-read + segment-status CAS + jobBizId cross-check →
        // segment terminal + summary → chained next-segment dispatch, or the group terminal
        // write when this was the LAST segment). The aggregation tail below is SHARED by both
        // shapes (unchanged semantics — "all groups terminal → ticket terminal"); a CAS skip
        // (replayed callback / a concurrent writer already advanced) returns WITHOUT re-driving
        // the tail — exactly-once, the first writer owns it (the :412 concurrency contract).
        if (StringUtils.isNotBlank(group.getExecSegments())) {
            boolean advanced = this.ticketSegmentService.completeAutoexecSegmentUnderLock(
                ticket, job.getDependOnGroupId(), job.getBizId(), success, errorDetail, job.getUid());
            if (!advanced) {
                return;
            }
        } else {
            // Update group exec_status
            String groupStatus = success ? "SUCCESS" : "FAILED";
            this.ticketDbStmtDal.stmtMapper().updateExecStatus(job.getDependOnGroupId(), groupStatus, errorDetail);
        }

        // Check all groups for this ticket
        List<DmTicketDbStmtDO> allGroups = this.ticketDbStmtDal.stmtMapper().queryByTicketId(group.getTicketId());
        boolean allTerminal = allGroups.stream().allMatch(g ->
            "SUCCESS".equals(g.getExecStatus()) || "FAILED".equals(g.getExecStatus()));

        if (allTerminal) {
            boolean anyFailed = allGroups.stream().anyMatch(g -> "FAILED".equals(g.getExecStatus()));
            if (anyFailed) {
                this.approvalStateService.failExecution(ticket.getBizId(),
                    "One or more database groups failed execution");
            } else {
                this.approvalStateService.completeExecution(ticket.getBizId());
            }
        }
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void startJob(String jobBizId, String operatorUid) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByBizId(jobBizId);
        this.startPreparedJob(job, operatorUid, "jobBizId: " + jobBizId);
    }

    private void startPreparedJob(DmExecAutoJobDO job, String operatorUid, String jobIdentity) {
        if (StringUtils.isBlank(operatorUid)) {
            throw new IllegalArgumentException("Auto execution operator uid is required.");
        }
        if (job == null || this.execDal.autoJobMapper().startPreparedJob(job.getId(), operatorUid) != 1) {
            throw new IllegalStateException("Auto execution job is not ready to start, " + jobIdentity);
        }
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void deleteJob(String jobBizId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByBizId(jobBizId);
        if (job != null) {
            this.doDeleteJob(job.getId());
        }
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public boolean deleteJobIfNotDispatched(String jobBizId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByBizId(jobBizId);
        if (job == null) {
            return false; // already gone — nothing deleted
        }
        // Row lock BEFORE the status read: the scheduler's claimJobForPackaging (INIT→PACKAGING)
        // is a row-locked CAS, so whoever takes the lock first wins deterministically — claim
        // first ⇒ we see PACKAGING and skip; delete first ⇒ the claim matches 0 rows and the
        // dispatch no-ops. Never delete a claimed job (it may already be running on the sidecar;
        // see the interface javadoc — B7 N0 strict confirm-cleanup).
        DmExecAutoJobDO locked = this.execDal.autoJobMapper().queryByIdForUpdate(job.getId());
        if (locked == null) {
            return false;
        }
        if (locked.getStatus() != AutoExecJobStatus.PREPARING && locked.getStatus() != AutoExecJobStatus.INIT) {
            log.warn("Skip deleting dispatched auto execution job, jobBizId={}, status={} — left running; "
                + "its completion writeback owns the group state", jobBizId, locked.getStatus());
            return false;
        }
        this.doDeleteJob(locked.getId());
        return true;
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public boolean deleteGroupJobIfNotDispatched(long groupId) {
        // B7 N1b: the group-keyed cleanup guard (interface javadoc) — a segmented group's job
        // bizId lives inside the orchestrator's dispatch (invisible to the confirm loop), so the
        // strict cleanup resolves it through the uk single row and delegates to the IDENTICAL
        // bizId-keyed race-free guard (never a plain deleteJob — the N0 check lesson).
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByDependOnGroupId(groupId);
        if (job == null) {
            return false; // no job — a GHOST/DML_BATCH first segment (a live body owns the group) or nothing was created
        }
        return deleteJobIfNotDispatched(job.getBizId());
    }

    private void doDeleteJob(long jobId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByIdForUpdate(jobId);
        if (job == null) {
            return;
        }
        this.execDal.autoTaskMapper().deleteByJobId(jobId);
        this.execDal.autoJobMapper().deleteById(jobId);
    }

    @Override
    public void dispatchJob(Long jobId) {
        if (this.execDal.autoJobMapper().claimJobForPackaging(jobId) != 1) {
            return;
        }
        // Phase 7 touchpoint #3: gate-two guard (covers retry/reschedule paths — §4.6)
        DmExecAutoJobDO guardJob = this.execDal.autoJobMapper().queryById(jobId);
        if (guardJob != null) {
            log.info("[SqlExecution] stage=dispatch_claimed, jobId={}, groupId={}, releaseStmtId={}, dsId={}",
                jobId, guardJob.getDependOnGroupId(), guardJob.getDependOnReleaseStmtId(), guardJob.getDataSourceId());
            // P3 release branch: dependOnReleaseStmtId != null → release stmt → release
            if (guardJob.getDependOnReleaseStmtId() != null) {
                com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO guardStmt
                    = this.prodReleaseDal.stmtMapper().queryById(guardJob.getDependOnReleaseStmtId());
                if (guardStmt != null) {
                    com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO guardRelease
                        = this.prodReleaseDal.releaseMapper().queryById(guardStmt.getReleaseId());
                    if (guardRelease != null) {
                        // Verify release is EXECUTING and stmt is PENDING/FAILED
                        boolean releaseOk = "EXECUTING".equals(guardRelease.getStatus())
                            && ReleaseExecutionPolicy.allows(guardRelease, guardStmt);
                        boolean stmtOk = "PENDING".equals(guardStmt.getExecStatus())
                            || "FAILED".equals(guardStmt.getExecStatus())
                            || "EXECUTING".equals(guardStmt.getExecStatus());
                        if (!releaseOk || !stmtOk) {
                            log.warn("[SqlExecution] stage=dispatch_denied, jobId={}, releaseId={}, stmtId={}, releaseStatus={}, stmtStatus={}",
                                jobId, guardRelease.getId(), guardStmt.getId(), guardRelease.getStatus(), guardStmt.getExecStatus());
                            this.doDeleteJob(jobId);
                            this.prodReleaseDal.stmtMapper().updateExecStatus(guardStmt.getId(), "PENDING",
                                "Release not EXECUTING or stmt not in retryable state");
                            return;
                        }
                    }
                }
            } else if (guardJob.getDependOnGroupId() != null) {
                DmTicketDbStmtDO guardGroup = this.ticketDbStmtDal.stmtMapper().queryById(guardJob.getDependOnGroupId());
                if (guardGroup != null) {
                    DmApprovalDO guardTicket = this.approvalDal.approvalMapper().queryById(guardGroup.getTicketId());
                    if (guardTicket != null) {
                        com.clougence.clouddm.console.web.component.governance.GuardConclusion guardConclusion
                            = this.govExecutionGuardService.checkByJob(guardTicket.getPrimaryUid(), jobId);
                        if (guardConclusion.isDeny()) {
                            log.warn("[SqlExecution] stage=dispatch_denied, jobId={}, ticketId={}, groupId={}, reason=execution_guard",
                                jobId, guardTicket.getId(), guardGroup.getId());
                            this.doDeleteJob(jobId);
                            // restore group to PENDING for retry
                            this.ticketDbStmtDal.stmtMapper().updateExecStatus(guardGroup.getId(), "PENDING", guardConclusion.getSummary());
                            return;
                        }
                    }
                }
            } else {
                // Existing path: dependOnBizId → ticket
                DmApprovalDO guardTicket = this.approvalDal.approvalMapper().queryByBizId(guardJob.getDependOnBizId());
                if (guardTicket != null) {
                    com.clougence.clouddm.console.web.component.governance.GuardConclusion guardConclusion
                        = this.govExecutionGuardService.checkByJob(guardTicket.getPrimaryUid(), jobId);
                    if (guardConclusion.isDeny()) {
                        log.warn("[SqlExecution] stage=dispatch_denied, jobId={}, ticketId={}, reason=execution_guard",
                            jobId, guardTicket.getId());
                        // Delete job+tasks (not markJobFailed) to free the depend_on_biz_id
                        // UNIQUE constraint (uk_exec_auto_job_depend_biz) for re-confirmation —
                        // matches prepareExecJobAsync catch pattern (deleteJob + restore).
                        this.doDeleteJob(jobId);
                        this.approvalControlService.restoreExecutionConfirmationByGuard(guardTicket.getId(), guardConclusion.getSummary());
                        return;
                    }
                }
            }
        }
        DmExecAutoJobDO unitJob = this.execDal.autoJobMapper().queryById(jobId);
        if (unitJob != null && unitJob.getConfig() != null
            && Integer.valueOf(2).equals(unitJob.getConfig().getExecutionModelVersion())) {
            try {
                this.dispatchUnitJob(unitJob);
            } catch (RuntimeException e) {
                String safeMessage = com.clougence.clouddm.console.web.util.DbErrorSanitizer.sanitize(e.getMessage());
                TransactionTemplate failedTx = new TransactionTemplate(this.txManager);
                failedTx.executeWithoutResult(status -> {
                    // Use the same coordinator → job → plan order as result and revision paths.
                    if (unitJob.getDependOnReleaseStmtId() != null) {
                        var stmt = this.prodReleaseDal.stmtMapper().queryById(unitJob.getDependOnReleaseStmtId());
                        if (stmt == null || this.prodReleaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId()) == null) return;
                    } else if (unitJob.getDependOnGroupId() != null) {
                        var group = this.ticketDbStmtDal.stmtMapper().queryById(unitJob.getDependOnGroupId());
                        if (group == null || this.approvalDal.approvalMapper().selectByIdForUpdate(group.getTicketId()) == null) return;
                    }
                    DmExecAutoJobDO failed = this.execDal.autoJobMapper().queryByIdForUpdate(jobId);
                    // No assignment was committed, therefore no worker could have received this attempt.
                    // Once a WSN exists, even a dispatch RPC error must remain UNKNOWN until fenced.
                    if (failed != null && failed.getWorkerSeqNumber() == null) {
                        var attempt = this.sqlExecutionStates.getAttemptForJob(jobId);
                        if (attempt != null) {
                            // A preparation failure names the unit it rejected, so the plan fails at that
                            // statement and the detail page can show it. Every other dispatch failure has
                            // no unit to blame and keeps the attempt-level lost/stopped marking.
                            if (e instanceof com.clougence.clouddm.console.web.component.execute.unit.SqlUnitPreparationException prepared) {
                                this.sqlExecutionStates.failUndispatchedUnit(jobId, prepared.getUnitId(), safeMessage);
                            } else {
                                this.sqlExecutionStates.markLostAttempt(jobId, safeMessage);
                                this.sqlExecutionStates.confirmAttemptStopped(jobId, attempt.getAttemptId(),
                                    SYSTEM_OPERATOR, "CONSOLE_NOT_DISPATCHED");
                            }
                        }
                        this.execDal.autoJobMapper().markJobFailedIfActive(jobId);
                        if (failed.getDependOnReleaseStmtId() != null) this.handleReleaseJobCompletion(jobId, false, safeMessage);
                        else this.handleV2JobCompletion(jobId, false, safeMessage);
                    }
                });
                throw e;
            }
            return;
        }
        AutoExecTaskPackageInfo taskPackage;
        try {
            taskPackage = this.create(jobId);
        } catch (RuntimeException e) {
            DmExecAutoJobDO failedJob = this.execDal.autoJobMapper().queryById(jobId);
            if (failedJob != null && this.execDal.autoJobMapper().markJobFailedIfActive(jobId) == 1) {
                if (failedJob.getDependOnReleaseStmtId() != null) {
                    this.handleReleaseJobCompletion(jobId, false, null);
                } else if (failedJob.getDependOnGroupId() != null) {
                    this.handleV2JobCompletion(jobId, false, null);
                } else {
                    this.approvalStateService.failExecution(failedJob.getDependOnBizId(), null);
                }
            }
            throw e;
        }

        TransactionTemplate tx = new TransactionTemplate(this.txManager);
        Map.Entry<RSocketSendDTO, AutoExecJobDTO> dispatch = tx.execute(status -> {
            DmExecAutoJobDO jobDO = execDal.autoJobMapper().queryByIdForUpdate(jobId);
            if (jobDO == null || jobDO.getStatus() != AutoExecJobStatus.PACKAGING) {
                log.info("{} was dispatched by another console", jobId);
                return null;
            }

            DsCacheEntry dsCacheEntry = cacheDao.queryByDsId(jobDO.getDataSourceId());
            if (dsCacheEntry.getClusterId() == null) {
                execDal.autoJobMapper().updateJobStatus(jobDO.getId(), AutoExecJobStatus.FAILED);
                return null;
            }

            RSocketSendDTO sendDTO = buildRSocketSendDTO(dsCacheEntry.getClusterId());
            AutoExecJobDTO autoExecJob = prepareJobData(jobDO, taskPackage);

            jobDO.setStatus(AutoExecJobStatus.WAIT_EXEC);
            jobDO.setLastReportTime(new Date());
            jobDO.setWorkerSeqNumber(sendDTO.getWorkerSeqNumber());
            execDal.autoJobMapper().updateById(jobDO);
            return new AbstractMap.SimpleImmutableEntry<>(sendDTO, autoExecJob);
        });
        if (dispatch == null) {
            return;
        }

        DmExecAutoJobDO dispatchedJob = this.execDal.autoJobMapper().queryById(jobId);
        this.approvalStateService.markExecutionDispatched(dispatchedJob.getDependOnBizId());
        try {
            this.execRService.dispatchJob(dispatch.getKey(), dispatch.getValue());
        } catch (Throwable e) {
            log.error("dispatch auto exec job failed, jobId: " + jobId, e);
        }
    }

    private void dispatchUnitJob(DmExecAutoJobDO job) {
        TransactionTemplate tx = new TransactionTemplate(this.txManager);
        Map.Entry<RSocketSendDTO, com.clougence.clouddm.api.sidecar.autoexec.SqlUnitJobDTO> dispatch = tx.execute(status -> {
            DmExecAutoJobDO locked = this.execDal.autoJobMapper().queryByIdForUpdate(job.getId());
            if (locked == null || locked.getStatus() != AutoExecJobStatus.PACKAGING) return null;
            DsCacheEntry ds = this.cacheDao.queryByDsId(locked.getDataSourceId());
            RSocketSendDTO send = this.buildRSocketSendDTO(ds.getClusterId());
            AutoExecJobDTO context = this.prepareJobData(locked, null);
            var request = this.sqlUnitJobAdapter.prepare(locked, context.getContextDTO());
            locked.setStatus(AutoExecJobStatus.WAIT_EXEC);
            locked.setWorkerSeqNumber(send.getWorkerSeqNumber());
            locked.setLastReportTime(new Date());
            this.execDal.autoJobMapper().updateById(locked);
            return new AbstractMap.SimpleImmutableEntry<>(send, request);
        });
        if (dispatch != null) {
            // A distinct RPC is mandatory: old workers must never downgrade this to full SQL.
            log.info("[SqlExecution] stage=dispatch_sending, jobId={}, attemptId={}, worker={}",
                job.getId(), dispatch.getValue().getAttemptId(), dispatch.getKey().getWorkerSeqNumber());
            this.sqlUnitExecRService.dispatchUnitJob(dispatch.getKey(), dispatch.getValue());
            log.info("[SqlExecution] stage=dispatch_acknowledged, jobId={}, attemptId={}, worker={}",
                job.getId(), dispatch.getValue().getAttemptId(), dispatch.getKey().getWorkerSeqNumber());
        }
    }

    @Override
    public AutoExecTaskPackageInfo create(long jobId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryById(jobId);
        if (job.getStatus() != AutoExecJobStatus.PACKAGING) {
            throw new IllegalStateException("Auto execution job is not ready for packaging, jobId: " + jobId);
        }

        DmDsDO dsDO = this.dsDal.dsMapper().queryDsIdentityById(job.getDataSourceId());
        DataSourceConfig dsConfig = this.configService.fetchDsConfigFromExists(dsDO.getId());
        List<String> levels = new ArrayList<>();
        levels.add(dsDO.getDsEnvId().toString());
        levels.add(dsDO.getId().toString());
        levels.addAll(job.getLevels());

        AnalysisQueryOptions options = AnalysisQueryOptions.builder()
            .currentUid(job.getUid())
            .dataSourceId(dsDO.getId())
            .levels(this.configService.parseLevels(levels).levelsParam())
            .skip(QueryAnalysisFeature.REWRITE)
            .build();

        QueryRequest template = DmDsUtils.createRequestCtx(dsConfig);
        template.setRequester(Requester.TICKET);
        DmDsUtils.fillRequestConfig(Collections.singletonList(template), dsDO.getId());
        Long requestDsId = template.getDsId();
        QueryResultConf requestResultConf = template.getResultConf();

        String packageFileName = jobId + ".tasks.zip";
        Path writingFile = Path.of(GlobalConfUtils.getTempDataHome(), "exec", packageFileName + ".tmp");
        try {
            Files.createDirectories(writingFile.getParent());
            Files.deleteIfExists(writingFile);
            Files.createFile(writingFile);

            int maxExecOrder = this.execDal.autoTaskMapper().queryNeedExecTaskMaxOrder(jobId);
            int totalTaskCount = this.execDal.autoTaskMapper().queryNeedExecTaskCount(jobId);
            int processedTaskCount = 0;
            this.approvalStateService.reportExecutionPreparationProgress(job.getDependOnBizId(), 0, totalTaskCount);
            int fileNameWidth = Math.max(1, String.valueOf(maxExecOrder).length());
            MessageDigest digest = MessageDigest.getInstance("MD5");

            try (DigestOutputStream digestOutput = new DigestOutputStream(Files.newOutputStream(writingFile, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE),
                digest); ZipOutputStream zipOutput = new ZipOutputStream(digestOutput, StandardCharsets.UTF_8)) {
                zipOutput.setLevel(Deflater.BEST_SPEED);

                int afterExecOrder = 0;
                while (true) {
                    List<Long> taskIds = this.execDal.autoTaskMapper().queryNeedExecTaskIdsBatch(jobId, afterExecOrder, TASK_FETCH_BATCH_SIZE);
                    if (taskIds.isEmpty()) {
                        break;
                    }

                    List<DmExecAutoTaskDO> tasks = this.execDal.autoTaskMapper().queryNeedExecTasksByIds(jobId, taskIds);
                    if (tasks.size() != taskIds.size()) {
                        throw new IllegalStateException("Auto execution tasks changed while creating package.");
                    }

                    ZipEntry entry = new ZipEntry(String.format(Locale.ROOT, "%0" + fileNameWidth + "d", tasks.get(0).getExecOrder()));
                    entry.setTime(0L);
                    zipOutput.putNextEntry(entry);
                    try (JsonGenerator jsonOutput = JsonUtils.defaultObjectMapper().getFactory().createGenerator(zipOutput)) {
                        jsonOutput.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
                        jsonOutput.setRootValueSeparator(null);
                        for (DmExecAutoTaskDO task : tasks) {
                            if (this.execDal.autoJobMapper().heartbeatPackaging(jobId) != 1) {
                                throw new IllegalStateException("Auto execution job stopped while creating task package.");
                            }
                            try (StringReader reader = new StringReader(task.getExecSql());
                                    Stream<QueryRequest> analyzed = this.analysisService.analysisRequestsStream(dsConfig, reader, Collections.emptyList(), 1, 0, options)) {
                                Iterator<QueryRequest> iterator = analyzed.iterator();
                                if (!iterator.hasNext()) {
                                    throw new IllegalStateException("Auto execution task must contain exactly one SQL statement.");
                                }

                                QueryRequest source = iterator.next();
                                if (iterator.hasNext()) {
                                    throw new IllegalStateException("Auto execution task must contain exactly one SQL statement.");
                                }

                                QueryRequest request = DmDsUtils.createRequestCtx(dsConfig);
                                request.setQueryId(task.getQueryId());
                                request.setQueryBody(source.getQueryBody());
                                request.setQueryArgs(source.getQueryArgs());
                                request.setQueryTypes(source.getQueryTypes());
                                request.setDsId(requestDsId);
                                request.setDsType(source.getDsType());
                                request.setRelations(source.getRelations());
                                request.setColumnList(source.getColumnList());
                                request.setUsingValueProcess(source.isUsingValueProcess());
                                request.setRequester(Requester.TICKET);
                                request.setRequestTime(Timestamp.valueOf(task.getGmtCreate()));
                                request.setResultConf(requestResultConf.clone());
                                this.auditService.prepareAudit(dsDO.getId(), job.getUid(), request);
                                JsonUtils.defaultObjectMapper().writeValue(jsonOutput, request);
                                jsonOutput.writeRaw('\n');
                            }
                            processedTaskCount++;
                            if (processedTaskCount == totalTaskCount || processedTaskCount % 10 == 0) {
                                this.approvalStateService.reportExecutionPreparationProgress(job.getDependOnBizId(), processedTaskCount, totalTaskCount);
                            }
                        }
                    }
                    zipOutput.closeEntry();
                    afterExecOrder = tasks.get(tasks.size() - 1).getExecOrder();
                }
            }

            String md5 = HexFormat.of().formatHex(digest.digest());
            long fileSize = Files.size(writingFile);
            long attachmentId = this.localFileService.addAsEditing(job.getUid(), writingFile, packageFileName, SysAttachmentType.SQL_FILE_TASK);
            AutoExecTaskPackageInfo info = new AutoExecTaskPackageInfo();
            info.setAttachmentId(attachmentId);
            info.setFileSize(fileSize);
            info.setMd5(md5);
            return info;
        } catch (Exception e) {
            try {
                Files.deleteIfExists(writingFile);
            } catch (Exception deleteError) {
                log.warn("delete incomplete auto execution task package failed: {}", writingFile, deleteError);
            }
            throw new IllegalStateException("Create auto execution task package failed, jobId: " + jobId, e);
        }
    }

    @Override
    public byte[] read(long jobId, long attachmentId, long offset, int length) {
        if (offset < 0 || length <= 0) {
            throw new IllegalArgumentException("Invalid auto execution task package read range.");
        }
        DmExecAutoJobDO job = this.requireJob(jobId);
        return this.localFileService.consumeEditing(job.getUid(), attachmentId, packageFile -> {
            try (FileChannel channel = FileChannel.open(packageFile, StandardOpenOption.READ)) {
                long fileSize = channel.size();
                if (offset >= fileSize) {
                    this.localFileService.renewEditing(job.getUid(), attachmentId);
                    return new byte[0];
                }

                int readLength = (int) Math.min(length, fileSize - offset);
                ByteBuffer buffer = ByteBuffer.allocate(readLength);
                channel.position(offset);
                while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                    // Continue until the requested block is full or EOF is reached.
                }

                byte[] result;
                if (buffer.position() == readLength) {
                    result = buffer.array();
                } else {
                    result = new byte[buffer.position()];
                    buffer.flip();
                    buffer.get(result);
                }
                this.localFileService.renewEditing(job.getUid(), attachmentId);
                return result;
            }
        });
    }

    @Override
    public void delete(long attachmentId) {
        this.localFileService.deleteRecord(attachmentId);
    }

    private DmExecAutoJobDO requireJob(long jobId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryById(jobId);
        if (job == null) {
            throw new IllegalStateException("Auto execution job does not exist, jobId: " + jobId);
        }
        return job;
    }

    private AutoExecJobDTO prepareJobData(DmExecAutoJobDO job, AutoExecTaskPackageInfo taskPackage) {
        AutoExecJobDTO job4Auto = new AutoExecJobDTO();
        job4Auto.setReleaseJob(job.getDependOnReleaseStmtId() != null);
        job4Auto.setErrorStrategy(job.getConfig().getErrorStrategy());
        job4Auto.setRetryCount(job.getConfig().getRetryCount());
        job4Auto.setRetryWaitTime(job.getConfig().getRetryWaitTime());
        job4Auto.setEnableTransactional(job.getConfig().isEnableTransactional());
        DmDsDO dsDO = this.dsDal.dsMapper().queryDsIdentityById(job.getDataSourceId());
        DataSourceConfig dsConfig = this.configService.fetchDsConfigFromExists(dsDO.getId());

        List<String> levels = new ArrayList<>();
        levels.add(dsDO.getDsEnvId().toString());
        levels.add(dsDO.getId().toString());
        levels.addAll(job.getLevels());
        Map<UmiTypes, Object> levelsParam = this.configService.parseLevels(levels).levelsParam();

        Map<String, Object> params = new HashMap<>();
        params.put(SessionSpi.PARAMS_DEFAULT_DB, StringUtils.toString(levelsParam.get(UmiTypes.Catalog)));
        params.put(SessionSpi.PARAMS_DEFAULT_SCHEMA, StringUtils.toString(levelsParam.get(UmiTypes.Schema)));
        SessionSpi sessionSpi = PluginManager.findSessionSpi(dsDO.getDataSourceType());
        SessionContextDTO contextDTO = sessionSpi.createSessionContext(dsConfig, params);

        job4Auto.setContextDTO(contextDTO);
        job4Auto.setDsId(dsDO.getId());
        job4Auto.setJobId(job.getId());
        job4Auto.setTaskPackage(taskPackage);
        return job4Auto;
    }

    @Override
    public void continueTask(String bizId, long taskId) {
        DmExecAutoJobDO job = requireJob(bizId);
        if (job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
        }

        if (job.getStatus() != AutoExecJobStatus.PAUSE && job.getStatus() != AutoExecJobStatus.FAILED) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_WRONG_OPERATE_ERROR_MESSAGE.name()));
        }

        DmExecAutoTaskDO execTaskDO = execDal.autoTaskMapper().selectById(taskId);
        if (execTaskDO == null || !execTaskDO.getAutoExecJobId().equals(job.getId())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_TASK_JOB_NOT_MATCH_ERROR_MESSAGE.name()));
        }
        if (execTaskDO.getStatus() != AutoExecTaskStatus.CANCELED) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_TASK_NOT_SKIPPED.name()));
        }

        execDal.autoTaskMapper().updateStatusByTaskId(execTaskDO.getId(), AutoExecTaskStatus.WAIT_EXEC);
    }

    @Override
    public boolean skipTask(String bizId, long taskId) {
        DmExecAutoJobDO job = requireJob(bizId);
        if (job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
        }

        if (job.getStatus() != AutoExecJobStatus.PAUSE && job.getStatus() != AutoExecJobStatus.FAILED) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_WRONG_OPERATE_ERROR_MESSAGE.name()));
        }
        DmExecAutoTaskDO execTaskDO = execDal.autoTaskMapper().selectById(taskId);
        if (execTaskDO == null || !Objects.equals(execTaskDO.getAutoExecJobId(), job.getId())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_TASK_JOB_NOT_MATCH_ERROR_MESSAGE.name()));
        }

        if (execTaskDO.getStatus() == AutoExecTaskStatus.FINISH || execTaskDO.getStatus() == AutoExecTaskStatus.WAIT_CONFIRM) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_TASK_IS_FINISH.name()));
        }

        execDal.autoTaskMapper().updateStatusByTaskId(execTaskDO.getId(), AutoExecTaskStatus.CANCELED);

        int count = this.execDal.autoTaskMapper().queryNeedExecTaskCount(job.getId());
        if (count == 0) {
            this.execDal.autoJobMapper().finishJob(job.getId());
            this.approvalStateService.completeExecution(job.getDependOnBizId());
            return true;
        }
        return false;
    }

    @Override
    public DmAutoExecJobVO queryAutoExecJob(String bizId, boolean canOperate) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByDependOnBizId(bizId);
        if (job == null) {
            return null;
        }

        DmAutoExecJobVO vo = new DmAutoExecJobVO();
        vo.setExecType(job.getExecType());
        vo.setLastReportTime(DateFormatType.s_yyyyMMdd_HHmmss.format(job.getLastReportTime()));
        if (job.getStatus() == AutoExecJobStatus.PACKAGING) {
            vo.setStatus(AutoExecJobStatus.INIT);
        } else {
            vo.setStatus(job.getStatus());
        }
        vo.setExecTime(DateFormatType.s_yyyyMMdd_HHmmss.format(job.getScheduleTime()));
        vo.setQueryId(job.getQueryId());
        vo.setId(job.getId());
        vo.setEnableTransactional(job.getConfig().isEnableTransactional());

        if (job.getWorkerSeqNumber() != null && job.getStatus() != AutoExecJobStatus.INIT && job.getStatus() != AutoExecJobStatus.FINISH
            && job.getStatus() != AutoExecJobStatus.TERMINATION) {
            DmSysWorkerDO workerStatus = this.systemDal.workerMapper().getByWsn(job.getWorkerSeqNumber());
            vo.setWorkerIP(workerStatus.getWorkerIp());
            vo.setWorkerStatus(workerStatus.getConnStatus());
            vo.setWorkerSeqNumber(workerStatus.getWorkerSeqNumber());
        }

        if (!job.getNormal()) {
            vo.setNormal(false);
            vo.setMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_JOB_ERROR_STATUS_MESSAGE.name()));
        }

        if (!canOperate) {
            return vo;
        }

        switch (job.getStatus()) {
            case INIT:
            case WAIT_EXEC:
            case EXECUTING: {
                vo.setCanPause(true);
                break;
            }
            case PAUSE: {
                vo.setCanRestart(true);
                vo.setCanEnd(true);
                break;
            }
            case FAILED: {
                vo.setCanRetry(true);
                vo.setCanEnd(true);
                break;
            }
        }
        return vo;
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void stopJob(String bizId) {
        DmExecAutoJobDO job = requireJob(bizId);
        this.stopJob(job.getId());
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void endJob(String bizId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByDependOnBizId(bizId);
        if (job == null || job.getStatus() == AutoExecJobStatus.TERMINATION) {
            return;
        }
        if (job.getStatus() != AutoExecJobStatus.PAUSE && job.getStatus() != AutoExecJobStatus.FAILED) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_RETRY_JOB_ERROR_MESSAGE.name()));
        }

        job.setStatus(AutoExecJobStatus.TERMINATION);
        execDal.autoJobMapper().updateById(job);
        execDal.autoTaskMapper().cancelAllWaitTask(job.getId());
        this.approvalStateService.cancelExecution(job.getDependOnBizId());
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void retryJob(String bizId) {
        DmExecAutoJobDO job = requireJob(bizId);
        if (job.getStatus() != AutoExecJobStatus.FAILED && job.getStatus() != AutoExecJobStatus.PAUSE) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_RETRY_JOB_ERROR_MESSAGE.name()));
        }

        job.setStatus(AutoExecJobStatus.INIT);
        int updateCount = execDal.autoJobMapper().retryJob(job.getId());
        if (updateCount <= 0) {
            return;
        }
        execDal.autoTaskMapper().retryTask(job.getId());
    }

    @Override
    public DmPageVO<DmAutoExecTaskVO> queryAutoExecTaskSummaryList(String bizId, boolean canOperate, AutoExecTaskStatus status, PageObj pageDO, int sqlSummaryLength) {
        Page<?> page = PageUtils.startPage(pageDO);
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByDependOnBizId(bizId);
        if (job == null) {
            return new DmPageVO<>(page);
        }
        IPage<DmExecAutoTaskDO> iPage = this.execDal.autoTaskMapper().querySummaryListByJobId(page, job.getId(), status, sqlSummaryLength);
        return this.convertTaskPage(job, canOperate, iPage);
    }

    private DmPageVO<DmAutoExecTaskVO> convertTaskPage(DmExecAutoJobDO job, boolean canOperate, IPage<DmExecAutoTaskDO> iPage) {
        DmPageVO<DmAutoExecTaskVO> result = new DmPageVO<>(iPage);

        for (DmExecAutoTaskDO taskDO : iPage.getRecords()) {
            DmAutoExecTaskVO vo = new DmAutoExecTaskVO();
            vo.setTaskId(taskDO.getId());
            vo.setStatus(taskDO.getStatus());
            vo.setExecSql(taskDO.getExecSql());
            vo.setAffectLine(taskDO.getAffectRow() != null ? taskDO.getAffectRow() : 0L);
            vo.setExecCount(taskDO.getExecCount());
            vo.setExecuteOrder(taskDO.getExecOrder());
            vo.setActualStartTime(DateFormatType.s_yyyyMMdd_HHmmss.format(taskDO.getGmtLastStart()));
            vo.setActualEndTime(DateFormatType.s_yyyyMMdd_HHmmss.format(taskDO.getGmtLastEnd()));
            if (canOperate) {
                boolean jobPause = job.getStatus() == AutoExecJobStatus.PAUSE || job.getStatus() == AutoExecJobStatus.FAILED;
                boolean canSkip = jobPause && taskDO.getStatus() != AutoExecTaskStatus.FINISH && taskDO.getStatus() != AutoExecTaskStatus.CANCELED;
                boolean canCancelSkip = jobPause && taskDO.getStatus() == AutoExecTaskStatus.CANCELED;
                vo.setCanSkip(canSkip);
                vo.setCanCancelSkip(canCancelSkip);
            }
            result.getRecords().add(vo);
        }
        return result;
    }

    @Override
    public String queryAutoExecTaskSql(String bizId, long taskId) {
        DmExecAutoJobDO job = this.requireJob(bizId);
        DmExecAutoTaskDO task = this.execDal.autoTaskMapper().selectById(taskId);
        if (task == null || !job.getId().equals(task.getAutoExecJobId())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_WRONG_OPERATE_ERROR_MESSAGE.name()));
        }
        return task.getExecSql();
    }

    private DmExecAutoJobDO requireJob(String bizId) {
        DmExecAutoJobDO job = this.execDal.autoJobMapper().queryByDependOnBizId(bizId);
        if (job == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_WRONG_OPERATE_ERROR_MESSAGE.name()));
        }
        return job;
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    private void stopJob(Long jobId) {
        DmExecAutoJobDO job = execDal.autoJobMapper().queryByIdForUpdate(jobId);

        AutoExecJobStatus status = job.getStatus();
        if (status == AutoExecJobStatus.INIT || status == AutoExecJobStatus.PACKAGING) {
            job.setStatus(AutoExecJobStatus.PAUSE);
            this.execDal.autoJobMapper().updateById(job);
            return;
        }

        if (status == AutoExecJobStatus.PAUSE || status == AutoExecJobStatus.FAILED || status == AutoExecJobStatus.FINISH) {
            log.warn("{} was already stop", jobId);
            return;
        }

        if (status == AutoExecJobStatus.PAUSING) {
            return;
        }

        if (job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())) {
            this.sqlUnitExecRService.pauseUnitJob(CallUtils.buildSendDTO(job.getWorkerSeqNumber()), jobId);
        } else {
            this.execRService.pauseJob(CallUtils.buildSendDTO(job.getWorkerSeqNumber()), jobId);
        }

        job.setStatus(AutoExecJobStatus.PAUSING);
        this.execDal.autoJobMapper().updateById(job);
    }

    private RSocketSendDTO buildRSocketSendDTO(long bindClusterId) {
        List<DmSysWorkerDO> workers = this.systemDal.workerMapper().queryConnectedByClusterId(bindClusterId);
        if (workers.isEmpty()) {
            throw new ErrorMessageException(DmErrorCode.CLUSTER_HAVE_NO_WORKS_ERROR.code(), MessageUtils.getClusterHaveNoWorksErrorMessage(bindClusterId));
        }

        DmSysWorkerDO worker = workers.get(new Random(System.currentTimeMillis()).nextInt(workers.size()));

        RSocketSendDTO sendDTO = new RSocketSendDTO();
        sendDTO.setClusterId(worker.getClusterId());
        sendDTO.setWorkerSeqNumber(worker.getWorkerSeqNumber());
        sendDTO.setWorkerIP(worker.getWorkerIp());
        sendDTO.setRSocketSendType(RSocketSendType.SPECIFIED);

        return sendDTO;
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void replaceTask(String bizId, long failedTaskId, String newExecSql) {
        DmExecAutoJobDO job = requireJob(bizId);
        if (job.getConfig() != null && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
        }


        DmExecAutoTaskDO failedTask = this.execDal.autoTaskMapper().selectById(failedTaskId);
        if (failedTask == null || !Objects.equals(failedTask.getAutoExecJobId(), job.getId())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_TASK_JOB_NOT_MATCH_ERROR_MESSAGE.name()));
        }

        if (failedTask.getStatus() != AutoExecTaskStatus.FAILED && failedTask.getStatus() != AutoExecTaskStatus.ROLLBACK) {
            throw new ErrorMessageException("Only FAILED or ROLLBACK tasks can be replaced, current status: " + failedTask.getStatus());
        }

        // Old task → CANCELED (never replayed: CANCELED ∉ retryTask/create replay set)
        this.execDal.autoTaskMapper().updateStatusByTaskId(failedTaskId, AutoExecTaskStatus.CANCELED);

        // New task row: reuses exec_order, new biz_id/query_id (same generators as createJob)
        DmExecAutoTaskDO newTask = new DmExecAutoTaskDO();
        newTask.setExecSql(newExecSql);
        newTask.setExecOrder(failedTask.getExecOrder());
        newTask.setStatus(AutoExecTaskStatus.WAIT_EXEC);
        newTask.setAutoExecJobId(job.getId());
        newTask.setBizId(DmTeamUtils.nextExecTaskBizId());
        newTask.setQueryId(UUID.randomUUID().toString());
        this.execDal.autoTaskMapper().batchInsert(List.of(newTask));
    }
}
