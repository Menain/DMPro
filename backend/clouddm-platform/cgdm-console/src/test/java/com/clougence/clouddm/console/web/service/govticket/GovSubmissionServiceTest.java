package com.clougence.clouddm.console.web.service.govticket;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForBiz;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2SubmitFO;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.utils.JsonUtils;
import com.clougence.clouddm.console.web.model.vo.envparam.DmEnvParamTicketDesVO;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;

/** Submission must work without resource processing rights while retaining admission boundaries. */
@RunWith(MockitoJUnitRunner.Silent.class)
public class GovSubmissionServiceTest {
    private static final String PUID = "tenant";
    private static final String UID = "applicant";

    @InjectMocks private GovSubmissionService service;
    @Mock private DmGovSubmissionTaskMapper tasks;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private ApprovalDal approvals;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private TicketDbStmtDal groups;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private DbPairDal pairs;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private DataSourceDal datasources;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private AuthDal auth;
    @Mock private DmAuthServiceForBiz dataAuth;
    @Mock private com.clougence.clouddm.console.web.component.auth.DmResAuthService dmResAuthService;
    @Mock private DmEnvParamService envParams;
    @Mock private ProjectOwnershipService ownership;
    @Mock private SqlExecutionStateService states;
    @Mock private NamingDao namingDao;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS) private DbChangeEventDal events;
    @Mock private org.springframework.transaction.PlatformTransactionManager txManager;

    private DmDbPairDO pair;
    private DmDsDO prodDs;
    private DmAuthUserDO applicant;

    @Before
    public void setUp() {
        pair = new DmDbPairDO();
        pair.setId(1L);
        pair.setStatus("ENABLED");
        pair.setPreDsId(10L); pair.setPreDbName("pre_db");
        pair.setProdDsId(20L); pair.setProdDbName("prod_db");
        when(pairs.pairMapper().selectById(1L)).thenReturn(pair);

        DmDsDO preDs = new DmDsDO();
        preDs.setUid(PUID); preDs.setInstanceId("pre"); preDs.setDsEnvId(100L);
        prodDs = new DmDsDO();
        prodDs.setUid(PUID); prodDs.setInstanceId("prod"); prodDs.setDsEnvId(200L);
        when(datasources.dsMapper().queryDsIdentityById(10L)).thenReturn(preDs);
        when(datasources.dsMapper().queryDsIdentityById(20L)).thenReturn(prodDs);

        applicant = new DmAuthUserDO();
        applicant.setDingtalkUserId("ding-user"); applicant.setDingtalkDeptId("123");
        when(auth.userMapper().queryByUid(UID)).thenReturn(applicant);
        when(dmResAuthService.listResByUserContainAnyAuth(eq(UID), eq(com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource)))
            .thenReturn(List.of(10L, 20L));
        when(envParams.querySqlTicketInfoParam(PUID, 200L)).thenReturn(
            DmEnvParamTicketDesVO.builder().openTicket(true).type(ApprovalType.External.name()).build());
        when(namingDao.genApprovalBizId()).thenReturn("ticket-biz");
        when(approvals.approvalMapper().insert(any(DmApprovalDO.class))).thenAnswer(call -> {
            DmApprovalDO ticket = call.getArgument(0);
            ticket.setId(99L);
            return 1;
        });

        // Ordinary applicants have no resource processing permission.
        doThrow(new AssertionError("Submission must not request approval/execution permission"))
            .when(dataAuth).checkResAuth(anyString(), anyString(), anyLong(), any(), anyString(), any());
    }

    @After
    public void tearDown() { service.stop(); }

    @Test
    public void mappingOwnershipMismatchRejectsBeforeTicketOrTaskIsInserted() {
        doThrow(new ErrorMessageException("mapping ownership mismatch")).when(ownership).requireMapping(eq(pair), any());
        try {
            service.acceptSubmit(PUID, UID, request("PROD_DML", "VIA_RELEASE"));
            fail("Expected ownership rejection");
        } catch (ErrorMessageException expected) {
            verify(approvals.approvalMapper(), never()).insert(any(DmApprovalDO.class));
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
            verify(groups.stmtMapper(), never()).insert(any(DmTicketDbStmtDO.class));
        }
    }

    @Test
    public void productionDmlWithDefaultRouteIsAcceptedWithoutProcessingPermission() {
        assertAccepted(request("PROD_DML", null), 20L, "prod_db");
    }

    @Test
    public void productionDmlViaReleaseIsAcceptedWithoutProcessingPermission() {
        assertAccepted(request("PROD_DML", "VIA_RELEASE"), 20L, "prod_db");
    }

    /**
     * Production datasources grant nobody direct access, so a production DML application is
     * authorized through the pair's PRE side. Requiring the PROD datasource itself would reject
     * exactly the applicants the ticket workflow exists for.
     */
    @Test
    public void productionDmlIsAuthorizedThroughThePairPreSide() {
        when(dmResAuthService.listResByUserContainAnyAuth(eq(UID),
            eq(com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource))).thenReturn(List.of(10L));
        assertAccepted(request("PROD_DML", "DIRECT"), 20L, "prod_db");
    }

    /** The relaxation is tied to the production target: PRE changes still need the PRE datasource. */
    @Test
    public void preDdlStillRequiresThePreSideDatasource() {
        when(dmResAuthService.listResByUserContainAnyAuth(eq(UID),
            eq(com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource))).thenReturn(List.of(20L));
        assertRejected(request("PRE_DDL", "DIRECT"));
    }

    /**
     * A mapping without a PRE side leaves the applicant nothing to prove access on, so production
     * DML against it is rejected rather than silently skipping the access check.
     */
    @Test
    public void productionDmlWithoutPreSideMappingIsRejected() {
        pair.setPreDsId(null);
        pair.setPreDbName(null);
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void preDdlIsAcceptedWithoutProcessingPermission() {
        assertAccepted(request("PRE_DDL", "DIRECT"), 10L, "pre_db");
    }

    @Test
    public void foreignTenantDatasourceIsRejectedBeforePersistence() {
        prodDs.setUid("other-tenant");
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void datasourceWithoutAnyAuthorizationIsRejectedBeforePersistence() {
        when(dmResAuthService.listResByUserContainAnyAuth(eq(UID),
            eq(com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource)))
            .thenReturn(java.util.Collections.emptyList());
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void disabledMappingIsRejectedBeforePersistence() {
        pair.setStatus("DISABLED");
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void disabledTicketConfigurationIsStillRejected() {
        when(envParams.querySqlTicketInfoParam(PUID, 200L)).thenReturn(
            DmEnvParamTicketDesVO.builder().openTicket(false).type(ApprovalType.External.name()).build());
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void missingDingtalkIdentityIsStillRejected() {
        applicant.setDingtalkUserId(null);
        assertRejected(request("PROD_DML", "DIRECT"));
    }

    @Test
    public void deletingFirstInitialGroupUpdatesPayloadAndTicketMetadata() {
        GovTicketV2ResubmitFO revision = initialRevision();
        var remove = new GovTicketV2ResubmitFO.GroupInput();
        remove.setGroupId(7L); remove.setDeleted(true);
        var edit = new GovTicketV2ResubmitFO.GroupInput();
        edit.setGroupId(8L); edit.setSqlContent("UPDATE remaining SET n=2;");
        revision.setGroups(List.of(remove, edit));
        service.acceptRevision(PUID, UID, revision, false);
        verify(groups.stmtMapper()).deleteById(7L);
        ArgumentCaptor<DmGovSubmissionTaskDO> task = ArgumentCaptor.forClass(DmGovSubmissionTaskDO.class);
        verify(tasks).insert(task.capture());
        var payload = JsonUtils.toObj(task.getValue().getPayload(), GovTicketV2SubmitFO.class);
        assertEquals(1, payload.getGroups().size());
        assertEquals(Long.valueOf(2L), payload.getGroups().get(0).getPairId());
        assertEquals(edit.getSqlContent(), payload.getGroups().get(0).getSqlContent());
        ArgumentCaptor<DmApprovalDO> ticket = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvals.approvalMapper()).updateById(ticket.capture());
        assertEquals(Long.valueOf(20L), ticket.getValue().getBindDsId());
        assertEquals("/prod/remaining_db", ticket.getValue().getTargetInfo());
        assertEquals(List.of("200", "20", "remaining_db"), ticket.getValue().getLevels());
        assertEquals(edit.getSqlContent(), ticket.getValue().getRawSql());
        assertEquals(List.of(2L), JsonUtils.toObj(ticket.getValue().getTicketInfo(), ApprovalMO.class).getPairIds());
        verifyNoInteractions(dataAuth);
    }

    @Test
    public void deletingEveryGroupIsRejectedBeforeAnyWrites() {
        var revision = initialRevision();
        var first = new GovTicketV2ResubmitFO.GroupInput(); first.setGroupId(7L); first.setDeleted(true);
        var second = new GovTicketV2ResubmitFO.GroupInput(); second.setGroupId(8L); second.setDeleted(true);
        revision.setGroups(List.of(first, second));
        assertRevisionRejected(revision, UID, true);
    }

    @Test
    public void initialDeletionRejectsOtherApplicantsAndForeignGroups() {
        var revision = initialRevision();
        var remove = new GovTicketV2ResubmitFO.GroupInput(); remove.setGroupId(7L); remove.setDeleted(true);
        revision.setGroups(List.of(remove));
        assertRevisionRejected(revision, "other-applicant");
        when(groups.stmtMapper().queryById(7L)).thenReturn(new DmTicketDbStmtDO());
        assertRevisionRejected(revision, UID);
    }

    @Test
    public void initialDeletionRejectsGroupsWithExecutionModels() {
        var revision = initialRevision();
        var remove = new GovTicketV2ResubmitFO.GroupInput(); remove.setGroupId(7L); remove.setDeleted(true);
        revision.setGroups(List.of(remove));
        groups.stmtMapper().queryById(7L).setExecutionModelVersion(2);
        assertRevisionRejected(revision, UID);
    }

    @Test
    public void deletionIsRejectedOutsideInitialPrecheckFailure() {
        var revision = initialRevision();
        var remove = new GovTicketV2ResubmitFO.GroupInput(); remove.setGroupId(7L); remove.setDeleted(true);
        remove.setReplacementSql("UPDATE users SET active=1 WHERE id=7;");
        remove.setExpectedRevision(1); remove.setResumeFromUnitId("unit-1");
        revision.setGroups(List.of(remove));
        var ticket = approvals.approvalMapper().selectByIdForUpdate(99L);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        assertRevisionRejected(revision, UID);
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        assertRevisionRejected(revision, UID);
    }

    @Test
    public void executionRevisionWithoutReplacementUnitsIsRejectedBeforeEnqueue() {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(99L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        ApprovalMO mo = new ApprovalMO(); mo.setTicketType("PROD_DML");
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);

        DmTicketDbStmtDO group = new DmTicketDbStmtDO();
        group.setId(7L); group.setTicketId(99L); group.setExecStatus("FAILED"); group.setExecutionModelVersion(2);
        when(groups.stmtMapper().queryById(7L)).thenReturn(group);

        DmSqlExecutionPlanDO plan = new DmSqlExecutionPlanDO();
        plan.setRevision(1);
        when(states.findRevisionPlanForGroup(7L)).thenReturn(plan);
        SqlExecutionViewVO view = new SqlExecutionViewVO();
        view.setResumeFromUnitId("unit-1"); view.setUnits(List.of());
        when(states.view(plan)).thenReturn(view);

        var input = new GovTicketV2ResubmitFO.GroupInput();
        input.setGroupId(7L); input.setExpectedRevision(1); input.setResumeFromUnitId("unit-1");
        input.setReplacementSql("UPDATE users SET active=1 WHERE id=7;");
        var revision = new GovTicketV2ResubmitFO(); revision.setTicketId(99L); revision.setGroups(List.of(input));

        try {
            service.acceptRevision(PUID, UID, revision, false);
            fail("A revision that omits replacementUnits must be rejected before enqueue");
        } catch (ErrorMessageException expected) {
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
        }
    }

    @Test
    public void partialBatchFailureRevisionIsRefusedWithTypedReasonBeforeEnqueue() {
        String runtime = "[{\"segIdx\":1,\"type\":\"DML_BATCH\",\"status\":\"FAILED\",\"stmtIndex\":1,"
            + "\"summary\":{\"batchesDone\":1}}]";
        // the group has NO model-2 boundary yet: the typed refusal must win over the generic
        // execution-state guard, which is exactly the M4f indistinguishable-1001 defect
        assertUnsafeBatchRevisionRejected(runtime, false,
            DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE.name(), 1L));
    }

    @Test
    public void unresolvedBatchRevisionIsRefusedWithTypedReasonBeforeEnqueue() {
        String runtime = "[{\"segIdx\":1,\"type\":\"DML_BATCH\",\"status\":\"FAILED\",\"stmtIndex\":1,"
            + "\"summary\":{\"batchesDone\":3,\"unresolvedIntent\":true}}]";
        assertUnsafeBatchRevisionRejected(runtime, true,
            DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED.name()));
    }

    private void assertUnsafeBatchRevisionRejected(String runtime, boolean model2, String expectedMessage) {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(99L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        ApprovalMO mo = new ApprovalMO(); mo.setTicketType("PROD_DML");
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);

        DmTicketDbStmtDO group = new DmTicketDbStmtDO();
        group.setId(7L); group.setTicketId(99L); group.setExecStatus("FAILED");
        group.setExecSegments(runtime);
        if (model2) group.setExecutionModelVersion(2);
        when(groups.stmtMapper().queryById(7L)).thenReturn(group);

        var input = new GovTicketV2ResubmitFO.GroupInput();
        input.setGroupId(7L);
        var revision = new GovTicketV2ResubmitFO(); revision.setTicketId(99L); revision.setGroups(List.of(input));

        try {
            service.acceptRevision(PUID, UID, revision, false);
            fail("An unsafe batch revision must be rejected synchronously");
        } catch (ErrorMessageException expected) {
            assertEquals(expectedMessage, expected.getMessage());
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
            verify(states, never()).revise(anyLong(), anyInt(), anyString(), any(), any(), anyString());
        }
    }

    @Test
    public void forceSkipPrecheckRequeuesTheFailedSubmitWithTheForceMarker() {
        DmApprovalDO ticket = failedPrecheckTicket();
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var previous = new DmGovSubmissionTaskDO();
        previous.setKind("SUBMIT"); previous.setStatus("FAILED"); previous.setOperatorUid(UID);
        previous.setPayload(JsonUtils.toJson(request("PRE_DDL", "DIRECT")));
        when(tasks.latestForTicket(99L)).thenReturn(previous);

        service.forceSkipPrecheck(PUID, PUID, 99L, "approved out-of-band");

        assertEquals(ApprovalStatus.PRECHECK_PENDING, ticket.getTicketStatus());
        ArgumentCaptor<DmGovSubmissionTaskDO> queued = ArgumentCaptor.forClass(DmGovSubmissionTaskDO.class);
        verify(tasks).insert(queued.capture());
        assertEquals("SUBMIT_FORCE", queued.getValue().getKind());
        assertEquals(previous.getPayload(), queued.getValue().getPayload());
        verify(events.eventMapper()).insert(any(com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO.class));
    }

    @Test
    public void forceSkipPrecheckRequiresMaintainerForANonPrimaryOperator() {
        DmApprovalDO ticket = failedPrecheckTicket();
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        DmAuthUserDO operator = new DmAuthUserDO();
        operator.setMaintainer(false);
        when(auth.userMapper().queryByUid("other")).thenReturn(operator);

        try {
            service.forceSkipPrecheck(PUID, "other", 99L, "reason");
            fail("A non-maintainer must not force a precheck");
        } catch (ErrorMessageException expected) {
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
        }
    }

    @Test
    public void adminRetrySubmissionRejectsAnAliveTask() {
        DmApprovalDO ticket = failedPrecheckTicket();
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var running = new DmGovSubmissionTaskDO();
        running.setKind("SUBMIT"); running.setStatus("RUNNING");
        when(tasks.latestForTicket(99L)).thenReturn(running);

        try {
            service.adminRetrySubmission(PUID, PUID, 99L);
            fail("Only a FAILED latest attempt may be retried");
        } catch (ErrorMessageException expected) {
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
        }
    }

    @Test
    public void abortPrecheckCancelsTheAliveTaskAndFailsTheTicket() {
        DmApprovalDO ticket = failedPrecheckTicket();
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var running = new DmGovSubmissionTaskDO();
        running.setId(55L); running.setKind("SUBMIT"); running.setStatus("RUNNING");
        when(tasks.latestForTicket(99L)).thenReturn(running);

        service.abortPrecheck(PUID, PUID, 99L, "stuck in the queue");

        assertEquals(ApprovalStatus.PRECHECK_FAILED, ticket.getTicketStatus());
        verify(approvals.approvalMapper()).updateById(ticket);
        verify(tasks).cancel(55L, "stuck in the queue");
        verify(events.eventMapper()).insert(any(com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO.class));
    }

    @Test
    public void abortPrecheckRejectsATicketThatIsNotPending() {
        DmApprovalDO ticket = failedPrecheckTicket();
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var failed = new DmGovSubmissionTaskDO();
        failed.setId(55L); failed.setKind("SUBMIT"); failed.setStatus("FAILED");
        when(tasks.latestForTicket(99L)).thenReturn(failed);

        try {
            service.abortPrecheck(PUID, PUID, 99L, "reason");
            fail("Only a pending precheck can be aborted");
        } catch (ErrorMessageException expected) {
            verify(tasks, never()).cancel(anyLong(), anyString());
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
        }
    }

    @Test
    public void adminRetrySubmissionReenqueuesASupersededAttempt() {
        DmApprovalDO ticket = failedPrecheckTicket();
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var superseded = new DmGovSubmissionTaskDO();
        superseded.setKind("SUBMIT_FORCE"); superseded.setStatus("SUPERSEDED"); superseded.setOperatorUid(UID);
        superseded.setPayload(JsonUtils.toJson(request("PRE_DDL", "DIRECT")));
        when(tasks.latestForTicket(99L)).thenReturn(superseded);

        service.adminRetrySubmission(PUID, PUID, 99L);

        ArgumentCaptor<DmGovSubmissionTaskDO> queued = ArgumentCaptor.forClass(DmGovSubmissionTaskDO.class);
        verify(tasks).insert(queued.capture());
        assertEquals("SUBMIT_FORCE", queued.getValue().getKind());
        assertEquals(superseded.getPayload(), queued.getValue().getPayload());
        verify(events.eventMapper()).insert(any(com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO.class));
    }

    @Test
    public void abortPrecheckResolvesATicketLeftByASupersededTask() {
        DmApprovalDO ticket = failedPrecheckTicket();
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var superseded = new DmGovSubmissionTaskDO();
        superseded.setId(55L); superseded.setKind("SUBMIT_FORCE"); superseded.setStatus("SUPERSEDED");
        when(tasks.latestForTicket(99L)).thenReturn(superseded);

        service.abortPrecheck(PUID, PUID, 99L, "wedged");

        assertEquals(ApprovalStatus.PRECHECK_FAILED, ticket.getTicketStatus());
        verify(approvals.approvalMapper()).updateById(ticket);
        verify(tasks).cancel(55L, "wedged");
    }

    @Test
    public void forceSkipPrecheckRequeuesASupersededInitialSubmit() {
        DmApprovalDO ticket = failedPrecheckTicket();
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var superseded = new DmGovSubmissionTaskDO();
        superseded.setKind("SUBMIT"); superseded.setStatus("SUPERSEDED"); superseded.setOperatorUid(UID);
        superseded.setPayload(JsonUtils.toJson(request("PRE_DDL", "DIRECT")));
        when(tasks.latestForTicket(99L)).thenReturn(superseded);

        service.forceSkipPrecheck(PUID, PUID, 99L, "recover wedged submission");

        assertEquals(ApprovalStatus.PRECHECK_PENDING, ticket.getTicketStatus());
        ArgumentCaptor<DmGovSubmissionTaskDO> queued = ArgumentCaptor.forClass(DmGovSubmissionTaskDO.class);
        verify(tasks).insert(queued.capture());
        assertEquals("SUBMIT_FORCE", queued.getValue().getKind());
        assertEquals(superseded.getPayload(), queued.getValue().getPayload());
    }

    private DmApprovalDO failedPrecheckTicket() {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(99L);
        ticket.setPrimaryUid(PUID);
        ticket.setOwnerUid(UID);
        ticket.setApproBiz(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_CHANGE);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_FAILED);
        return ticket;
    }

    private GovTicketV2ResubmitFO initialRevision() {
        var original = request("PROD_DML", "DIRECT");
        var secondInput = new GovTicketV2SubmitFO.GroupInput();
        secondInput.setPairId(2L); secondInput.setSqlContent("UPDATE remaining SET n=1;");
        original.setGroups(List.of(original.getGroups().get(0), secondInput));
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(99L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_FAILED);
        ApprovalMO mo = new ApprovalMO(); mo.setPairIds(List.of(1L, 2L));
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        when(approvals.approvalMapper().selectByIdForUpdate(99L)).thenReturn(ticket);
        var task = new DmGovSubmissionTaskDO();
        task.setKind("SUBMIT"); task.setStatus("FAILED"); task.setPayload(JsonUtils.toJson(original));
        when(tasks.latestForTicket(99L)).thenReturn(task);
        var first = new DmTicketDbStmtDO();
        first.setId(7L); first.setTicketId(99L); first.setPairId(1L); first.setDsId(10L); first.setDbName("original_db");
        var second = new DmTicketDbStmtDO();
        second.setId(8L); second.setTicketId(99L); second.setPairId(2L); second.setDsId(20L); second.setDbName("remaining_db");
        when(groups.stmtMapper().queryById(7L)).thenReturn(first);
        when(groups.stmtMapper().queryById(8L)).thenReturn(second);
        when(groups.stmtMapper().queryByTicketId(99L)).thenReturn(List.of(first, second));
        var revision = new GovTicketV2ResubmitFO(); revision.setTicketId(99L);
        return revision;
    }

    private void assertRevisionRejected(GovTicketV2ResubmitFO input, String uid) {
        assertRevisionRejected(input, uid, false);
    }

    /**
     * Deleting every group still clears the previous verdicts first: the submit was about to replace
     * that SQL, so the clearance is not part of the rejected write set.
     */
    private void assertRevisionRejected(GovTicketV2ResubmitFO input, String uid, boolean verdictsCleared) {
        try {
            service.acceptRevision(PUID, uid, input, false);
            fail("Invalid revisions must be rejected");
        } catch (ErrorMessageException expected) {
            verify(groups.stmtMapper(), never()).deleteById(anyLong());
            if (!verdictsCleared) {
                verify(groups.stmtMapper(), never()).updateById(any(DmTicketDbStmtDO.class));
            }
            verify(approvals.approvalMapper(), never()).updateById(any(DmApprovalDO.class));
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
        }
    }

    private void assertAccepted(GovTicketV2SubmitFO input, long dsId, String dbName) {
        assertEquals(Long.valueOf(99L), service.acceptSubmit(PUID, UID, input).getTicketId());
        ArgumentCaptor<DmApprovalDO> ticket = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvals.approvalMapper()).insert(ticket.capture());
        assertEquals(ApprovalStatus.PRECHECK_PENDING, ticket.getValue().getTicketStatus());
        assertEquals(UID, ticket.getValue().getOwnerUid());
        ArgumentCaptor<DmTicketDbStmtDO> group = ArgumentCaptor.forClass(DmTicketDbStmtDO.class);
        verify(groups.stmtMapper()).insert(group.capture());
        assertEquals(Long.valueOf(dsId), group.getValue().getDsId());
        assertEquals(dbName, group.getValue().getDbName());
        assertEquals("PENDING", group.getValue().getExecStatus());
        ArgumentCaptor<DmGovSubmissionTaskDO> task = ArgumentCaptor.forClass(DmGovSubmissionTaskDO.class);
        verify(tasks).insert(task.capture());
        assertEquals("SUBMIT", task.getValue().getKind());
        assertEquals(UID, task.getValue().getOperatorUid());
        verifyNoInteractions(dataAuth);
    }

    private void assertRejected(GovTicketV2SubmitFO input) {
        try {
            service.acceptSubmit(PUID, UID, input);
            fail("Invalid submissions must still be rejected");
        } catch (ErrorMessageException expected) {
            verify(approvals.approvalMapper(), never()).insert(any(DmApprovalDO.class));
            verify(groups.stmtMapper(), never()).insert(any(DmTicketDbStmtDO.class));
            verify(tasks, never()).insert(any(DmGovSubmissionTaskDO.class));
        }
    }

    private GovTicketV2SubmitFO request(String type, String mode) {
        GovTicketV2SubmitFO input = new GovTicketV2SubmitFO();
        input.setProjectGroupId(11L);
        input.setTicketTitle("Governed SQL change");
        input.setDescription("Change reviewed through the approval workflow");
        input.setTicketType(type); input.setApprovalMode(mode);
        GovTicketV2SubmitFO.GroupInput group = new GovTicketV2SubmitFO.GroupInput();
        group.setPairId(1L); group.setSqlContent("UPDATE users SET active = 1 WHERE id = 7;");
        input.setGroups(List.of(group));
        return input;
    }
}
