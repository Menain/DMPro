package com.clougence.clouddm.console.web.provider;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.sidecar.autoexec.AutoExecMessageDTO;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ObjectCacheDao;
import com.clougence.clouddm.platform.dal.access.entry.UserCacheEntry;
import com.clougence.clouddm.platform.dal.access.entry.WorkerCacheEntry;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper;
import com.clougence.clouddm.platform.dal.model.execution.*;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;

public class SqlUnitResultRServiceProviderTest {
    private SqlUnitResultRServiceProvider provider;
    private SqlExecutionStateService states;
    private DmExecAutoJobMapper jobs;
    private ExecutionDal execution;
    private AutoExecService autoexec;
    private ObjectCacheDao cache;
    private WorkerIdentity worker;
    private DmExecAutoJobDO job;

    @Before
    public void setUp() {
        provider = new SqlUnitResultRServiceProvider();
        states = mock(SqlExecutionStateService.class);
        execution = mock(ExecutionDal.class);
        jobs = mock(DmExecAutoJobMapper.class);
        autoexec = mock(AutoExecService.class);
        cache = mock(ObjectCacheDao.class);
        when(execution.autoJobMapper()).thenReturn(jobs);
        ReflectionTestUtils.setField(provider, "states", states);
        ReflectionTestUtils.setField(provider, "executionDal", execution);
        ReflectionTestUtils.setField(provider, "autoExecService", autoexec);
        ReflectionTestUtils.setField(provider, "cacheDao", cache);
        worker = new WorkerIdentity(); worker.setWorkerSeqNumber("wsn"); worker.setAccessKey("ak");
        WorkerCacheEntry entry = new WorkerCacheEntry(); entry.setOwnerUid("owner");
        UserCacheEntry user = new UserCacheEntry(); user.setUid("owner");
        when(cache.queryByWsn("wsn")).thenReturn(entry);
        when(cache.queryByAk("ak")).thenReturn(user);
        var tickets = mock(com.clougence.clouddm.platform.dal.access.TicketDbStmtDal.class, RETURNS_DEEP_STUBS);
        var approvals = mock(com.clougence.clouddm.platform.dal.access.ApprovalDal.class, RETURNS_DEEP_STUBS);
        var releases = mock(com.clougence.clouddm.platform.dal.access.ProdReleaseDal.class, RETURNS_DEEP_STUBS);
        var group = new com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO();
        group.setTicketId(4L);
        when(tickets.stmtMapper().queryById(2L)).thenReturn(group);
        when(approvals.approvalMapper().selectByIdForUpdate(4L)).thenReturn(new com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO());
        ReflectionTestUtils.setField(provider, "ticketDal", tickets);
        ReflectionTestUtils.setField(provider, "approvalDal", approvals);
        ReflectionTestUtils.setField(provider, "releaseDal", releases);
        job = new DmExecAutoJobDO(); job.setDependOnGroupId(2L); job.setId(5L); job.setWorkerSeqNumber("wsn"); job.setStatus(AutoExecJobStatus.WAIT_EXEC);
        RsExecAutoJobConfigObj config = new RsExecAutoJobConfigObj(); config.setExecutionModelVersion(2); job.setConfig(config);
        when(jobs.queryById(5L)).thenReturn(job);
        when(jobs.selectById(5L)).thenReturn(job);
        when(jobs.queryByIdForUpdate(5L)).thenReturn(job);
        when(jobs.startJob(5L, "wsn")).thenReturn(1);
        when(states.startUnit(worker, 5L, "unit", 1, "attempt")).thenReturn(true);
    }

