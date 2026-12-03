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
    @Mock private NamingDao namingDao;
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
