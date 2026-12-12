/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not obtain a copy of the License at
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

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.component.governance.PrecheckConclusion;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.dbchange.DmDbChangeEventMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.utils.JsonUtils;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;

/**
 * Tests for AutoExecImpl release job completion + guard third branch:
 * - Chained execution: same-DB seq serial trigger, FAILED stops chain, aggregation
 * - Hash drift in chained execution
 * - Guard third branch: deny when release not EXECUTING, deny when stmt not retryable
 */
public class AutoExecReleaseJobCompletionTest {

    private AutoExecServiceImpl     autoExecService;
    private ProdReleaseDal           prodReleaseDal;
    private DmProdReleaseMapper      releaseMapper;
    private DmProdReleaseStmtMapper  stmtMapper;
    private ExecutionDal             execDal;
    private DmExecAutoJobMapper      autoJobMapper;
    private DbChangeEventDal        dbChangeEventDal;
    private DmDbChangeEventMapper     eventMapper;
    private ApprovalDal              approvalDal;
    private DmApprovalMapper          approvalMapper;
    private ProdReleaseStateMachine  releaseStateMachine;
    private ApprovalStateService     approvalStateService;
    private ReleaseSchemaPrecheckService releaseSchemaPrecheckService;
    private com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService schemaGateOverrideService;

    private static final String UID = "uid-operator";

    @Before
    public void setUp() {
        autoExecService = new AutoExecServiceImpl();

        prodReleaseDal = mock(ProdReleaseDal.class);
        releaseMapper = mock(DmProdReleaseMapper.class);
        stmtMapper = mock(DmProdReleaseStmtMapper.class);
        when(stmtMapper.queryByIdForUpdate(anyLong())).thenAnswer(call -> stmtMapper.queryById(call.getArgument(0)));
        ReflectionTestUtils.setField(autoExecService, "sqlUnitJobAdapter",
            mock(com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter.class));
        when(prodReleaseDal.releaseMapper()).thenReturn(releaseMapper);
        when(prodReleaseDal.stmtMapper()).thenReturn(stmtMapper);
        // ADR-013 M2: handleReleaseJobCompletion + createReleaseStmtJob read the frozen manifest —
        // an EMPTY list keeps every stmt on the legacy null-plan path (byte-identical assertions).
        com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper segmentMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper.class);
        when(prodReleaseDal.segmentMapper()).thenReturn(segmentMapper);
        when(segmentMapper.queryByReleaseStmtId(anyLong())).thenReturn(java.util.Collections.emptyList());

