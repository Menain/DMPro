package com.clougence.clouddm.console.web.component.execute.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAsyncTaskMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionAttemptMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionPlanMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionRevisionMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionVerificationMapper;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionAttemptDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionRevisionDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionVerificationDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionStatement;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.utils.JsonUtils;

public class SqlExecutionStateServiceTest {
    private SqlExecutionStateService service;
    private DmSqlExecutionPlanMapper plans;
    private DmSqlExecutionAttemptMapper attempts;
    private DmSqlExecutionRevisionMapper revisions;
    private DmSqlExecutionVerificationMapper verifications;
    private DmExecAsyncTaskMapper        asyncTasks;
    private DmSqlExecutionPlanDO plan;
    private DmSqlExecutionAttemptDO attempt;
    private WorkerIdentity worker;

    @Before
    public void setup() {
        service = new SqlExecutionStateService();
        plans = mock(DmSqlExecutionPlanMapper.class);
        attempts = mock(DmSqlExecutionAttemptMapper.class);
        revisions = mock(DmSqlExecutionRevisionMapper.class);
        verifications = mock(DmSqlExecutionVerificationMapper.class);
        asyncTasks = mock(DmExecAsyncTaskMapper.class);
        ReflectionTestUtils.setField(service, "planMapper", plans);
        ReflectionTestUtils.setField(service, "attemptMapper", attempts);
        ReflectionTestUtils.setField(service, "revisionMapper", revisions);
        ReflectionTestUtils.setField(service, "verificationMapper", verifications);
        ReflectionTestUtils.setField(service, "asyncTaskMapper", asyncTasks);
        plan = new DmSqlExecutionPlanDO();
        plan.setId(10L);
        plan.setRevision(3);
        plan.setExecutionScope("PRE");
        plan.setStatus("RUNNING");
        plan.setPlanJson(JsonUtils.toJson(script("A", "B", "C")));
        plan.setStateJson("[]");
        plan.setFullSql("A;\nB;\nC;");
        plan.setActiveAttemptId("attempt");
        attempt = new DmSqlExecutionAttemptDO();
        attempt.setAttemptId("attempt");
        attempt.setPlanId(10L);
        attempt.setRevision(3);
        attempt.setJobId(99L);
        attempt.setStatus("RUNNING");
        attempt.setWorkerSeqNumber("worker");
        attempt.setUnitResultsJson("[]");
        worker = new WorkerIdentity();
        worker.setWorkerSeqNumber("worker");
        when(plans.queryForUpdate(10L)).thenReturn(plan);
        when(plans.selectById(10L)).thenReturn(plan);
        when(attempts.queryByAttemptId("attempt")).thenReturn(attempt);
        when(attempts.queryForUpdate("attempt")).thenReturn(attempt);
        when(attempts.queryByPlanId(10L)).thenReturn(new ArrayList<>());
        when(verifications.queryByPlanId(10L)).thenReturn(new ArrayList<>());
        when(plans.updateState(eq(10L), eq(3), eq("attempt"), anyString(), anyString())).thenReturn(1);
        when(attempts.claimUnit(anyString(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        when(attempts.reportUnit(anyString(), anyInt(), anyString(), anyString(), anyInt(), anyString())).thenReturn(1);
        when(attempts.progressUnit(anyString(), anyInt(), anyString(), anyString(), anyInt(), anyString())).thenReturn(1);
        when(revisions.insert(any())).thenReturn(1);
        when(verifications.insert(any())).thenReturn(1);
        when(plans.replaceRevision(eq(10L), eq(3), anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(1);
        when(plans.verifyState(eq(10L), eq(3), anyString(), anyString())).thenReturn(1);
    }

    @Test
    public void slimViewOmitsSqlAggregatesButKeepsUnitStatements() {
        var full = service.view(plan);
        var slim = service.view(plan, false);

        assertEquals("A;\nB;\nC;", full.getFullSql());
        assertNull(slim.getFullSql());
        assertNull(slim.getLockedSql());
        assertNull(slim.getEditableSql());
        assertEquals(full.getUnits().size(), slim.getUnits().size());
        assertEquals("A", slim.getUnits().get(0).getUnit().getStatements().get(0).getSql());
        assertEquals(full.getExecutionUnitProgress(), slim.getExecutionUnitProgress());
    }

    @Test
    public void productionRevisionChangesOnlyFailedUnitsAndKeepsOtherIdentities() {
        plan.setExecutionScope("PROD"); plan.setActiveAttemptId(null); plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        var original = JsonUtils.toObj(plan.getPlanJson(), SqlExecutionUnitPlan.class);
        var updated = service.reviseFailedUnits(10L, 3, java.util.Map.of("B", script("B2").getUnits().get(0)), "fix", "user");
        var units = JsonUtils.toObj(updated.getPlanJson(), SqlExecutionUnitPlan.class).getUnits();
        assertEquals("A", units.get(0).getStatements().get(0).getSql());
        assertEquals("B2", units.get(1).getStatements().get(0).getSql());
        assertEquals("C", units.get(2).getStatements().get(0).getSql());
        assertEquals(original.getUnits().get(0).getStatements().get(0).getStatementOrder(), units.get(0).getStatements().get(0).getStatementOrder());
        assertEquals(original.getUnits().get(2).getStatements().get(0).getStatementOrder(), units.get(2).getStatements().get(0).getStatementOrder());
        var results = JsonUtils.toObj(updated.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(1, results.length); assertEquals("A", results[0].getUnitId());
    }

    @Test
    public void productionRevisionCanDeleteFailedUnitWithoutChangingPendingSql() {
        plan.setExecutionScope("PROD"); plan.setActiveAttemptId(null); plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        var changes = new java.util.LinkedHashMap<String, SqlExecutionUnit>(); changes.put("B", null);
        var updated = service.reviseFailedUnits(10L, 3, changes, "remove", "user");
        var units = JsonUtils.toObj(updated.getPlanJson(), SqlExecutionUnitPlan.class).getUnits();
        assertEquals(2, units.size()); assertEquals("A", units.get(0).getUnitId()); assertEquals("C", units.get(1).getUnitId());
        assertEquals("C", units.get(1).getStatements().get(0).getSql());
    }

    @Test(expected = ErrorMessageException.class)
    public void productionRevisionRejectsChangesToUnexecutedSql() {
        plan.setExecutionScope("PROD"); plan.setActiveAttemptId(null); plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("B", "FAILED", "attempt"))));
        service.reviseFailedUnits(10L, 3, java.util.Map.of("C", script("C2").getUnits().get(0)), "tamper", "user");
    }

    @Test(expected = ErrorMessageException.class)
    public void productionRevisionRejectsDeletionOfSuccessfulSql() {
        plan.setExecutionScope("PROD"); plan.setActiveAttemptId(null); plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        var changes = new java.util.LinkedHashMap<String, SqlExecutionUnit>(); changes.put("A", null);
        service.reviseFailedUnits(10L, 3, changes, "tamper", "user");
    }

    @Test
    public void revisionAllowsOmittedEmptyAndWhitespaceReasonsWithoutChangingPrefixRules() {
        for (String reason : java.util.Arrays.asList(null, "", "   ")) {
            plan.setRevision(3);
            plan.setActiveAttemptId(null);
            plan.setStatus("FAILED");
            plan.setPlanJson(JsonUtils.toJson(script("A", "B", "C")));
            plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
            DmSqlExecutionPlanDO revised = service.revise(10L, 3, "B", script("B2"), reason, "owner");
            assertEquals(4, revised.getRevision().intValue());
            SqlExecutionUnitPlan updated = JsonUtils.toObj(revised.getPlanJson(), SqlExecutionUnitPlan.class);
            assertEquals("A", updated.getUnits().get(0).getStatements().get(0).getSql());
        }
        ArgumentCaptor<DmSqlExecutionRevisionDO> audit = ArgumentCaptor.forClass(DmSqlExecutionRevisionDO.class);
        verify(revisions, times(3)).insert(audit.capture());
        assertNull(audit.getAllValues().get(0).getReason());
        assertEquals("", audit.getAllValues().get(1).getReason());
        assertEquals("   ", audit.getAllValues().get(2).getReason());
    }

    @Test
    public void realRevisionMapperAcceptsStoppedUnknownButDirectExecutionDoesNot() throws Exception {
        org.apache.ibatis.session.Configuration configuration = new org.apache.ibatis.session.Configuration();
        String resource = "mybatis/mapper/DmSqlExecutionPlanMapper.xml";
        try (java.io.InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(input, configuration, resource,
                configuration.getSqlFragments()).parse();
        }
        String namespace = DmSqlExecutionPlanMapper.class.getName() + ".";
        var statement = configuration.getMappedStatement(namespace + "replaceRevision");
        var bound = statement.getBoundSql(java.util.Map.of("id", 10L, "expectedRevision", 1,
            "planJson", "{}", "stateJson", "[]", "fullSql", "UPDATE t SET x=1;", "sqlHash", "hash",
            "status", "PENDING"));
        String revisionSql = bound.getSql().replaceAll("\\s+", " ").trim();
        assertTrue(revisionSql.contains("status IN ('PENDING', 'FAILED', 'ROLLED_BACK', 'USER_ROLLED_BACK', 'UNKNOWN')"));
        assertTrue(revisionSql.contains("revision = ? AND active_attempt_id IS NULL"));
        assertTrue(revisionSql.contains("revision = revision + 1"));
        // The revision carries its own outcome: deleting every remaining unit finishes the plan.
        assertTrue(revisionSql.contains("status = ?"));
        assertEquals(List.of("planJson", "stateJson", "fullSql", "sqlHash", "status", "id", "expectedRevision"),
            bound.getParameterMappings().stream().map(org.apache.ibatis.mapping.ParameterMapping::getProperty).toList());
        String beginSql = configuration.getMappedStatement(namespace + "beginAttempt")
            .getBoundSql(java.util.Map.of("id", 10L, "revision", 1, "attemptId", "attempt"))
            .getSql().replaceAll("\\s+", " ");
        assertFalse(beginSql.contains("'UNKNOWN'"));
        assertTrue(beginSql.contains("active_attempt_id IS NULL"));
    }

    @Test
    public void startSkipsCommittedPrefixAndRejectsOutOfOrder() {
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"))));
        assertFalse(service.startUnit(worker, 99L, "A", 3, "attempt"));
        assertFalse(service.startUnit(worker, 99L, "C", 3, "attempt"));
        assertTrue(service.startUnit(worker, 99L, "B", 3, "attempt"));
        verify(attempts).claimUnit("attempt", 3, "worker", "B", 3);
    }

    @Test
    public void duplicateFailedStartWithinSameAttemptCannotReplay() {
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "FAILED", "attempt"))));
        assertFalse(service.startUnit(worker, 99L, "A", 3, "attempt"));
        verify(attempts, never()).claimUnit(anyString(), anyInt(), anyString(), anyString(), anyInt());
    }

    @Test
    public void staleWorkerAndRevisionCannotClaim() {
        worker.setWorkerSeqNumber("other");
        assertFalse(service.startUnit(worker, 99L, "A", 3, "attempt"));
        worker.setWorkerSeqNumber("worker");
        assertFalse(service.startUnit(worker, 99L, "A", 2, "attempt"));
    }

    @Test
    public void progressRetainsClaimAndSanitizesValue() {
        attempt.setCurrentUnitId("A");
        attempt.setCurrentUnitVersion(3);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "RUNNING", "attempt"))));
        SqlUnitResultDTO progress = result("A", "RUNNING", "attempt");
        progress.setMessage("Duplicate entry 'secret' for key 'idx'");
        assertTrue(service.progressUnit(worker, progress));
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(attempts).progressUnit(eq("attempt"), eq(3), eq("worker"), eq("A"), eq(3), json.capture());
        assertFalse(json.getValue().contains("secret"));
        verify(attempts, never()).reportUnit(anyString(), anyInt(), anyString(), anyString(), anyInt(), anyString());
    }

    @Test
    public void terminalReportRequiresCurrentClaimAndPreservesEarlierSuccess() {
        attempt.setCurrentUnitId("B");
        attempt.setCurrentUnitVersion(3);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "RUNNING", "attempt"))));
        assertTrue(service.reportUnit(worker, result("B", "FAILED", "attempt")));
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        verify(plans).updateState(eq(10L), eq(3), eq("attempt"), state.capture(), eq("RUNNING"));
        SqlUnitResultDTO[] results = JsonUtils.toObj(state.getValue(), SqlUnitResultDTO[].class);
        assertEquals("SUCCESS", results[0].getStatus());
        assertEquals("FAILED", results[1].getStatus());
        SqlUnitResultDTO stale = result("B", "SUCCESS", "attempt");
        stale.setUnitVersion(2);
        assertFalse(service.reportUnit(worker, stale));
    }

    @Test
    public void ruleRejectedUnitIsRecordedFailedAndEndsTheAttemptAsFailed() {
        plan.setExecutionScope("PROD");
        doAnswer(invocation -> {
            plan.setStateJson(invocation.getArgument(3));
            return 1;
        }).when(plans).updateState(eq(10L), eq(3), eq("attempt"), anyString(), anyString());
        doAnswer(invocation -> {
            attempt.setCurrentUnitId("A");
            attempt.setCurrentUnitVersion(3);
            return 1;
        }).when(attempts).claimUnit(anyString(), anyInt(), anyString(), anyString(), anyInt());
        assertTrue(service.rejectUnit(worker, 99L, "A", 3, "attempt", "rule denied"));
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        verify(plans, times(2)).updateState(eq(10L), eq(3), eq("attempt"), state.capture(), eq("RUNNING"));
        SqlUnitResultDTO[] results = JsonUtils.toObj(state.getValue(), SqlUnitResultDTO[].class);
        assertEquals("FAILED", results[0].getStatus());
        assertEquals("rule denied", results[0].getMessage());

        attempt.setCurrentUnitId(null);
        when(attempts.finish(eq("attempt"), eq(3), eq("worker"), eq("FAILED"), anyString(), any())).thenReturn(1);
        when(plans.finishAttempt(eq(10L), eq(3), eq("attempt"), anyString(), eq("FAILED"))).thenReturn(1);
        DmSqlExecutionPlanDO finished = service.finishAttempt(worker, 99L, "attempt", "PAUSED", null);
        assertEquals("FAILED", finished.getStatus());
        assertEquals("rule denied", service.failureMessage(finished));
    }

    @Test
    public void administratorSettleKeepsSuccessfulPrefixAndAuditsEveryChangedUnit() {
        plan.setExecutionScope("PROD"); plan.setActiveAttemptId(null); plan.setStatus("UNKNOWN");
        when(plans.adminState(eq(10L), eq(3), anyString(), anyString())).thenReturn(1);
        String initial = JsonUtils.toJson(List.of(result("A", "SUCCESS", "attempt"), result("B", "UNKNOWN", "attempt")));

        plan.setStateJson(initial);
        DmSqlExecutionPlanDO applied = service.adminSettle(10L, "APPLIED", "done by hand", "admin");
        assertEquals("SUCCESS", applied.getStatus());
        SqlUnitResultDTO[] appliedStates = JsonUtils.toObj(applied.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(3, appliedStates.length);
        assertTrue(java.util.Arrays.stream(appliedStates).filter(r -> !"A".equals(r.getUnitId()))
            .allMatch(r -> "SKIPPED_VERIFIED".equals(r.getStatus())));
        verify(verifications, times(2)).insert(any());

        plan.setStateJson(initial);
        DmSqlExecutionPlanDO failed = service.adminSettle(10L, "FAILED", "stuck", "admin");
        assertEquals("FAILED", failed.getStatus());
        SqlUnitResultDTO[] failedStates = JsonUtils.toObj(failed.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(2, failedStates.length);
        assertEquals("FAILED", java.util.Arrays.stream(failedStates).filter(r -> "B".equals(r.getUnitId())).findFirst().get().getStatus());

        plan.setStateJson(initial);
        DmSqlExecutionPlanDO retried = service.adminSettle(10L, "RETRY", "retry", "admin");
        assertEquals("PENDING", retried.getStatus());
        assertEquals(1, JsonUtils.toObj(retried.getStateJson(), SqlUnitResultDTO[].class).length);

        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "attempt"))));
        DmSqlExecutionPlanDO firstPendingFailed = service.adminSettle(10L, "FAILED", "stuck", "admin");
        SqlUnitResultDTO[] marked = JsonUtils.toObj(firstPendingFailed.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals("FAILED", java.util.Arrays.stream(marked).filter(r -> "B".equals(r.getUnitId())).findFirst().get().getStatus());
        assertFalse(java.util.Arrays.stream(marked).anyMatch(r -> "C".equals(r.getUnitId())));
    }

    @Test
    public void duplicatePreparationFailureCannotReleaseActiveSql() {
        attempt.setCurrentUnitId("B");
        attempt.setCurrentUnitVersion(3);
        assertNull(service.finishAttempt(worker, 99L, "attempt", "FAILED", "session failed"));
        verify(plans, never()).finishAttempt(anyLong(), anyInt(), anyString(), anyString(), anyString());
        verify(attempts, never()).finish(anyString(), anyInt(), anyString(), anyString(), anyString(), any());
    }

    @Test
    public void revisionKeepsSuccessfulPrefixIdentityAndReplacesOnlySuffix() {
        plan.setActiveAttemptId(null);
        plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        DmSqlExecutionPlanDO revised = service.revise(10L, 3, "B", script("B2", "B3", "D"), "corrected", "user");
        SqlExecutionUnitPlan merged = JsonUtils.toObj(revised.getPlanJson(), SqlExecutionUnitPlan.class);
        assertEquals(4, revised.getRevision().intValue());
        assertEquals("A", merged.getUnits().get(0).getUnitId());
        assertEquals("A", merged.getUnits().get(0).getStatements().get(0).getSql());
        assertEquals("B", merged.getUnits().get(1).getUnitId());
        assertEquals("B2", merged.getUnits().get(1).getStatements().get(0).getSql());
        assertNotEquals("C", merged.getUnits().get(2).getUnitId());
        SqlUnitResultDTO[] states = JsonUtils.toObj(revised.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(1, states.length);
        assertEquals("SUCCESS", states[0].getStatus());
        verify(revisions).insert(any(DmSqlExecutionRevisionDO.class));
    }

    @Test(expected = ErrorMessageException.class)
    public void revisionCannotMoveEditableBoundaryIntoSuccessfulPrefix() {
        plan.setActiveAttemptId(null);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        service.revise(10L, 3, "A", script("replace successful"), "reason", "user");
    }

    @Test
    public void stoppedUnknownOutcomeCanBeEditedAsPendingWithoutVerification() {
        plan.setStatus("UNKNOWN");
        plan.setActiveAttemptId(null);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "UNKNOWN", "attempt"))));
        assertTrue(service.view(plan).getUnits().get(1).isEditable());
        DmSqlExecutionPlanDO revised = service.revise(10L, 3, "B", script("C"), "removed applied B", "user");
        SqlExecutionUnitPlan merged = JsonUtils.toObj(revised.getPlanJson(), SqlExecutionUnitPlan.class);
        assertEquals("A", merged.getUnits().get(0).getStatements().get(0).getSql());
        assertEquals("C", merged.getUnits().get(1).getStatements().get(0).getSql());
        verify(verifications, never()).insert(any());
    }

    @Test(expected = ErrorMessageException.class)
    public void activeUnknownAttemptStillBlocksRevision() {
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "UNKNOWN", "attempt"))));
        service.revise(10L, 3, "A", script("A2"), "reason", "user");
    }

    @Test
    public void emptyReplacementFinishesPlanWithLockedPrefix() {
        plan.setActiveAttemptId(null);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "FAILED", "attempt"))));
        DmSqlExecutionPlanDO revised = service.revise(10L, 3, "B", script(), "confirmed B already applied", "user");
        assertEquals("SUCCESS", revised.getStatus());
        SqlExecutionUnitPlan merged = JsonUtils.toObj(revised.getPlanJson(), SqlExecutionUnitPlan.class);
        assertEquals(1, merged.getUnits().size());
        assertEquals("A", merged.getUnits().get(0).getStatements().get(0).getSql());
        SqlUnitResultDTO[] locked = JsonUtils.toObj(revised.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(1, locked.length);
        assertEquals("A", locked[0].getUnitId());
    }

    @Test
    public void appliedVerificationLocksUnitWithoutChangingAttemptResult() {
        plan.setActiveAttemptId(null);
        plan.setStatus("UNKNOWN");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "UNKNOWN", "attempt"))));
        DmSqlExecutionPlanDO verified = service.verify(10L, 3, "A", "APPLIED", "checked DB", "owner");
        assertEquals("SKIPPED_VERIFIED", JsonUtils.toObj(verified.getStateJson(), SqlUnitResultDTO[].class)[0].getStatus());
        ArgumentCaptor<DmSqlExecutionVerificationDO> audit = ArgumentCaptor.forClass(DmSqlExecutionVerificationDO.class);
        verify(verifications).insert(audit.capture());
        assertEquals("checked DB", audit.getValue().getReason());
        assertEquals("attempt", audit.getValue().getAttemptId());
        verifyNoInteractions(attempts);
    }

    @Test
    public void oldPartialVerificationRemainsUnknownButCanBeRevisedAfterStop() {
        plan.setActiveAttemptId(null);
        plan.setStatus("UNKNOWN");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "UNKNOWN", "attempt"))));
        service.verify(10L, 3, "A", "PARTIAL", "partly committed", "owner");
        assertEquals("UNKNOWN", plan.getStatus());
        SqlExecutionViewVO view = service.view(plan);
        assertTrue(view.isVerificationAllowed());
        assertTrue(view.getUnits().get(0).isEditable());
    }

    @Test
    public void projectionSeparatesAutomaticSuccessFromVerifiedSkip() {
        plan.setActiveAttemptId(null);
        plan.setStatus("FAILED");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "old"), result("B", "SKIPPED_VERIFIED", "attempt"))));
        SqlExecutionViewVO view = service.view(plan);
        assertEquals("1/3", view.getExecutionUnitProgress());
        assertEquals(1, view.getVerifiedUnits());
        assertEquals("C", view.getResumeFromUnitId());
        assertFalse(view.getUnits().get(0).isEditable());
        assertFalse(view.getUnits().get(1).isEditable());
        assertTrue(view.getUnits().get(2).isEditable());
    }

    @Test
    public void lostAttemptRemainsLockedUntilStoppedProof() {
        when(attempts.queryByJobId(99L)).thenReturn(attempt);
        attempt.setCurrentUnitId("A");
        attempt.setCurrentUnitVersion(3);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "RUNNING", "attempt"))));
        DmSqlExecutionPlanDO lost = service.markLostAttempt(99L, "worker heartbeat lost");
        assertEquals("UNKNOWN", lost.getStatus());
        assertEquals("attempt", lost.getActiveAttemptId());
        assertTrue(service.view(lost).isVerificationAllowed());
        assertEquals("attempt", service.view(lost).getActiveAttemptId());
        verify(attempts, never()).finish(anyString(), anyInt(), anyString(), anyString(), anyString(), any());
    }

    @Test
    public void provenStoppedAttemptPreservesUnknownAndAudit() {
        when(attempts.queryByJobId(99L)).thenReturn(attempt);
        when(attempts.finish(eq("attempt"), eq(3), eq("worker"), eq("UNKNOWN"), anyString(), any())).thenReturn(1);
        when(plans.finishAttempt(eq(10L), eq(3), eq("attempt"), anyString(), eq("UNKNOWN"))).thenReturn(1);
        attempt.setCurrentUnitId("A");
        attempt.setCurrentUnitVersion(3);
        plan.setStatus("UNKNOWN");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "UNKNOWN", "attempt"))));
        DmSqlExecutionPlanDO stopped = service.confirmAttemptStopped(99L, "attempt", "owner", "authoritative worker stopped");
        assertNull(stopped.getActiveAttemptId());
        assertEquals("UNKNOWN", stopped.getStatus());
        assertTrue(service.view(stopped).isVerificationAllowed());
        ArgumentCaptor<DmSqlExecutionVerificationDO> audit = ArgumentCaptor.forClass(DmSqlExecutionVerificationDO.class);
        verify(verifications).insert(audit.capture());
        assertEquals("EXECUTOR_STOPPED", audit.getValue().getDecision());
    }

    @Test
    public void successCannotBeReportedWithPendingUnits() {
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "attempt"))));
        try {
            service.finishAttempt(worker, 99L, "attempt", "SUCCESS", null);
            fail("pending suffix cannot be accepted as success");
        } catch (ErrorMessageException expected) {
            verify(attempts, never()).finish(anyString(), anyInt(), anyString(), anyString(), anyString(), any());
        }
    }

    @Test
    public void recoveredWorkerCanProvideTerminalResultForStillClaimedUnknown() {
        attempt.setCurrentUnitId("A");
        attempt.setCurrentUnitVersion(3);
        plan.setStatus("UNKNOWN");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "UNKNOWN", "attempt"))));
        assertTrue(service.reportUnit(worker, result("A", "SUCCESS", "attempt")));
        verify(attempts).reportUnit(eq("attempt"), eq(3), eq("worker"), eq("A"), eq(3), anyString());
    }

    @Test
    public void lostAttemptBetweenUnitsCannotStartNextUnit() {
        plan.setStatus("UNKNOWN");
        assertFalse(service.startUnit(worker, 99L, "A", 3, "attempt"));
        verify(attempts, never()).claimUnit(anyString(), anyInt(), anyString(), anyString(), anyInt());
    }

    @Test
    public void workerRegistrationKeepsUnitAttemptAndRunsLegacyOnlyResets() throws Exception {
        com.clougence.clouddm.platform.dal.access.ExecutionDal dal = mock(com.clougence.clouddm.platform.dal.access.ExecutionDal.class);
        com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper jobs = mock(com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper.class);
        when(dal.autoJobMapper()).thenReturn(jobs);
        com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO job = new com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO();
        job.setId(99L);
        when(jobs.queryUnitJobsByWorker("worker")).thenReturn(List.of(job));
        SqlExecutionStateService state = mock(SqlExecutionStateService.class);
        AutoExecScheduleService scheduler = new AutoExecScheduleService();
        ReflectionTestUtils.setField(scheduler, "executionDal", dal);
        ReflectionTestUtils.setField(scheduler, "sqlExecutionStateService", state);
        scheduler.notifyRegister("worker");
        assertNull(AutoExecScheduleService.class.getMethod("notifyRegister", String.class)
            .getAnnotation(org.springframework.transaction.annotation.Transactional.class));
        org.mockito.InOrder order = inOrder(state, jobs);
        order.verify(state).markLostAttempt(eq(99L), anyString());
        order.verify(jobs).pauseJobIfActive(99L);
        verify(jobs).pauseJobIfActive(99L);
        verify(jobs).updateWorkerErrorJob("worker");
        verify(jobs).updateWorkerWaitExecuteJob("worker");
        verify(jobs, never()).retryJob(anyLong());
    }

    @Test
    public void lostFinalAcknowledgementCannotEraseDurableSuccess() {
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "attempt"),
            result("B", "SUCCESS", "attempt"), result("C", "SUCCESS", "attempt"))));
        when(attempts.finish(eq("attempt"), eq(3), eq("worker"), eq("SUCCESS"), anyString(), any())).thenReturn(1);
        when(plans.finishAttempt(eq(10L), eq(3), eq("attempt"), anyString(), eq("SUCCESS"))).thenReturn(1);
        DmSqlExecutionPlanDO finished = service.finishAttempt(worker, 99L, "attempt", "UNKNOWN", "ack lost");
        assertEquals("SUCCESS", finished.getStatus());
        assertNull(finished.getActiveAttemptId());
    }

    @Test
    public void productionRevisionForksPreWithOnlyVerifiedUnchangedPrefix() {
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setRevision(4);
        prod.setExecutionScope("PROD");
        prod.setSourceGroupId(100L);
        prod.setStatus("PENDING");
        prod.setPlanJson(JsonUtils.toJson(script("A", "B2", "C")));
        prod.setFullSql("A;B2;C;");
        prod.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "prod-old"))));
        plan.setExecutionScope("PRE");
        plan.setSourceGroupId(100L);
        plan.setStatus("SUCCESS");
        plan.setActiveAttemptId(null);
        plan.setDsId(1L);
        plan.setDbName("pre_db");
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "pre-old"),
            result("B", "SUCCESS", "pre-old"), result("C", "SUCCESS", "pre-old"))));
        when(plans.queryForUpdate(20L)).thenReturn(prod);
        when(plans.insert(any(DmSqlExecutionPlanDO.class))).thenAnswer(invocation -> {
            DmSqlExecutionPlanDO fork = invocation.getArgument(0);
            fork.setId(30L);
            return 1;
        });
        DmSqlExecutionPlanDO fork = service.forkPreValidation(prod, plan, "owner", null);
        assertEquals("PRE:100:PRODREV:4", fork.getScopeKey());
        assertEquals("pre_db", fork.getDbName());
        SqlUnitResultDTO[] prefix = JsonUtils.toObj(fork.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(1, prefix.length);
        assertEquals("A", prefix[0].getUnitId());
        assertEquals("pre-old", prefix[0].getAttemptId());
        assertEquals("SUCCESS", plan.getStatus());
        assertEquals(3, JsonUtils.toObj(plan.getStateJson(), SqlUnitResultDTO[].class).length);
    }

    @Test(expected = ErrorMessageException.class)
    public void productionForkCannotAssumeDifferentPrePrefixSucceeded() {
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setRevision(4);
        prod.setExecutionScope("PROD");
        prod.setSourceGroupId(100L);
        prod.setPlanJson(JsonUtils.toJson(script("different A", "B")));
        prod.setStateJson(JsonUtils.toJson(List.of(result("different A", "SUCCESS", "prod-old"))));
        plan.setSourceGroupId(100L);
        plan.setStatus("SUCCESS");
        plan.setActiveAttemptId(null);
        plan.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "pre-old"))));
        when(plans.queryForUpdate(20L)).thenReturn(prod);
        service.forkPreValidation(prod, plan, "owner", "corrected");
    }

    @Test(expected = ErrorMessageException.class)
    public void pendingProductionSyncRejectsModificationOfCommittedPrefix() {
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setRevision(4);
        prod.setExecutionScope("PROD");
        prod.setSourceGroupId(100L);
        prod.setStatus("PENDING");
        prod.setFullSql("A;B;");
        prod.setPlanJson(JsonUtils.toJson(script("A", "B")));
        prod.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "prod-old"))));
        plan.setActiveAttemptId(null);
        plan.setSourceGroupId(100L);
        plan.setFullSql("changed A;B2;");
        plan.setPlanJson(JsonUtils.toJson(script("changed A", "B2")));
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(prod, plan));
        when(plans.queryForUpdate(20L)).thenReturn(prod);
        service.syncPendingProduction(plan, "owner", "fix suffix");
    }

    @Test
    public void latestUnfinishedPreValidationWinsRevisionSelection() {
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setExecutionScope("PROD");
        prod.setStatus("PENDING");
        DmSqlExecutionPlanDO fork = new DmSqlExecutionPlanDO();
        fork.setId(30L);
        fork.setExecutionScope("PRE");
        fork.setStatus("FAILED");
        plan.setStatus("SUCCESS");
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan, prod, fork));
        assertSame(fork, service.findRevisionPlanForGroup(100L));
    }

    @Test
    public void unusedInitialPreDoesNotHideFailedProductionOrItsCommittedPrefix() {
        plan.setStatus("PENDING");
        plan.setActiveAttemptId(null);
        plan.setScopeKey("PRE:100");
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setExecutionScope("PROD");
        prod.setStatus("FAILED");
        prod.setStateJson(JsonUtils.toJson(List.of(result("A", "SUCCESS", "prod-old"))));
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan, prod));
        assertSame(prod, service.findRevisionPlanForGroup(100L));
    }

    @Test
    public void unusedInitialPreDoesNotHideSuccessfulProduction() {
        plan.setStatus("PENDING");
        plan.setActiveAttemptId(null);
        plan.setScopeKey("PRE:100");
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setExecutionScope("PROD");
        prod.setStatus("SUCCESS");
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan, prod));
        assertSame(prod, service.findRevisionPlanForGroup(100L));
    }

    @Test
    public void pendingProductionPreForkWinsBeforeItsFirstAttempt() {
        plan.setStatus("SUCCESS");
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setExecutionScope("PROD");
        prod.setStatus("PENDING");
        DmSqlExecutionPlanDO fork = new DmSqlExecutionPlanDO();
        fork.setId(30L);
        fork.setExecutionScope("PRE");
        fork.setScopeKey("PRE:100:PRODREV:4");
        fork.setStatus("PENDING");
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan, prod, fork));
        assertSame(fork, service.findRevisionPlanForGroup(100L));
        verify(attempts, never()).queryByPlanId(30L);
    }

    @Test
    public void originalPendingPreWithAttemptHistoryStillWinsValidation() {
        plan.setStatus("PENDING");
        plan.setActiveAttemptId(null);
        plan.setScopeKey("PRE:100");
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO();
        prod.setId(20L);
        prod.setExecutionScope("PROD");
        prod.setStatus("FAILED");
        when(attempts.queryByPlanId(10L)).thenReturn(List.of(attempt));
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan, prod));
        assertSame(plan, service.findRevisionPlanForGroup(100L));
    }

    @Test
    public void preOnlyTicketStillUsesItsPendingInitialPlan() {
        plan.setStatus("PENDING");
        plan.setActiveAttemptId(null);
        plan.setScopeKey("PRE:100");
        when(plans.queryBySourceGroupId(100L)).thenReturn(List.of(plan));
        assertSame(plan, service.findRevisionPlanForGroup(100L));
    }

    @Test
    public void routedUnitEndsWorkerAttemptAsRoutedAndItsResultContinuesThePlan() {
        com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO route = new com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO();
        route.setType(com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO.TYPE_GHOST);
        assertTrue(service.routeUnit(worker, 99L, "A", 3, "attempt", route));
        verify(attempts, never()).claimUnit(anyString(), anyInt(), anyString(), anyString(), anyInt());
        ArgumentCaptor<String> state = ArgumentCaptor.forClass(String.class);
        verify(plans).updateState(eq(10L), eq(3), eq("attempt"), state.capture(), eq("RUNNING"));
        plan.setStateJson(state.getValue());

        when(attempts.finish(eq("attempt"), eq(3), eq("worker"), eq("ROUTED"), anyString(), any())).thenReturn(1);
        when(plans.finishAttempt(eq(10L), eq(3), eq("attempt"), anyString(), eq("ROUTED"))).thenReturn(1);
        DmSqlExecutionPlanDO finished = service.finishAttempt(worker, 99L, "attempt", "PAUSED", null);
        assertEquals("ROUTED", finished.getStatus());
        assertEquals("A", service.routedUnit(finished).getUnitId());

        when(plans.adminState(eq(10L), eq(3), anyString(), anyString())).thenReturn(1);
        service.bindRouteTask(10L, "A", 77L, "session");
        assertNull("another task's callback is stale", service.completeRoutedUnit(10L, "A", 78L, "SUCCESS", null));
        DmSqlExecutionPlanDO done = service.completeRoutedUnit(10L, "A", 77L, "SUCCESS", null);
        assertEquals("later units remain for a fresh worker job", "PENDING", done.getStatus());
        assertNull(service.routedUnit(done));
        assertNull("replayed hook", service.completeRoutedUnit(10L, "A", 77L, "SUCCESS", null));
    }

    @Test
    public void routedUnitFailureOrPartialBatchStopsThePlan() {
        plan.setActiveAttemptId(null); plan.setStatus("ROUTED");
        SqlUnitResultDTO routed = result("B", "RUNNING", "attempt");
        routed.setRoute(new com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO());
        routed.getRoute().setType(com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO.TYPE_DML_BATCH);
        routed.getRoute().setTaskId(5L);
        String initial = JsonUtils.toJson(List.of(result("A", "SUCCESS", "attempt"), routed));
        when(plans.adminState(eq(10L), eq(3), anyString(), anyString())).thenReturn(1);

        plan.setStateJson(initial);
        assertEquals("UNKNOWN", service.completeRoutedUnit(10L, "B", 5L, "UNKNOWN", "batch 3 unresolved").getStatus());
        plan.setStateJson(initial); plan.setStatus("ROUTED");
        DmSqlExecutionPlanDO failed = service.completeRoutedUnit(10L, "B", 5L, "FAILED", "no rows matched key");
        assertEquals("FAILED", failed.getStatus());
        assertEquals("no rows matched key", service.failureMessage(failed));

        plan.setStateJson(initial); plan.setStatus("ROUTED"); plan.setActiveAttemptId("other");
        assertNull("a live worker attempt owns the plan", service.completeRoutedUnit(10L, "B", 5L, "SUCCESS", null));
    }

    @Test
    public void unlaunchedRoutedUnitIsWithdrawnToPending() {
        plan.setActiveAttemptId(null); plan.setStatus("ROUTED");
        SqlUnitResultDTO routed = result("A", "RUNNING", "attempt");
        routed.setRoute(new com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO());
        plan.setStateJson(JsonUtils.toJson(List.of(routed)));
        when(plans.adminState(eq(10L), eq(3), anyString(), anyString())).thenReturn(1);
        DmSqlExecutionPlanDO paused = service.withdrawRoutedUnit(10L, "A", "PAUSED");
        assertEquals("PAUSED", paused.getStatus());
        assertEquals(0, JsonUtils.toObj(paused.getStateJson(), SqlUnitResultDTO[].class).length);
    }

    @Test
    public void undispatchedPreparationFailureMarksTheExactUnitFailed() {
        // A statement that dies in prepare() never reaches claimUnit, so the attempt has no
        // current unit for markLostAttempt to hang the failure on: every unit would stay PENDING
        // and the detail page would show nothing in error. The failing unit id travels in
        // SqlUnitPreparationException and is recorded here instead.
        when(attempts.queryByJobId(99L)).thenReturn(attempt);
        attempt.setWorkerSeqNumber(null);
        attempt.setCurrentUnitId(null);
        when(attempts.finish(eq("attempt"), eq(3), isNull(), eq("FAILED"), anyString(), any())).thenReturn(1);
        when(plans.finishAttempt(eq(10L), eq(3), eq("attempt"), anyString(), eq("FAILED"))).thenReturn(1);

        DmSqlExecutionPlanDO failed = service.failUndispatchedUnit(99L, "B", "desc table has no select node");

        assertEquals("FAILED", failed.getStatus());
        assertNull(failed.getActiveAttemptId());
        SqlUnitResultDTO[] states = JsonUtils.toObj(failed.getStateJson(), SqlUnitResultDTO[].class);
        assertEquals(1, states.length);
        assertEquals("B", states[0].getUnitId());
        assertEquals("FAILED", states[0].getStatus());
        assertEquals("desc table has no select node", states[0].getMessage());
        verify(attempts).finish(eq("attempt"), eq(3), isNull(), eq("FAILED"), anyString(), any());
    }

    @Test
    public void undispatchedFailureIsIgnoredOnceTheWorkerAlreadyRegistered() {
        // Once the worker reports in, the normal report/markLost path owns the plan; a late
        // preparation failure must not overwrite a live attempt.
        when(attempts.queryByJobId(99L)).thenReturn(attempt); // setup leaves workerSeqNumber = "worker"
        assertSame(plan, service.failUndispatchedUnit(99L, "B", "too late"));
        assertEquals("RUNNING", plan.getStatus());
        assertEquals("attempt", plan.getActiveAttemptId());
        verify(attempts, never()).finish(anyString(), anyInt(), anyString(), anyString(), anyString(), any());
        verify(plans, never()).finishAttempt(anyLong(), anyInt(), anyString(), anyString(), anyString());
    }

    private SqlExecutionUnitPlan script(String... sqls) {
        SqlExecutionUnitPlan plan = new SqlExecutionUnitPlan();
        List<SqlExecutionUnit> units = new ArrayList<>();
        for (int index = 0; index < sqls.length; index++) {
            SqlExecutionStatement statement = new SqlExecutionStatement();
            statement.setSql(sqls[index]);
            statement.setStatementOrder(index + 1);
            SqlExecutionUnit unit = new SqlExecutionUnit();
            unit.setUnitId(sqls[index]);
            unit.setUnitOrder(index + 1);
            unit.setKind("STATEMENT");
            unit.setStatements(List.of(statement));
            units.add(unit);
        }
        plan.setUnits(units);
        return plan;
    }

    private SqlUnitResultDTO result(String unit, String status, String attemptId) {
        SqlUnitResultDTO result = new SqlUnitResultDTO();
        result.setUnitId(unit);
        result.setStatus(status);
        result.setAttemptId(attemptId);
        result.setJobId(99L);
        result.setUnitVersion(3);
        return result;
    }
}
