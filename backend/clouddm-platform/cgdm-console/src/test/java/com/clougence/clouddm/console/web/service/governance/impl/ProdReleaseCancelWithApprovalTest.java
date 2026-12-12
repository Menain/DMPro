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
package com.clougence.clouddm.console.web.service.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalProcessMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.mapper.dbchange.DmDbChangeEventMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSchemaMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;

/**
 * User-facing release cancellation (create-with-approval counterpart):
 * - creator / primary / maintainer may cancel; others are rejected
 * - APPROVING or APPROVED, approval WAIT_*, no execution history
 * - local three-step termination then best-effort DingTalk flows/cancel
 */
public class ProdReleaseCancelWithApprovalTest {

    private ProdReleaseServiceImpl       service;
    private ProdReleaseDal               prodReleaseDal;
    private DmProdReleaseMapper          releaseMapper;
    private DmProdReleaseStmtMapper      stmtMapper;
    private DmProdReleaseStmtSchemaMapper schemaMapper;
    private DmProdReleaseStmtSegmentMapper segmentMapper;
    private ApprovalDal                  approvalDal;
    private DmApprovalMapper             approvalMapper;
    private DmApprovalProcessMapper      processMapper;
    private ApprovalStateService         approvalStateService;
    private DbChangeEventDal             dbChangeEventDal;
    private DmDbChangeEventMapper        eventMapper;
    private ProdReleaseStateMachine      releaseStateMachine;
    private AuthDal                      authDal;
    private DmAuthUserMapper             userMapper;
    private DingBridgeOutboundService    dingBridgeOutboundService;

    private static final String PUID     = "puid-001";
    private static final String UID      = "uid-001";
    private static final String CREATOR  = "uid-creator";
    private static final long   RELEASE  = 500L;
    private static final long   APPROVAL = 600L;

    @Before
    public void setUp() {
        service = new ProdReleaseServiceImpl();

        prodReleaseDal = mock(ProdReleaseDal.class);
        releaseMapper = mock(DmProdReleaseMapper.class);
        stmtMapper = mock(DmProdReleaseStmtMapper.class);
        schemaMapper = mock(DmProdReleaseStmtSchemaMapper.class);
        segmentMapper = mock(DmProdReleaseStmtSegmentMapper.class);
        when(prodReleaseDal.releaseMapper()).thenReturn(releaseMapper);
        when(prodReleaseDal.stmtMapper()).thenReturn(stmtMapper);
        when(prodReleaseDal.schemaMapper()).thenReturn(schemaMapper);
        when(prodReleaseDal.segmentMapper()).thenReturn(segmentMapper);

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        processMapper = mock(DmApprovalProcessMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        when(approvalDal.processMapper()).thenReturn(processMapper);

        approvalStateService = mock(ApprovalStateService.class);

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);
        when(eventMapper.insert(any(DmDbChangeEventDO.class))).thenReturn(1);

        releaseStateMachine = mock(ProdReleaseStateMachine.class);

        authDal = mock(AuthDal.class);
        userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);

        dingBridgeOutboundService = mock(DingBridgeOutboundService.class);

        ReflectionTestUtils.setField(service, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(service, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(service, "releaseStateMachine", releaseStateMachine);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "dingBridgeOutboundService", dingBridgeOutboundService);
    }