        execDal = mock(ExecutionDal.class);
        autoJobMapper = mock(DmExecAutoJobMapper.class);
        when(execDal.autoJobMapper()).thenReturn(autoJobMapper);

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);
        when(eventMapper.insert(any(DmDbChangeEventDO.class))).thenReturn(1);

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);

        releaseStateMachine = mock(ProdReleaseStateMachine.class);
        approvalStateService = mock(ApprovalStateService.class);
        releaseSchemaPrecheckService = mock(ReleaseSchemaPrecheckService.class);
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(PrecheckConclusion.pass());
        // Sub-task A: diff service (default pass — no drift)
        com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService releaseSchemaDiffService
            = mock(com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService.class);
        when(releaseSchemaDiffService.diff(any())).thenReturn(PrecheckConclusion.pass());
        // ADR-011: governed override consumption (default: nothing consumable → denials stand)
        schemaGateOverrideService = mock(com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.class);
        when(schemaGateOverrideService.findAndConsume(anyLong(), anyLong(), anyString(), any())).thenReturn(null);

        TicketDbStmtDal ticketDbStmtDal = mock(TicketDbStmtDal.class);
        com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper ticketStmtMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper.class);
        when(ticketDbStmtDal.stmtMapper()).thenReturn(ticketStmtMapper);

        ReflectionTestUtils.setField(autoExecService, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(autoExecService, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(autoExecService, "releaseStateMachine", releaseStateMachine);
        ReflectionTestUtils.setField(autoExecService, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(autoExecService, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(autoExecService, "releaseSchemaPrecheckService", releaseSchemaPrecheckService);
        ReflectionTestUtils.setField(autoExecService, "releaseSchemaDiffService", releaseSchemaDiffService);
        ReflectionTestUtils.setField(autoExecService, "schemaGateOverrideService", schemaGateOverrideService);
        ReflectionTestUtils.setField(autoExecService, "execDal", execDal);
        ReflectionTestUtils.setField(autoExecService, "ticketDbStmtDal", ticketDbStmtDal);
    }

    @Test
    public void retiredUnitJobCallbackCannotOverwriteResumedSnapshot() {
        var job = mock(DmExecAutoJobDO.class);
        when(job.getDependOnReleaseStmtId()).thenReturn(2000L);
        when(autoJobMapper.queryById(3000L)).thenReturn(job);
        var stmt = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(2000L)).thenReturn(stmt);
        when(releaseMapper.selectByIdForUpdate(1000L)).thenReturn(buildRelease(1000L, ProdReleaseStatus.EXECUTING));
        var adapter = (com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter)
            ReflectionTestUtils.getField(autoExecService, "sqlUnitJobAdapter");
        when(adapter.forRelease(stmt)).thenReturn(new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO());
        when(autoJobMapper.queryByIdForUpdate(3000L)).thenReturn(null);
        autoExecService.handleReleaseJobCompletion(3000L, false, "late result");
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
        verify(stmtMapper, never()).nextPendingStmt(anyLong(), anyLong(), anyString(), anyInt());
    }

    @Test
    public void releaseFailureDoesNotSettleWhileAnotherDatabaseIsExecuting() {
        var release = buildRelease(1000L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(1000L)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(1000L)).thenReturn(List.of(
            buildStmt(2000L, 1000L, 10L, "failed_db", 1, "FAILED"),
            buildStmt(2001L, 1000L, 10L, "running_db", 1, "EXECUTING")));
        autoExecService.recoverReleaseCompletionIfDue(1000L);
        verifyNoInteractions(releaseStateMachine, approvalStateService);
    }

    @Test
    public void oldFailedCallbackCannotOverwriteCorrectedPendingSnapshot() {
        var job = mock(DmExecAutoJobDO.class); when(job.getDependOnReleaseStmtId()).thenReturn(2000L);
        when(autoJobMapper.queryById(3000L)).thenReturn(job);
        var stmt = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "PENDING");
        when(stmtMapper.queryById(2000L)).thenReturn(stmt);
        when(releaseMapper.selectByIdForUpdate(1000L)).thenReturn(buildRelease(1000L, ProdReleaseStatus.APPROVED));
        var adapter = (com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter)
            ReflectionTestUtils.getField(autoExecService, "sqlUnitJobAdapter");
        when(adapter.forRelease(stmt)).thenReturn(new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO());
        autoExecService.handleReleaseJobCompletion(3000L, false, "duplicate old result");
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
        verifyNoInteractions(releaseStateMachine);
    }

    // ==================== Chained execution: success chains next ====================
    // Note: full success-chains test requires createReleaseStmtJob dependencies
    // (dsDal, configService, analysisService) which are too heavy for a unit test.
    // The hash drift test below verifies nextPendingStmt is called and the hash
    // check logic; the aggregation tests verify the completion path.

    @Test
    public void handleReleaseJobCompletion_success_noNext_aggregatesToDone() {
        long releaseId = 1000L;
        long stmtId = 2000L;
        long jobId = 3000L;
        long approvalId = 4000L;
        String bizId = "biz-4000";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // No next pending (this was the only/last stmt)
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        // All terminal (only 1 stmt, now SUCCESS)
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn(bizId);
        when(approvalMapper.queryById(approvalId)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("SUCCESS"), isNull());
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.DONE));
        verify(approvalStateService).completeExecution(bizId);
    }

    // ==================== Chained execution: FAILED stops chain ====================

    @Test
    public void handleReleaseJobCompletion_failure_doesNotChain() {
        long releaseId = 1001L;
        long stmtId = 2002L;
        long jobId = 3001L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4001L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // Another stmt in same DB still PENDING
        DmProdReleaseStmtDO otherStmt = buildStmt(2003L, releaseId, 10L, "prod_db", 2, "PENDING");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(stmt, otherStmt));

        autoExecService.handleReleaseJobCompletion(jobId, false, "syntax error");

        // Verify stmt marked FAILED
        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("FAILED"), eq("syntax error"));
        // Verify nextPendingStmt NOT called (chain stopped on failure)
        verify(stmtMapper, never()).nextPendingStmt(anyLong(), anyLong(), anyString(), anyInt());
    }

    // ==================== Aggregation: all SUCCESS -> DONE ====================

    @Test
    public void handleReleaseJobCompletion_allSuccess_aggregatesToDone() {
        long releaseId = 1002L;
        long stmtId = 2004L;
        long jobId = 3002L;
        long approvalId = 4002L;
        String bizId = "biz-4002";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // No next pending (this was the only stmt)
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        // All terminal (only 1 stmt, now SUCCESS)
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn(bizId);
        when(approvalMapper.queryById(approvalId)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Verify transit to DONE
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.DONE));
        // Verify approval completed
        verify(approvalStateService).completeExecution(bizId);
        // Per-stmt success event is written via appendReleaseStmtEvent with a null operator
        // (no operator in scope on the job-completion callback) -> SYSTEM fallback; pins
        // the contract that callback-driven stmt events survive the NOT NULL operator_uid.
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_STMT_SUCCESS".equals(e.getEventType())
                && "SYSTEM".equals(e.getOperatorUid())));
        // RELEASE_DONE event must carry a non-null operator_uid (column is NOT NULL);
        // job-completion aggregation has no operator in scope -> SYSTEM fallback
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_DONE".equals(e.getEventType())
                && "SYSTEM".equals(e.getOperatorUid())));
    }

    // ==================== Aggregation: any FAILED -> PARTIAL_FAILED ====================

    @Test
    public void handleReleaseJobCompletion_someFailed_aggregatesToPartialFailed() {
        long releaseId = 1003L;
        long stmtId = 2005L;
        long jobId = 3003L;
        long approvalId = 4003L;
        String bizId = "biz-4003";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // No next pending
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        // All terminal: this FAILED + another in different DB SUCCESS
        DmProdReleaseStmtDO failedStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "FAILED");
        DmProdReleaseStmtDO successStmt = buildStmt(2006L, releaseId, 11L, "other_db", 1, "SUCCESS");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(failedStmt, successStmt));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn(bizId);
        when(approvalMapper.queryById(approvalId)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, false, "exec error");

        // Verify transit to PARTIAL_FAILED
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
        // Verify approval failed
        verify(approvalStateService).failExecution(eq(bizId), anyString());
    }

    // ==================== Hash drift in chained execution ====================

    @Test
    public void handleReleaseJobCompletion_chainedHashDrift_marksFailedAndPartial() {
        long releaseId = 1004L;
        long stmtId = 2007L;
        long nextId = 2008L;
        long jobId = 3004L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4004L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // Next pending stmt with WRONG hash (drift)
        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        next.setHash("WRONG_HASH");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);

        // After drift marks next FAILED, all terminal: stmt SUCCESS + next FAILED
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        DmProdReleaseStmtDO failedNext = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt, failedNext));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-4004");
        when(approvalMapper.queryById(4004L)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Verify next stmt marked FAILED (hash drift)
        verify(stmtMapper).updateExecStatus(eq(nextId), eq("FAILED"), contains("Hash drift"));
        // Verify transit to PARTIAL_FAILED
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
    }

    // ==================== ADR-013 M3: plan drift in chained execution (design D7) ====================

    /**
     * The chain-advance dispatch point carries the same frozen-plan gate (three-point
     * consistency; order hash → PLAN → precheck → diff): a successor whose plan_hash pin no
     * longer matches its manifest (here: pinned over rows, manifest emptied) is FAILED with
     * RELEASE_PLAN_DRIFT, the chain stops (PARTIAL_FAILED), and the C4 precheck is never
     * reached (A7 order pin). The drift is NEVER overridable — no override surface consulted.
     */
    @Test
    public void handleReleaseJobCompletion_chainedPlanDrift_marksFailedStopsChain() {
        long releaseId = 1006L;
        long stmtId = 2010L;
        long nextId = 2011L;
        long jobId = 3008L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4006L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // Successor with a plan_hash pin over a manifest that no longer exists (the setUp's
        // default empty-manifest stub is the tamper arm "plan_hash set + manifest empty")
        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        next.setPlanHash("pinned-over-a-manifest-that-was-emptied-000000000000000000");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);

        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        DmProdReleaseStmtDO failedNext = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt, failedNext));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-4006");
        when(approvalMapper.queryById(4006L)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        verify(stmtMapper).updateExecStatus(eq(nextId), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
        // A7 order pin: the plan gate denied BEFORE the C4 schema gates ran for the successor
        verify(releaseSchemaPrecheckService, never()).precheck(any());
        // NEVER overridable: the C4 schema-gate override surface is not consulted
        verify(schemaGateOverrideService, never()).findAndConsume(anyLong(), anyLong(), anyString(), any());
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
    }

    /**
     * C8 M5.2 (O-C7-5 residual face — the console passPlanGate twin's REVISED null-plan
     * semantics): a successor with plan_hash NULL but a NON-EMPTY manifest (the pin was
     * lost/dirty-written — unreachable via any writer, accidental damage is the threat model)
     * is FAILED with RELEASE_PLAN_DRIFT and the chain stops. The genuine legacy shape (null pin
     * + the setUp's default EMPTY manifest) keeps passing byte-identical — pinned by every
     * pre-C8 null-plan test in this class.
     */
    @Test
    public void handleReleaseJobCompletion_chainedNullPlanWithManifest_marksFailedStopsChain() {
        long releaseId = 1007L;
        long stmtId = 2020L;
        long nextId = 2021L;
        long jobId = 3009L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4007L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // successor: plan_hash NULL + a manifest row exists → drift (the M5.2 arm)
        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);
        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO orphan
            = new com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO();
        orphan.setReleaseStmtId(nextId);
        orphan.setSegIdx(1);
        orphan.setType("GHOST");
        orphan.setTableName("t_big");
        when(prodReleaseDal.segmentMapper().queryByReleaseStmtId(nextId)).thenReturn(List.of(orphan));

        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        DmProdReleaseStmtDO failedNext = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt, failedNext));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-4007");
        when(approvalMapper.queryById(4007L)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        verify(stmtMapper).updateExecStatus(eq(nextId), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
        verify(releaseSchemaPrecheckService, never()).precheck(any());
        verify(schemaGateOverrideService, never()).findAndConsume(anyLong(), anyLong(), anyString(), any());
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
    }

    // ==================== Guard: deny when release not EXECUTING ====================

    @Test
    public void handleReleaseJobCompletion_notReleaseJob_returnsEarly() {
        long jobId = 3005L;
        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getDependOnReleaseStmtId()).thenReturn(null);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Verify no stmt updates
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
    }

    // ==================== Race fix: lock ordering + sweep recovery ====================

    @Test
    public void handleReleaseJobCompletion_locksReleaseBeforeStmtWrite() {
        long releaseId = 1005L;
        long stmtId = 2009L;
        long jobId = 3006L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(stmt));

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // The release row lock MUST serialize callbacks before any stmt status write
        org.mockito.InOrder inOrder = inOrder(releaseMapper, stmtMapper);
        inOrder.verify(releaseMapper).selectByIdForUpdate(releaseId);
        inOrder.verify(stmtMapper).updateExecStatus(eq(stmtId), eq("SUCCESS"), isNull());
        // Aggregation reads through the locking query (bypasses the RR snapshot)
        verify(stmtMapper).queryByReleaseIdForUpdate(releaseId);
    }

    // Empty stmt list must NOT trigger a vacuous all-terminal aggregation
    // (Stream.allMatch on an empty stream returns true, which would wrongly
    // transit EXECUTING -> DONE for a release whose stmts are inconsistent/absent).
    @Test
    public void handleReleaseJobCompletion_emptyStmtList_skipsAggregation() {
        long releaseId = 1010L;
        long stmtId = 2016L;
        long jobId = 3007L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        // No next pending + empty aggregation result
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of());

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        verify(releaseStateMachine, never()).transit(anyLong(), anySet(), any(ProdReleaseStatus.class));
        verify(approvalStateService, never()).completeExecution(anyString());
    }

    @Test
    public void recoverReleaseCompletionIfDue_allSuccess_aggregatesToDone() {
        long releaseId = 1006L;
        long approvalId = 4006L;
        String bizId = "biz-4006";

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(
            buildStmt(2010L, releaseId, 10L, "prod_db", 1, "SUCCESS"),
            buildStmt(2011L, releaseId, 11L, "other_db", 1, "SUCCESS")));
        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn(bizId);
        when(approvalMapper.queryById(approvalId)).thenReturn(approval);

        autoExecService.recoverReleaseCompletionIfDue(releaseId);

        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.DONE));
        verify(approvalStateService).completeExecution(bizId);
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_DONE".equals(e.getEventType())
                && "SYSTEM".equals(e.getOperatorUid())));
    }

    @Test
    public void recoverReleaseCompletionIfDue_anyFailed_aggregatesToPartialFailed() {
        long releaseId = 1007L;
        long approvalId = 4007L;
        String bizId = "biz-4007";

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(
            buildStmt(2012L, releaseId, 10L, "prod_db", 1, "SUCCESS"),
            buildStmt(2013L, releaseId, 11L, "other_db", 1, "FAILED")));
        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn(bizId);
        when(approvalMapper.queryById(approvalId)).thenReturn(approval);

        autoExecService.recoverReleaseCompletionIfDue(releaseId);

        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
        verify(approvalStateService).failExecution(eq(bizId), anyString());
    }

    @Test
    public void recoverReleaseCompletionIfDue_releaseNotExecuting_noOp() {
        long releaseId = 1008L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.DONE);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        autoExecService.recoverReleaseCompletionIfDue(releaseId);

        verify(releaseStateMachine, never()).transit(anyLong(), anySet(), any(ProdReleaseStatus.class));
        verify(stmtMapper, never()).queryByReleaseIdForUpdate(anyLong());
    }

    @Test
    public void recoverReleaseCompletionIfDue_stmtsStillRunning_noOp() {
        long releaseId = 1009L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(
            buildStmt(2014L, releaseId, 10L, "prod_db", 1, "SUCCESS"),
            buildStmt(2015L, releaseId, 11L, "other_db", 1, "EXECUTING")));

        autoExecService.recoverReleaseCompletionIfDue(releaseId);

        verify(releaseStateMachine, never()).transit(anyLong(), anySet(), any(ProdReleaseStatus.class));
        verify(approvalStateService, never()).completeExecution(anyString());
    }

    // ==================== VIA_RELEASE writeback on release DONE ====================

    @Test
    public void aggregateReleaseCompletion_allSuccess_writeBackViaReleaseTicket() {
        long releaseId = 1030L;
        long stmtId = 2030L;
        long jobId = 3030L;
        long sourceTicketId = 5000L;
        long approvalId = 4030L;
        String bizId = "biz-4030";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        stmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // No next pending (single stmt)
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        // All terminal: SUCCESS
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        successStmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt));
        // writeBackViaReleaseSourceTickets uses queryByReleaseId (not ForUpdate)
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(successStmt));

        // Source ticket: VIA_RELEASE PROD_DML in WAIT_RELEASE
        DmApprovalDO sourceTicket = new DmApprovalDO();
        sourceTicket.setId(sourceTicketId);
        sourceTicket.setBizId("biz-src-5000");
        sourceTicket.setTicketStatus(ApprovalStatus.WAIT_RELEASE);
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType("PROD_DML");
        mo.setApprovalMode("VIA_RELEASE");
        sourceTicket.setTicketInfo(JsonUtils.toJson(mo));

        // Release approval ticket
        DmApprovalDO releaseApproval = new DmApprovalDO();
        releaseApproval.setId(approvalId);
        releaseApproval.setBizId(bizId);
        releaseApproval.setTicketStatus(ApprovalStatus.WAIT_EXEC);

        when(approvalMapper.queryById(approvalId)).thenReturn(releaseApproval);
        when(approvalMapper.queryById(sourceTicketId)).thenReturn(sourceTicket);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Verify source ticket written back to FINISHED
        verify(approvalStateService).updateApprovalStatus(eq(sourceTicketId),
            eq(ApprovalStatus.FINISHED), anyString());
        // Verify TICKET_VIA_RELEASE_DONE event written (SYSTEM operator)
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "TICKET_VIA_RELEASE_DONE".equals(e.getEventType())
                && "SYSTEM".equals(e.getOperatorUid())
                && e.getTicketId() == sourceTicketId));
    }

    @Test
    public void aggregateReleaseCompletion_allSuccess_writeBackDirectProdDmlTicket() {
        long releaseId = 1032L;
        long stmtId = 2032L;
        long jobId = 3032L;
        long sourceTicketId = 5002L;
        long approvalId = 4032L;
        String bizId = "biz-4032";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        stmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        successStmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt));
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(successStmt));

        // DIRECT-mode PROD_DML source ticket: its single-ticket release was auto-created at submit.
        DmApprovalDO sourceTicket = new DmApprovalDO();
        sourceTicket.setId(sourceTicketId);
        sourceTicket.setBizId("biz-src-5002");
        sourceTicket.setTicketStatus(ApprovalStatus.WAIT_RELEASE);
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType("PROD_DML");
        mo.setApprovalMode("DIRECT");
        sourceTicket.setTicketInfo(JsonUtils.toJson(mo));

        DmApprovalDO releaseApproval = new DmApprovalDO();
        releaseApproval.setId(approvalId);
        releaseApproval.setBizId(bizId);
        releaseApproval.setTicketStatus(ApprovalStatus.WAIT_EXEC);

        when(approvalMapper.queryById(approvalId)).thenReturn(releaseApproval);
        when(approvalMapper.queryById(sourceTicketId)).thenReturn(sourceTicket);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        verify(approvalStateService).updateApprovalStatus(eq(sourceTicketId),
            eq(ApprovalStatus.FINISHED), anyString());
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "TICKET_VIA_RELEASE_DONE".equals(e.getEventType())
                && e.getTicketId() == sourceTicketId));
    }

    @Test
    public void aggregateReleaseCompletion_allSuccess_preDdlSource_zeroWriteBack() {
        long releaseId = 1031L;
        long stmtId = 2031L;
        long jobId = 3031L;
        long sourceTicketId = 5001L;
        long approvalId = 4031L;
        String bizId = "biz-4031";

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        stmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(approvalId);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(null);

        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        successStmt.setSourceTicketId(sourceTicketId);
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt));
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(successStmt));

        // Source ticket: PRE_DDL FINISHED (already completed — not eligible for writeback)
        DmApprovalDO sourceTicket = new DmApprovalDO();
        sourceTicket.setId(sourceTicketId);
        sourceTicket.setBizId("biz-src-5001");
        sourceTicket.setTicketStatus(ApprovalStatus.FINISHED);
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType("PRE_DDL");
        sourceTicket.setTicketInfo(JsonUtils.toJson(mo));

        DmApprovalDO releaseApproval = new DmApprovalDO();
        releaseApproval.setId(approvalId);
        releaseApproval.setBizId(bizId);
        releaseApproval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        when(approvalMapper.queryById(approvalId)).thenReturn(releaseApproval);
        when(approvalMapper.queryById(sourceTicketId)).thenReturn(sourceTicket);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // PRE_DDL source: zero writeback — no updateApprovalStatus to FINISHED for the source ticket
        verify(approvalStateService, never()).updateApprovalStatus(eq(sourceTicketId),
            eq(ApprovalStatus.FINISHED), anyString());
    }

    // ==================== Chain precheck wiring ====================

    @Test
    public void handleReleaseJobCompletion_chainedPrecheckBlock_marksFailedStopsChain() {
        long releaseId = 1020L;
        long stmtId = 2020L;
        long nextId = 2021L;
        long jobId = 3020L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4020L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // Next pending stmt with CORRECT hash (passes hash gate, reaches precheck)
        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);

        // Precheck returns BLOCK
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.block(List.of(
                new com.clougence.clouddm.console.web.component.governance.SchemaViolation(
                    1, "ALTER TABLE t ADD COLUMN c", "t", "column c", "column to not exist", "exists"))));

        // After BLOCK marks next FAILED, all terminal: stmt SUCCESS + next FAILED
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        DmProdReleaseStmtDO failedNext = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt, failedNext));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-4020");
        when(approvalMapper.queryById(4020L)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Verify next stmt marked FAILED with precheck detail
        verify(stmtMapper).updateExecStatus(eq(nextId), eq("FAILED"), contains("column"));
        // Verify precheck failed event
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_PRECHECK_FAILED".equals(e.getEventType())));
        // Verify transit to PARTIAL_FAILED
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
        // Verify no createReleaseStmtJob called (chain stopped)
        // Note: createReleaseStmtJob is on the same service instance, but it requires heavy
        // dependencies (dsDal, configService, analysisService) that aren't mocked here.
        // The BLOCK return before reaching it is verified by the PARTIAL_FAILED transit.
    }

    /**
     * ADR-011 pin flip (was chainedPrecheckWarnSkip_writesEvent): the chain-advance gate is now
     * fail-closed — an UNVERIFIABLE conclusion (the engine's replacement for the former
     * WARN_SKIP infra-failure outcomes) DENIES: next stmt FAILED + dedicated
     * RELEASE_SCHEMA_GATE_UNVERIFIABLE event ("unverifiable" ≠ "violation") + chain stopped +
     * release PARTIAL_FAILED immediately (gate-point semantics preserved).
     */
    @Test
    public void handleReleaseJobCompletion_chainedPrecheckUnverifiable_marksFailedStopsChain() {
        long releaseId = 1021L;
        long stmtId = 2022L;
        long nextId = 2023L;
        long jobId = 3021L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setApprovalId(4021L);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        // Next pending stmt with CORRECT hash
        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);

        // Precheck returns UNVERIFIABLE (ADR-011: former WARN_SKIP infra outcomes)
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.unverifiable("worker unreachable"));

        // After denial marks next FAILED, all terminal: stmt SUCCESS + next FAILED
        DmProdReleaseStmtDO successStmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "SUCCESS");
        DmProdReleaseStmtDO failedNext = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(releaseId)).thenReturn(List.of(successStmt, failedNext));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-4021");
        when(approvalMapper.queryById(4021L)).thenReturn(approval);

        autoExecService.handleReleaseJobCompletion(jobId, true, null);

        // Denial: FAILED with the UNVERIFIABLE detail wording (not the legacy "skipped:" text)
        verify(stmtMapper).updateExecStatus(eq(nextId), eq("FAILED"), contains("Cannot verify"));
        // Dedicated UNVERIFIABLE event (NOT PRECHECK_FAILED — remediation owners differ)
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_UNVERIFIABLE".equals(e.getEventType())
                && e.getEventData() != null && e.getEventData().contains("PRECHECK")));
        // Chain stopped → release PARTIAL_FAILED immediately
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
    }

    /**
     * ADR-011 chain-advance override consumption: a consumable grant downgrades the denial to a
     * pass — GATE_OVERRIDE event (grantor trail in eventData) and the chain proceeds to job
     * creation (which throws here on unmocked heavy deps — the event is already written by then,
     * mirroring the pre-flip warnSkip test technique).
     */
    @Test
    public void handleReleaseJobCompletion_chainedUnverifiable_withOverride_proceeds() {
        long releaseId = 1022L;
        long stmtId = 2024L;
        long nextId = 2025L;
        long jobId = 3022L;

        DmExecAutoJobDO job = mock(DmExecAutoJobDO.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getDependOnReleaseStmtId()).thenReturn(stmtId);
        when(job.getUid()).thenReturn(UID);
        when(autoJobMapper.queryById(jobId)).thenReturn(job);

        DmProdReleaseStmtDO stmt = buildStmt(stmtId, releaseId, 10L, "prod_db", 1, "EXECUTING");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);

        DmProdReleaseStmtDO next = buildStmt(nextId, releaseId, 10L, "prod_db", 2, "PENDING");
        when(stmtMapper.nextPendingStmt(releaseId, 10L, "prod_db", 1)).thenReturn(next);

        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.unverifiable("worker unreachable"));

        // Consumable override exists for the PRECHECK gate
        com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override
            = new com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO();
        override.setId(77L);
        override.setReleaseId(releaseId);
        override.setGateType("PRECHECK");
        override.setOperatorUid("dba-001");
        override.setReason("infra window approved by ops");
        override.setExpireAt(new java.util.Date(System.currentTimeMillis() + 3600_000L));
        when(schemaGateOverrideService.findAndConsume(eq(releaseId), eq(nextId), eq("PRECHECK"), any()))
            .thenReturn(override);

        try {
            autoExecService.handleReleaseJobCompletion(jobId, true, null);
        } catch (Exception e) {
            // Expected: createReleaseStmtJob fails on unmocked heavy deps AFTER the gate passed
        }

        // Override event with the grantor trail; denial event NOT written; stmt NOT failed
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_OVERRIDE".equals(e.getEventType())
                && e.getEventData() != null && e.getEventData().contains("dba-001")
                && e.getEventData().contains("infra window approved by ops")));
        verify(eventMapper, never()).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_UNVERIFIABLE".equals(e.getEventType())));
        verify(stmtMapper, never()).updateExecStatus(eq(nextId), eq("FAILED"), any());
    }

    @Test
    public void releaseWorkerStartUpdatesLinkedApprovalExecutionActivities() {
        var job = new DmExecAutoJobDO(); job.setId(301L); job.setDependOnReleaseStmtId(201L);
        when(autoJobMapper.queryById(301L)).thenReturn(job);
        when(stmtMapper.queryById(201L)).thenReturn(buildStmt(201L, 101L, 10L, "prod_db", 1, "EXECUTING"));
        var release = buildRelease(101L, ProdReleaseStatus.EXECUTING); release.setApprovalId(401L);
        when(releaseMapper.queryById(101L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setBizId("release-approval");
        when(approvalMapper.queryById(401L)).thenReturn(approval);
        autoExecService.markJobExecutionRunning(301L);
        verify(approvalStateService).markExecutionRunningActivities("release-approval");
        verify(approvalStateService, never()).updateApprovalStatus(anyLong(), any(), any());
    }

    @Test
    public void retryFailedLegacyJobReusesTasksAndNeverRebuildsSql() {
        var stmt = buildStmt(201L, 101L, 10L, "prod_db", 1, "PENDING");
        var job = new DmExecAutoJobDO();
        job.setId(301L); job.setBizId("old-job");
        job.setStatus(com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.FAILED);
        when(autoJobMapper.queryByDependOnReleaseStmtId(201L)).thenReturn(job);
        when(autoJobMapper.queryByIdForUpdate(301L)).thenReturn(job);
        when(autoJobMapper.retryJob(301L)).thenReturn(1);
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper.class);
        when(execDal.autoTaskMapper()).thenReturn(tasks);

        assertTrue(autoExecService.resumePausedReleaseStmt(stmt, UID));
        verify(autoJobMapper).retryJob(301L);
        verify(tasks).retryTask(301L);
        verify(stmtMapper).updateExecStatus(201L, "EXECUTING", null);
    }

    @Test
    public void retrySegmentJobRequiresTheSameExecutingSegment() {
        var stmt = buildStmt(201L, 101L, 10L, "prod_db", 1, "PENDING");
        var job = new DmExecAutoJobDO(); job.setId(301L);
        job.setStatus(com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.FAILED);
        var config = new com.clougence.clouddm.platform.dal.model.execution.RsExecAutoJobConfigObj();
        config.setSegmentIdx(2); job.setConfig(config);
        var segment = new com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO();
        segment.setSegIdx(3); segment.setStatus("PENDING");
        when(prodReleaseDal.segmentMapper().queryByReleaseStmtId(201L)).thenReturn(List.of(segment));
        when(autoJobMapper.queryByDependOnReleaseStmtId(201L)).thenReturn(job);
        when(autoJobMapper.queryByIdForUpdate(301L)).thenReturn(job);
        assertFalse(autoExecService.resumePausedReleaseStmt(stmt, UID));
        segment.setSegIdx(2); segment.setStatus("EXECUTING");
        when(autoJobMapper.retryJob(301L)).thenReturn(1);
        when(execDal.autoTaskMapper()).thenReturn(mock(com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper.class));
        assertTrue(autoExecService.resumePausedReleaseStmt(stmt, UID));
    }

    @Test
    public void perTicketCompletionStopsAtTicketBoundaryAndPausesOnlyAfterAllItsDatabases() {
        var release = buildRelease(1000L, ProdReleaseStatus.EXECUTING); release.setApprovalId(4000L);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[100,101]"); release.setActiveTicketId(100L);
        var done = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "SUCCESS"); done.setSourceTicketId(100L);
        var running = buildStmt(2001L, 1000L, 10L, "other_db", 1, "EXECUTING"); running.setSourceTicketId(100L);
        var later = buildStmt(2002L, 1000L, 10L, "prod_db", 2, "PENDING"); later.setSourceTicketId(101L);
        when(stmtMapper.nextPendingStmt(1000L, 10L, "prod_db", 1)).thenReturn(later);
        when(stmtMapper.queryByReleaseIdForUpdate(1000L)).thenReturn(List.of(done, running, later));
        autoExecService.advanceReleaseChainUnderLock(release, done, true, UID);
        verifyNoInteractions(releaseStateMachine);
        verify(autoJobMapper, never()).insert(any(DmExecAutoJobDO.class));
        running.setExecStatus("SUCCESS");
        when(releaseStateMachine.transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PAUSED)).thenReturn(true);
        autoExecService.advanceReleaseChainUnderLock(release, running, true, UID);
        verify(releaseStateMachine).transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PAUSED);
        verify(approvalStateService).updateApprovalStatus(4000L,
            com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus.EXEC_PAUSE, null);
        verify(autoJobMapper, never()).insert(any(DmExecAutoJobDO.class));
    }

    @Test
    public void perTicketSweepCannotStartTheNextTicketWithoutAnotherExecuteRequest() {
        var release = buildRelease(1000L, ProdReleaseStatus.EXECUTING);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[100,101]"); release.setActiveTicketId(100L);
        var done = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "SUCCESS"); done.setSourceTicketId(100L);
        var later = buildStmt(2001L, 1000L, 10L, "other_db", 1, "PENDING"); later.setSourceTicketId(101L);
        when(releaseMapper.selectByIdForUpdate(1000L)).thenReturn(release);
        when(stmtMapper.queryByReleaseIdForUpdate(1000L)).thenReturn(List.of(done, later));
        when(releaseStateMachine.transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PAUSED)).thenReturn(true);
        autoExecService.recoverReleaseCompletionIfDue(1000L);
        verify(releaseStateMachine).transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PAUSED);
        verifyNoInteractions(releaseSchemaPrecheckService);
        verify(autoJobMapper, never()).insert(any(DmExecAutoJobDO.class));
        release.setStatus("PAUSED");
        autoExecService.recoverReleaseCompletionIfDue(1000L);
        verify(releaseMapper, times(2)).selectByIdForUpdate(1000L);
        verify(stmtMapper, times(2)).queryByReleaseIdForUpdate(1000L);
    }

    @Test
    public void perTicketFinalSuccessCompletesInsteadOfPausingAndFailureStaysRetryable() {
        var release = buildRelease(1000L, ProdReleaseStatus.EXECUTING);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[100,101]"); release.setActiveTicketId(101L);
        var done = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "SUCCESS"); done.setSourceTicketId(100L);
        var last = buildStmt(2001L, 1000L, 10L, "prod_db", 2, "SUCCESS"); last.setSourceTicketId(101L);
        when(stmtMapper.queryByReleaseIdForUpdate(1000L)).thenReturn(List.of(done, last));
        autoExecService.advanceReleaseChainUnderLock(release, last, true, UID);
        verify(releaseStateMachine).transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE);
        last.setExecStatus("FAILED");
        autoExecService.advanceReleaseChainUnderLock(release, last, false, UID);
        verify(releaseStateMachine).transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PARTIAL_FAILED);
        verify(releaseStateMachine, never()).transit(anyLong(), anySet(), eq(ProdReleaseStatus.PAUSED));
    }

    @Test
    public void perTicketStillAdvancesSuccessorsInsideCurrentTicket() {
        var release = buildRelease(1000L, ProdReleaseStatus.EXECUTING);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setActiveTicketId(100L);
        var done = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "SUCCESS"); done.setSourceTicketId(100L);
        var next = buildStmt(2001L, 1000L, 10L, "prod_db", 2, "PENDING"); next.setSourceTicketId(100L);
        next.setHash("drifted");
        when(stmtMapper.nextPendingStmt(1000L, 10L, "prod_db", 1)).thenReturn(next);
        var failed = buildStmt(2001L, 1000L, 10L, "prod_db", 2, "FAILED"); failed.setSourceTicketId(100L);
        when(stmtMapper.queryByReleaseIdForUpdate(1000L)).thenReturn(List.of(done, failed));
        autoExecService.advanceReleaseChainUnderLock(release, done, true, UID);
        verify(stmtMapper).updateExecStatus(eq(2001L), eq("FAILED"), contains("Hash drift"));
        verify(releaseStateMachine).transit(1000L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PARTIAL_FAILED);
    }

    @Test
    public void perTicketDuplicateCallbackAfterPauseCannotAdvanceOrOverwriteStatements() {
        var release = buildRelease(1000L, ProdReleaseStatus.PAUSED);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setActiveTicketId(100L);
        var done = buildStmt(2000L, 1000L, 10L, "prod_db", 1, "SUCCESS"); done.setSourceTicketId(100L);
        var job = mock(DmExecAutoJobDO.class); when(job.getDependOnReleaseStmtId()).thenReturn(2000L);
        when(autoJobMapper.queryById(3000L)).thenReturn(job);
        when(stmtMapper.queryById(2000L)).thenReturn(done);
        when(releaseMapper.selectByIdForUpdate(1000L)).thenReturn(release);
        autoExecService.handleReleaseJobCompletion(3000L, true, null);
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
        verifyNoInteractions(releaseStateMachine);
    }

    // ==================== helpers ====================

    private DmProdReleaseDO buildRelease(long id, ProdReleaseStatus status) {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setId(id);
        release.setReleaseNo("REL-" + id);
        release.setStatus(status.name());
        release.setPrimaryUid("puid-001");
        return release;
    }

    private DmProdReleaseStmtDO buildStmt(long id, long releaseId, long prodDsId, String prodDbName, int seq, String execStatus) {
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(id);
        stmt.setReleaseId(releaseId);
        stmt.setProdDsId(prodDsId);
        stmt.setProdDbName(prodDbName);
        stmt.setSeq(seq);
        String sql = "CREATE TABLE t" + id + "(id int);";
        stmt.setSqlContent(sql);
        stmt.setHash(GovSqlHashUtils.hash(sql));
        stmt.setExecStatus(execStatus);
        return stmt;
    }
}