    @Test
    public void grantedFirstUnitTransitionsJobUnderRowLock() {
        assertTrue(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        org.mockito.InOrder order = inOrder(jobs, states);
        order.verify(jobs).queryByIdForUpdate(5L);
        order.verify(states).startUnit(worker, 5L, "unit", 1, "attempt");
        order.verify(jobs).startJob(5L, "wsn");
        verify(autoexec).markJobExecutionRunning(5L);
    }

    @Test
    public void followingUnitDoesNotRestartExecutingJob() {
        job.setStatus(AutoExecJobStatus.EXECUTING);
        assertTrue(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        verify(jobs, never()).startJob(anyLong(), anyString());
    }

    @Test
    public void failedJobStartCannotGrantSqlExecution() {
        when(jobs.startJob(5L, "wsn")).thenReturn(0);
        try {
            provider.startUnit(worker, 5L, "unit", 1, "attempt");
            fail("A failed job CAS must roll back the unit claim");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("start"));
        }
    }

    @Test
    public void pausingJobCannotStartAnotherUnit() {
        job.setStatus(AutoExecJobStatus.PAUSING);
        assertFalse(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        verifyNoInteractions(states);
    }

    @Test
    public void wrongWorkerOrLegacyModelCannotClaimUnit() {
        job.setWorkerSeqNumber("other");
        assertFalse(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        job.setWorkerSeqNumber("wsn"); job.getConfig().setExecutionModelVersion(null);
        assertFalse(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        verifyNoInteractions(states);
    }

    @Test
    public void terminalStateGuardPreventsStaleResultWrites() {
        job.setStatus(AutoExecJobStatus.FINISH);
        SqlUnitResultDTO result = new SqlUnitResultDTO(); result.setJobId(5L);
        assertFalse(provider.progressUnit(worker, result));
        assertFalse(provider.finishUnit(worker, result));
        verifyNoInteractions(states);
    }

    @Test
    public void releaseCompletionOnlyFollowsPersistedAttemptCompletion() {
        job.setDependOnReleaseStmtId(90L);
        DmSqlExecutionPlanDO plan = new DmSqlExecutionPlanDO(); plan.setStatus("SUCCESS");
        when(states.finishAttempt(worker, 5L, "attempt", "SUCCESS", null)).thenReturn(plan);
        when(jobs.finishJobIfActive(5L)).thenReturn(1);
        assertTrue(provider.finishUnitJob(worker, 5L, "attempt", "SUCCESS", null));
        verify(autoexec).handleReleaseJobCompletion(5L, true, null);
        verify(autoexec, never()).handleV2JobCompletion(anyLong(), anyBoolean(), any());
    }

    @Test
    public void rejectedAttemptCompletionDoesNotCompleteTicket() {
        when(states.finishAttempt(worker, 5L, "attempt", "SUCCESS", null)).thenReturn(null);
        assertFalse(provider.finishUnitJob(worker, 5L, "attempt", "SUCCESS", null));
        verifyNoInteractions(autoexec);
    }

    @Test
    public void legacyWorkerCannotStartOrReportModelTwoJob() {
        ExecJobRServiceProvider legacy = new ExecJobRServiceProvider();
        ReflectionTestUtils.setField(legacy, "execDal", execution);
        ReflectionTestUtils.setField(legacy, "cacheDao", cache);
        assertFalse(legacy.startJob(worker, 5L));
        legacy.reportMessage(worker, List.of(AutoExecMessageDTO.jobFinishMessage(5L, 0L)));
        verify(jobs, never()).startJob(anyLong(), anyString());
        verify(jobs, never()).finishJobIfActive(anyLong());
    }

    private com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService releaseJobWithRoute(
        com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.Decision decision) {
        job.setDependOnGroupId(null); job.setDependOnReleaseStmtId(90L);
        var releases = mock(com.clougence.clouddm.platform.dal.access.ProdReleaseDal.class, RETURNS_DEEP_STUBS);
        var stmt = new com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO();
        stmt.setId(90L); stmt.setReleaseId(9L); stmt.setProdDsId(1L); stmt.setProdDbName("db");
        var release = new com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO();
        release.setId(9L); release.setStatus("EXECUTING");
        when(releases.stmtMapper().queryById(90L)).thenReturn(stmt);
        when(releases.releaseMapper().selectByIdForUpdate(9L)).thenReturn(release);
        ReflectionTestUtils.setField(provider, "releaseDal", releases);
        ReflectionTestUtils.setField(provider, "releaseRuleCheck",
            mock(com.clougence.clouddm.console.web.component.governance.ReleaseRuleCheckService.class));
        var route = mock(com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.class);
        ReflectionTestUtils.setField(provider, "releaseUnitRoute", route);
        var plan = new DmSqlExecutionPlanDO();
        var unit = new com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit(); unit.setStatements(List.of());
        when(states.getPlanForJob(5L)).thenReturn(plan);
        when(states.unitOf(plan, "unit")).thenReturn(unit);
        when(route.decide(stmt, unit, job.getUid())).thenReturn(decision);
        return route;
    }

    @Test
    public void largeReleaseUnitIsRoutedInsteadOfClaimedByWorker() {
        var routeDto = new com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO();
        routeDto.setType(com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO.TYPE_GHOST);
        releaseJobWithRoute(new com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.Decision(routeDto, null));
        assertFalse(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        verify(states).routeUnit(worker, 5L, "unit", 1, "attempt", routeDto);
        verify(states, never()).startUnit(any(), anyLong(), anyString(), anyInt(), anyString());
        verify(jobs, never()).startJob(anyLong(), anyString());
    }

    @Test
    public void keylessLargeReleaseDmlIsRejectedBeforeReachingTheDatabase() {
        releaseJobWithRoute(new com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.Decision(null, "no key"));
        assertFalse(provider.startUnit(worker, 5L, "unit", 1, "attempt"));
        verify(states).rejectUnit(worker, 5L, "unit", 1, "attempt", "no key");
        verify(states, never()).startUnit(any(), anyLong(), anyString(), anyInt(), anyString());
    }

    @Test
    public void routedAttemptLaunchesConsoleExecutorWithoutCompletingStatement() {
        var route = releaseJobWithRoute(null);
        DmSqlExecutionPlanDO plan = new DmSqlExecutionPlanDO(); plan.setStatus("ROUTED");
        when(states.finishAttempt(worker, 5L, "attempt", "PAUSED", null)).thenReturn(plan);
        assertTrue(provider.finishUnitJob(worker, 5L, "attempt", "PAUSED", null));
        verify(route).launchUnderLock(job, plan);
        verify(autoexec, never()).handleReleaseJobCompletion(anyLong(), anyBoolean(), any());
        verify(autoexec, never()).handleReleaseJobPaused(anyLong());
    }
}