    @Test
    public void cancel_creator_cancelsLocallyAndNotifiesBridge() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVING, ApprovalStatus.WAIT_APPROVAL);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        when(releaseStateMachine.transit(eq(RELEASE), anySet(), eq(ProdReleaseStatus.CANCELLED))).thenReturn(true);

        service.cancelReleaseWithApproval(PUID, CREATOR, RELEASE, "user cancelled");

        verify(approvalStateService).updateProcessStatus(eq(APPROVAL),
            eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalStage.APPROVAL),
            eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalProcessStatus.CLOSED), isNull());
        verify(approvalStateService).updateApprovalStatus(eq(APPROVAL), eq(ApprovalStatus.CANCELED), eq("user cancelled"));
        verify(releaseStateMachine).transit(eq(RELEASE), anySet(), eq(ProdReleaseStatus.CANCELLED));
        verify(stmtMapper).deleteByReleaseId(RELEASE);
        verify(schemaMapper).deleteByReleaseId(RELEASE);
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_CANCELLED".equals(e.getEventType())));
        verify(dingBridgeOutboundService).notifyCancelFlow(PUID, APPROVAL,
            DingBridgeOutboundService.REASON_LOCAL_CANCELED);
    }

    @Test
    public void cancel_primaryAccountAllowed() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVED, ApprovalStatus.WAIT_CONFIRM);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        when(releaseStateMachine.transit(eq(RELEASE), anySet(), eq(ProdReleaseStatus.CANCELLED))).thenReturn(true);

        service.cancelReleaseWithApproval(PUID, PUID, RELEASE, null);

        verify(approvalStateService).updateApprovalStatus(eq(APPROVAL), eq(ApprovalStatus.CANCELED), anyString());
        verify(dingBridgeOutboundService).notifyCancelFlow(PUID, APPROVAL,
            DingBridgeOutboundService.REASON_LOCAL_CANCELED);
    }

    @Test
    public void cancel_maintainerAllowed() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVING, ApprovalStatus.WAIT_APPROVAL);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        when(releaseStateMachine.transit(eq(RELEASE), anySet(), eq(ProdReleaseStatus.CANCELLED))).thenReturn(true);
        DmAuthUserDO operator = new DmAuthUserDO();
        operator.setMaintainer(true);
        when(userMapper.queryByUid(UID)).thenReturn(operator);

        service.cancelReleaseWithApproval(PUID, UID, RELEASE, "maintainer");

        verify(approvalStateService).updateApprovalStatus(eq(APPROVAL), eq(ApprovalStatus.CANCELED), eq("maintainer"));
        verify(dingBridgeOutboundService).notifyCancelFlow(PUID, APPROVAL,
            DingBridgeOutboundService.REASON_LOCAL_CANCELED);
    }

    @Test
    public void cancel_nonCreatorNonMaintainerRejected() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVING, ApprovalStatus.WAIT_APPROVAL);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        DmAuthUserDO operator = new DmAuthUserDO();
        operator.setMaintainer(false);
        when(userMapper.queryByUid(UID)).thenReturn(operator);

        try {
            service.cancelReleaseWithApproval(PUID, UID, RELEASE, null);
            fail("Expected permission rejection");
        } catch (ErrorMessageException expected) {
            // ok
        }

        verifyNoInteractions(approvalStateService);
        verify(releaseStateMachine, never()).transit(anyLong(), anySet(), any());
        verifyNoInteractions(dingBridgeOutboundService);
    }

    @Test
    public void cancel_crossTenantNotFound() {
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(null);

        try {
            service.cancelReleaseWithApproval(PUID, CREATOR, RELEASE, null);
            fail("Expected not-found");
        } catch (ErrorMessageException expected) {
            // ok
        }
        verifyNoInteractions(dingBridgeOutboundService);
    }

    @Test
    public void cancel_executionHistoryRejected() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVING, ApprovalStatus.WAIT_APPROVAL);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        when(eventMapper.hasReleaseExecutionHistory(RELEASE)).thenReturn(true);

        try {
            service.cancelReleaseWithApproval(PUID, CREATOR, RELEASE, null);
            fail("Expected termination rejection");
        } catch (ErrorMessageException expected) {
            // ok
        }
        verifyNoInteractions(approvalStateService);
        verifyNoInteractions(dingBridgeOutboundService);
    }

    @Test
    public void cancel_executingReleaseRejected() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.EXECUTING, ApprovalStatus.WAIT_EXEC);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);

        try {
            service.cancelReleaseWithApproval(PUID, CREATOR, RELEASE, null);
            fail("Expected status rejection");
        } catch (ErrorMessageException expected) {
            // ok
        }
        verifyNoInteractions(dingBridgeOutboundService);
    }

    // ==================== console entry dispatch ====================

    @Test
    public void consoleCancel_approvingRelease_usesApprovalPath() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.APPROVING, ApprovalStatus.WAIT_APPROVAL);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);
        when(releaseStateMachine.transit(eq(RELEASE), anySet(), eq(ProdReleaseStatus.CANCELLED))).thenReturn(true);

        service.cancelRelease(PUID, CREATOR, false, RELEASE, "console cancel");

        verify(approvalStateService).updateApprovalStatus(APPROVAL, ApprovalStatus.CANCELED, "console cancel");
        verify(dingBridgeOutboundService).notifyCancelFlow(PUID, APPROVAL,
            DingBridgeOutboundService.REASON_LOCAL_CANCELED);
    }

    @Test
    public void consoleCancel_executingReleaseRejected() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.EXECUTING, ApprovalStatus.WAIT_EXEC);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);

        try {
            service.cancelRelease(PUID, CREATOR, false, RELEASE, null);
            fail("Expected rejection after execution started");
        } catch (ErrorMessageException expected) {
            assertEquals("GOV_OPEN_RELEASE_TERMINATION_INVALID", expected.getErrorCode());
        }
        verifyNoInteractions(dingBridgeOutboundService);
    }

    @Test
    public void consoleCancel_returnedRelease_keepsLegacyAuthority() {
        DmProdReleaseDO release = buildRelease(ProdReleaseStatus.RETURNED, ApprovalStatus.CANCELED);
        when(releaseMapper.selectByIdForUpdate(RELEASE)).thenReturn(release);

        try {
            service.cancelRelease(PUID, CREATOR, false, RELEASE, null);
            fail("Applicant discarded a returned release from the console");
        } catch (ErrorMessageException expected) {
            assertEquals("GOV_RELEASE_CANCEL_EXTERNAL_AUTHORITY", expected.getErrorCode());
        }
        verifyNoInteractions(approvalStateService);
        verifyNoInteractions(dingBridgeOutboundService);
    }

    private DmProdReleaseDO buildRelease(ProdReleaseStatus status, ApprovalStatus approvalStatus) {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setId(RELEASE);
        release.setPrimaryUid(PUID);
        release.setCreatorUid(CREATOR);
        release.setApprovalId(APPROVAL);
        release.setStatus(status.name());

        DmApprovalDO approval = new DmApprovalDO();
        approval.setId(APPROVAL);
        approval.setPrimaryUid(PUID);
        approval.setApproBiz(ApprovalBiz.DM_PROD_RELEASE);
        approval.setTicketStatus(approvalStatus);
        when(approvalMapper.selectByIdForUpdate(APPROVAL)).thenReturn(approval);
        return release;
    }
}