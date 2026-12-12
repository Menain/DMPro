package com.clougence.clouddm.console.web.service.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketSubmitFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2SubmitVO;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.console.web.service.govticket.GovSubmissionService;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;

public class GovOpenApiAccountResolutionTest {
    private static final String PUID = "9999999999999999";
    private GovOpenApiServiceImpl service;
    private DmAuthUserMapper users;
    private ProdReleaseService releases;
    private DmAuthUserDO applicant;

    @Before
    public void setUp() {
        service = new GovOpenApiServiceImpl();
        users = mock(DmAuthUserMapper.class);
        releases = mock(ProdReleaseService.class);
        var auth = mock(AuthDal.class);
        when(auth.userMapper()).thenReturn(users);
        ReflectionTestUtils.setField(service, "authDal", auth);
        ReflectionTestUtils.setField(service, "prodReleaseService", releases);
        ReflectionTestUtils.setField(service, "prodReleaseDal", mock(ProdReleaseDal.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.setField(service, "approvalDal", mock(com.clougence.clouddm.platform.dal.access.ApprovalDal.class,
            RETURNS_DEEP_STUBS));
        when(releases.createRelease(anyString(), anyString(), any(ProdReleaseCreateFO.class), eq(true))).thenReturn(21L);
        applicant = new DmAuthUserDO();
        applicant.setUid("8259827896219037");
        applicant.setAccount("applicant-account");
        applicant.setParentId(7L);
        when(users.queryBySubAccount(applicant.getAccount())).thenReturn(applicant);
        var primary = new DmAuthUserDO();
        primary.setId(7L);
        primary.setUid(PUID);
        when(users.queryById(7L)).thenReturn(primary);
    }

    /** JUnit 4.12 has no assertThrows; keep the assertion local instead of bumping the pinned version. */
    private static void assertThrows(Class<? extends Throwable> type, Runnable action) {
        try {
            action.run();
        } catch (Throwable actual) {
            if (type.isInstance(actual)) return;
            fail("Expected " + type.getSimpleName() + " but got " + actual);
            return;
        }
        fail("Expected " + type.getSimpleName() + " but nothing was thrown");
    }

    private DbChangeReleaseCreateFO form(String account) {
        var form = new DbChangeReleaseCreateFO();
        form.setCreatorAccount(account);
        form.setTicketIds(java.util.List.of(12L, 51L));
        return form;
    }

    @Test
    public void dingtalkMappedApplicantResolvesThroughParentRowRatherThanParentIdAsUid() {
        when(users.queryByDingtalkUserId(PUID, "ding-applicant")).thenReturn(applicant);
        String account = service.resolveDingtalkApplicantAccount(PUID, "ding-applicant");
        var result = service.createRelease(PUID, "ops-user", form(account));
        assertEquals(Long.valueOf(21L), result.getReleaseId());
        verify(users).queryById(7L);
        verify(releases).createRelease(eq(PUID), eq(applicant.getUid()), any(ProdReleaseCreateFO.class), eq(true));
    }

    @Test
    public void primaryAccountResolvesWithoutParentLookup() {
        applicant.setParentId(null);
        applicant.setUid(PUID);
        service.createRelease(PUID, "ops-user", form(applicant.getAccount()));
        verify(users, never()).queryById(anyLong());
        verify(releases).createRelease(eq(PUID), eq(PUID), any(ProdReleaseCreateFO.class), eq(true));
    }

    @Test
    public void crossTenantSubAccountIsRejectedWithoutCreatingRelease() {
        assertThrows(ErrorMessageException.class, () -> service.createRelease("other-tenant", "ops-user", form(applicant.getAccount())));
        verifyNoInteractions(releases);
    }

    @Test
    public void missingParentIsRejectedWithoutCreatingRelease() {
        when(users.queryById(7L)).thenReturn(null);
        assertThrows(ErrorMessageException.class, () -> service.createRelease(PUID, "ops-user", form(applicant.getAccount())));
        verifyNoInteractions(releases);
    }

    @Test
    public void foreignPrimaryAccountIsRejectedWithoutCreatingRelease() {
        applicant.setParentId(null);
        assertThrows(ErrorMessageException.class, () -> service.createRelease(PUID, "ops-user", form(applicant.getAccount())));
        verifyNoInteractions(releases);
    }

    @Test
    public void unknownAccountIsRejectedWithoutCreatingRelease() {
        assertThrows(ErrorMessageException.class, () -> service.createRelease(PUID, "ops-user", form("unknown-account")));
        verifyNoInteractions(releases);
    }

    @Test
    public void absentApplicantKeepsAuthenticatedServiceAccountFallback() {
        service.createRelease(PUID, "ops-user", form(""));
        verifyNoInteractions(users);
        verify(releases).createRelease(eq(PUID), eq("ops-user"), any(ProdReleaseCreateFO.class), eq(true));
    }

    // ==================== tickets/submit ownerAccount (optional, 2026-12-06) ====================

    private DbChangeTicketSubmitFO submitForm(String ownerAccount) {
        var form = new DbChangeTicketSubmitFO();
        form.setOwnerAccount(ownerAccount);
        form.setTicketType("PRE_DDL");
        form.setTicketTitle("t");
        form.setProjectGroupId(3L);
        var group = new DbChangeTicketSubmitFO.GroupInput();
        group.setPairId(5L);
        group.setSqlContent("ALTER TABLE t ADD COLUMN c INT;");
        form.setGroups(java.util.List.of(group));
        return form;
    }

    private GovSubmissionService submissionsMock() {
        var submissions = mock(GovSubmissionService.class);
        var acceptVO = new GovTicketV2SubmitVO();
        acceptVO.setTicketId(100L);
        acceptVO.setTicketType("PRE_DDL");
        when(submissions.acceptSubmit(anyString(), anyString(), any())).thenReturn(acceptVO);
        ReflectionTestUtils.setField(service, "submissions", submissions);
        return submissions;
    }

    @Test
    public void submitWithoutOwnerAccountUsesTheAkAccount() {
        var submissions = submissionsMock();
        service.submitTicket(PUID, "ak-user-uid", submitForm(null));
        verifyNoInteractions(users);
        verify(submissions).acceptSubmit(eq(PUID), eq("ak-user-uid"), any());
    }

    @Test
    public void submitWithoutOwnerAccountTreatsBlankAsAbsent() {
        var submissions = submissionsMock();
        service.submitTicket(PUID, "ak-user-uid", submitForm("  "));
        verifyNoInteractions(users);
        verify(submissions).acceptSubmit(eq(PUID), eq("ak-user-uid"), any());
    }

    @Test
    public void submitWithOwnerAccountStillResolvesAndTenantChecks() {
        var submissions = submissionsMock();
        service.submitTicket(PUID, "ak-user-uid", submitForm(applicant.getAccount()));
        verify(users).queryBySubAccount(applicant.getAccount());
        verify(submissions).acceptSubmit(eq(PUID), eq(applicant.getUid()), any());
    }

    @Test
    public void submitWithCrossTenantOwnerAccountIsRejected() {
        var submissions = submissionsMock();
        assertThrows(ErrorMessageException.class,
            () -> service.submitTicket("other-tenant", "ak-user-uid", submitForm(applicant.getAccount())));
        verifyNoInteractions(submissions);
    }
}
