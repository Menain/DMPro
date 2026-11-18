package com.clougence.clouddm.console.web.component.execute.unit;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitExecRService;
import com.clougence.clouddm.comm.model.RSocketSendDTO;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.utils.JsonUtils;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.model.fo.govticket.*;
import com.clougence.clouddm.console.web.util.CallUtils;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.execution.*;
import com.clougence.clouddm.platform.dal.model.executionunit.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.*;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;

public class SqlExecutionRecoveryServiceTest {
    private SqlExecutionRecoveryService service;
    private SqlExecutionStateService states;
    private ExecutionDal execution;
    private ProdReleaseDal releases;
    private AutoExecService autoexec;
    private SqlUnitExecRService worker;
    private ProdReleaseStateMachine machine;
    private DmSqlExecutionPlanDO plan;
    private DmExecAutoJobDO job;
    private SqlExecutionViewVO view;
    private DmApprovalDO ticket;
    private TicketDbStmtDal groups;
    private ApprovalStateService approvalStates;

    @Before
    public void setUp() {
        service = new SqlExecutionRecoveryService();
        states = mock(SqlExecutionStateService.class);
        approvalStates = mock(ApprovalStateService.class);
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStates);
        execution = mock(ExecutionDal.class, RETURNS_DEEP_STUBS);
        releases = mock(ProdReleaseDal.class, RETURNS_DEEP_STUBS);
        autoexec = mock(AutoExecService.class);
        worker = mock(SqlUnitExecRService.class);
        machine = mock(ProdReleaseStateMachine.class);
        groups = mock(TicketDbStmtDal.class, RETURNS_DEEP_STUBS);
        ApprovalDal approvals = mock(ApprovalDal.class, RETURNS_DEEP_STUBS);
        ReflectionTestUtils.setField(service, "states", states);
        ReflectionTestUtils.setField(service, "executionDal", execution);
        ReflectionTestUtils.setField(service, "releaseDal", releases);
        ReflectionTestUtils.setField(service, "ticketDal", groups);
        ReflectionTestUtils.setField(service, "approvalDal", approvals);
        ReflectionTestUtils.setField(service, "worker", worker);
        ReflectionTestUtils.setField(service, "autoExecService", autoexec);
        ReflectionTestUtils.setField(service, "releaseStateMachine", machine);
        plan = new DmSqlExecutionPlanDO(); plan.setId(1L); plan.setSourceGroupId(2L); plan.setRevision(3); plan.setStatus("UNKNOWN");
        when(states.getPlan(1L)).thenReturn(plan);
        DmTicketDbStmtDO group = new DmTicketDbStmtDO(); group.setTicketId(4L);
        when(groups.stmtMapper().queryById(2L)).thenReturn(group);
        ticket = new DmApprovalDO(); ticket.setId(4L); ticket.setOwnerUid("owner"); ticket.setPrimaryUid("tenant");
        when(approvals.approvalMapper().queryById(4L)).thenReturn(ticket);
        when(approvals.approvalMapper().selectByIdForUpdate(4L)).thenReturn(ticket);
        job = new DmExecAutoJobDO(); job.setId(5L); job.setWorkerSeqNumber("wsn"); job.setDependOnGroupId(2L);
        when(execution.autoJobMapper().queryById(5L)).thenReturn(job);
        when(execution.autoJobMapper().queryByIdForUpdate(5L)).thenReturn(job);
        when(execution.autoJobMapper().queryByDependOnGroupId(2L)).thenReturn(job);
        DmSqlExecutionAttemptDO attempt = new DmSqlExecutionAttemptDO(); attempt.setAttemptId("attempt"); attempt.setJobId(5L);
        view = new SqlExecutionViewVO(); view.setAttempts(List.of(attempt));
        SqlExecutionUnit unit = new SqlExecutionUnit(); unit.setUnitId("unit");
        SqlExecutionUnitViewVO item = new SqlExecutionUnitViewVO(); item.setUnit(unit); item.setStatus("UNKNOWN");
        view.setUnits(List.of(item));
        when(states.view(any(DmSqlExecutionPlanDO.class))).thenReturn(view);
        when(states.verify(eq(1L), eq(3), eq("unit"), anyString(), anyString(), anyString())).thenReturn(plan);
        when(worker.isUnitJobStopped(any(), eq(5L), eq("attempt"))).thenReturn(true);
    }

    @Test
    public void returnRevisionFencesUnknownWithoutAskingForDatabaseVerification() {
        plan.setActiveAttemptId("attempt");
        try (MockedStatic<CallUtils> calls = sendContext()) {
            service.prepareRevision(plan, "owner", null);
        }
        verify(states).confirmAttemptStopped(5L, "attempt", "owner", "WORKER_FENCE:wsn:RETURN_FOR_REVISION");
        verify(states, never()).verify(anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    public void returnRevisionDoesNotReleaseAnExecutorThatIsStillRunning() {
        plan.setActiveAttemptId("attempt");
        when(worker.isUnitJobStopped(any(), eq(5L), eq("attempt"))).thenReturn(false);
        try (MockedStatic<CallUtils> calls = sendContext()) {
            reject(() -> service.prepareRevision(plan, "owner", "return"));
        }
        verify(states, never()).confirmAttemptStopped(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    public void consoleOwnerOnlyButOpenCommandUsesTenantCredentialAndAuditsCaller() {
        reject(() -> service.verify("tenant", "integration", verifyFO(), false));
        verifyNoInteractions(worker);
        service.verify("tenant", "integration", verifyFO(), true);
        verify(states).verify(1L, 3, "unit", "NOT_APPLIED", "Checked database", "integration");
    }

    @Test
    public void crossTenantOpenCommandIsRejected() {
        reject(() -> service.verify("other", "integration", verifyFO(), true));
        verify(states, never()).verify(anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    public void staleRevisionRejectedBeforeWorkerFence() {
        plan.setActiveAttemptId("attempt");
        SqlExecutionVerifyFO fo = verifyFO(); fo.setExpectedRevision(2);
        reject(() -> service.verify("tenant", "owner", fo, false));
        verifyNoInteractions(worker);
        verify(states, never()).confirmAttemptStopped(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    public void rejectedStopProofNeverReleasesActiveAttempt() {
        plan.setActiveAttemptId("attempt");
        when(worker.isUnitJobStopped(any(), eq(5L), eq("attempt"))).thenReturn(false);
        try (MockedStatic<CallUtils> calls = sendContext()) {
            reject(() -> service.recover("tenant", "owner", recoverFO(), false));
        }
        verify(states, never()).confirmAttemptStopped(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    public void offlineWorkerIsNotAStoppedProof() {
        plan.setActiveAttemptId("attempt");
        try (MockedStatic<CallUtils> calls = mockStatic(CallUtils.class)) {
            calls.when(() -> CallUtils.buildSendDTO("wsn")).thenThrow(new ErrorMessageException("offline"));
            reject(() -> service.recover("tenant", "owner", recoverFO(), false));
        }
        verifyNoInteractions(worker);
        verify(states, never()).confirmAttemptStopped(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    public void positiveFencePreservesUnknownForManualVerification() {
        plan.setActiveAttemptId("attempt");
        try (MockedStatic<CallUtils> calls = sendContext()) {
            assertSame(view, service.recover("tenant", "owner", recoverFO(), false));
        }
        verify(states).markLostAttempt(5L, "Checked worker");
        verify(states).confirmAttemptStopped(5L, "attempt", "owner", "WORKER_FENCE:wsn:Checked worker");
        verify(states, never()).verify(anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString());
        assertEquals("UNKNOWN", plan.getStatus());
    }

    @Test
    public void allAppliedReleaseRevivesPartialFailureBeforeCompletion() {
        plan.setStatus("SUCCESS");
        job.setDependOnReleaseStmtId(6L); job.setDependOnGroupId(null);
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO(); stmt.setId(6L); stmt.setReleaseId(7L);
        when(releases.stmtMapper().queryById(6L)).thenReturn(stmt);
        DmProdReleaseDO release = new DmProdReleaseDO(); release.setId(7L); release.setStatus("PARTIAL_FAILED");
        when(releases.releaseMapper().selectByIdForUpdate(7L)).thenReturn(release);
        when(execution.autoJobMapper().queryByDependOnReleaseStmtId(6L)).thenReturn(job);
        when(machine.transit(7L, ProdReleaseStatus.PARTIAL_FAILED, ProdReleaseStatus.EXECUTING)).thenReturn(true);
        SqlExecutionVerifyFO fo = verifyFO(); fo.setDecision("APPLIED");
        service.verify("tenant", "owner", fo, false);
        org.mockito.InOrder order = inOrder(machine, autoexec);
        order.verify(machine).transit(7L, ProdReleaseStatus.PARTIAL_FAILED, ProdReleaseStatus.EXECUTING);
        order.verify(autoexec).handleReleaseJobCompletion(5L, true, "Checked database");
    }

    @Test
    public void partialVerificationDoesNotCompleteOrRetry() {
        SqlExecutionVerifyFO fo = verifyFO(); fo.setDecision("PARTIAL");
        service.verify("tenant", "owner", fo, false);
        verifyNoInteractions(autoexec);
    }

    @Test
    public void oldDisposedJobCannotCompleteCurrentGroup() {
        plan.setStatus("SUCCESS");
        DmExecAutoJobDO replacement = new DmExecAutoJobDO(); replacement.setId(99L);
        when(execution.autoJobMapper().queryByDependOnGroupId(2L)).thenReturn(replacement);
        reject(() -> service.verify("tenant", "owner", verifyFO(), false));
        verifyNoInteractions(autoexec);
    }

    @Test
    public void unknownUnitVerificationFencesBeforeRecordingDecision() {
        plan.setActiveAttemptId("attempt");
        try (MockedStatic<CallUtils> calls = sendContext()) {
            service.verify("tenant", "integration", verifyFO(), true);
        }
        org.mockito.InOrder order = inOrder(worker, states);
        order.verify(worker).isUnitJobStopped(any(), eq(5L), eq("attempt"));
        order.verify(states).confirmAttemptStopped(eq(5L), eq("attempt"), eq("integration"), anyString());
        order.verify(states).verify(1L, 3, "unit", "NOT_APPLIED", "Checked database", "integration");
    }

    @Test
    public void recoverAfterFencedWaitWithNoStartedUnitEnablesOrdinaryFailurePath() {
        plan.setActiveAttemptId("attempt");
        when(states.confirmAttemptStopped(eq(5L), eq("attempt"), anyString(), anyString())).thenAnswer(call -> {
            plan.setActiveAttemptId(null); plan.setStatus("FAILED"); return plan;
        });
        when(execution.autoJobMapper().markJobFailedIfActive(5L)).thenReturn(1);
        try (MockedStatic<CallUtils> calls = sendContext()) {
            service.recover("tenant", "owner", recoverFO(), false);
        }
        verify(autoexec).handleV2JobCompletion(5L, false, "Checked worker");
        assertEquals("FAILED", plan.getStatus());
        verify(states, never()).verify(anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    public void applicantRetriesUnchangedPreDdlWithoutProcessingPermission() {
        var input = preRetry();
        try (var ids = mockStatic(com.clougence.clouddm.console.web.util.DmTeamUtils.class)) {
            ids.when(com.clougence.clouddm.console.web.util.DmTeamUtils::nextExecJobBizId).thenReturn("retry-job");
            service.retryPre("tenant", "owner", input);
        }
        verify(autoexec).createGroupJob(eq(groups.stmtMapper().queryById(2L)), anyString(), eq(false), any(), anyString(), eq("owner"));
        verify(autoexec).startJob(anyString(), eq("owner"));
        verify(approvalStates).updateApprovalStatus(4L, ApprovalStatus.RUNNING, null);
        assertEquals("CREATE TABLE t(id int);", plan.getFullSql());
    }

    @Test
    public void applicantContinuesTheUnexecutedSuffixAfterVerifyingTheFailedUnitAsApplied() {
        var input = preRetry();
        // Confirming the failed unit as applied locks it as SKIPPED_VERIFIED, so the resume boundary
        // becomes the untouched unit behind it — which has never run and is therefore still PENDING.
        view.getUnits().get(0).setStatus("SKIPPED_VERIFIED");
        SqlExecutionUnit pending = new SqlExecutionUnit(); pending.setUnitId("next");
        SqlExecutionUnitViewVO next = new SqlExecutionUnitViewVO(); next.setUnit(pending); next.setStatus("PENDING");
        view.setUnits(List.of(view.getUnits().get(0), next));
        input.setUnitId("next");
        try (var ids = mockStatic(com.clougence.clouddm.console.web.util.DmTeamUtils.class)) {
            ids.when(com.clougence.clouddm.console.web.util.DmTeamUtils::nextExecJobBizId).thenReturn("continue-job");
            service.retryPre("tenant", "owner", input);
        }
        verify(autoexec).startJob(anyString(), eq("owner"));
        verify(approvalStates).updateApprovalStatus(4L, ApprovalStatus.RUNNING, null);
    }

    @Test
    public void continueRejectsASuffixUnitBehindAnUnresolvedUnit() {
        var input = preRetry();
        SqlExecutionUnit pending = new SqlExecutionUnit(); pending.setUnitId("next");
        SqlExecutionUnitViewVO next = new SqlExecutionUnitViewVO(); next.setUnit(pending); next.setStatus("PENDING");
        view.setUnits(List.of(view.getUnits().get(0), next));
        // The failure is still the boundary, so continuing from the unit behind it is not allowed.
        input.setUnitId("next");
        reject(() -> service.retryPre("tenant", "owner", input));
        verifyNoInteractions(autoexec, approvalStates);
    }

    @Test
    public void retryRejectsStaleUnitOtherOwnerUnknownAndActiveAttempt() {
        var input = preRetry();
        reject(() -> service.retryPre("tenant", "other", input));
        reject(() -> service.retryPre("other", "owner", input));
        input.setExpectedRevision(2);
        reject(() -> service.retryPre("tenant", "owner", input));
        input.setExpectedRevision(3); input.setUnitId("old-unit");
        reject(() -> service.retryPre("tenant", "owner", input));
        input.setUnitId("unit"); plan.setActiveAttemptId("attempt");
        reject(() -> service.retryPre("tenant", "owner", input));
        plan.setActiveAttemptId(null); view.getUnits().get(0).setStatus("UNKNOWN");
        reject(() -> service.retryPre("tenant", "owner", input));
        verifyNoInteractions(autoexec, approvalStates);
    }

    @Test
    public void retryRejectsReturnedTicketProductionAndRunningJob() {
        var input = preRetry();
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        reject(() -> service.retryPre("tenant", "owner", input));
        ticket.setTicketStatus(ApprovalStatus.EXEC_FAIL); plan.setExecutionScope("PROD");
        reject(() -> service.retryPre("tenant", "owner", input));
        plan.setExecutionScope("PRE"); job.setStatus(AutoExecJobStatus.WAIT_EXEC);
        reject(() -> service.retryPre("tenant", "owner", input));
        verifyNoInteractions(autoexec, approvalStates);
    }

    private SqlExecutionRetryFO preRetry() {
        var group = groups.stmtMapper().queryById(2L);
        group.setId(2L); group.setExecStatus("FAILED"); group.setExecutionModelVersion(2);
        group.setSqlContent("CREATE TABLE t(id int);");
        plan.setExecutionScope("PRE"); plan.setStatus("FAILED");
        plan.setFullSql(group.getSqlContent()); plan.setSqlHash(GovSqlHashUtils.hash(group.getSqlContent()));
        ticket.setTicketStatus(ApprovalStatus.EXEC_FAIL); ticket.setBizId("ticket");
        var info = new ApprovalMO(); info.setTicketType("PRE_DDL"); ticket.setTicketInfo(JsonUtils.toJson(info));
        view.getUnits().get(0).setStatus("FAILED"); job.setStatus(AutoExecJobStatus.FAILED);
        var input = new SqlExecutionRetryFO(); input.setPlanId(1L); input.setExpectedRevision(3); input.setUnitId("unit");
        return input;
    }

    private MockedStatic<CallUtils> sendContext() {
        MockedStatic<CallUtils> calls = mockStatic(CallUtils.class);
        calls.when(() -> CallUtils.buildSendDTO("wsn")).thenReturn(new RSocketSendDTO());
        return calls;
    }

    private SqlExecutionVerifyFO verifyFO() {
        SqlExecutionVerifyFO fo = new SqlExecutionVerifyFO(); fo.setPlanId(1L); fo.setExpectedRevision(3); fo.setUnitId("unit");
        fo.setDecision("NOT_APPLIED"); fo.setReason("Checked database"); return fo;
    }

    private SqlExecutionRecoverFO recoverFO() {
        SqlExecutionRecoverFO fo = new SqlExecutionRecoverFO(); fo.setPlanId(1L); fo.setExpectedRevision(3); fo.setReason("Checked worker"); return fo;
    }

    private void reject(Runnable action) {
        try { action.run(); fail("Expected state/permission rejection"); } catch (ErrorMessageException expected) { }
    }
}
