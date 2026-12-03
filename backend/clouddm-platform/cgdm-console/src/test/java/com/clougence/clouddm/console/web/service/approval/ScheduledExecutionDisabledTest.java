/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.console.web.service.approval;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.schedule.ApprovalTaskScheduler;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService;
import com.clougence.clouddm.console.web.constants.DmConfirmActionType;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.fo.ticket.DmAutoExecConfigFO;
import com.clougence.clouddm.console.web.model.fo.ticket.DmConfirmTicketFO;
import com.clougence.clouddm.console.web.service.governance.GovExecutionGuardService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ObjectCacheDao;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthRoleMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecType;

/**
 * Scheduled execution (SPECIFY_TIME) is removed: execution is triggered by the external execute
 * command or by an operator choosing immediate execution. A new SPECIFY_TIME confirm is rejected
 * SYNCHRONOUSLY at the entry (both the human and SYSTEM copies — 双副本同改契约), the ticket stays
 * WAIT_CONFIRM, and the operator re-picks IMMEDIATE or MANUAL_EXEC.
 * <p>
 * Preserved faces: IMMEDIATE proceeds unchanged; MANUAL_EXEC builds no executor and terminates the
 * ticket; a REFUSE carrying a stale SPECIFY_TIME config is never blocked. Historical SPECIFY_TIME
 * jobs already in {@code dm_exec_auto_job} are drained by the dispatcher and are not covered here.
 */
public class ScheduledExecutionDisabledTest {

    private ApprovalControlServiceImpl service;

    private DmApprovalMapper         approvalMapper;
    private ApprovalStateService     approvalStateService;
    private ApprovalFlowService      approvalFlowService;
    private ApprovalTaskScheduler    approvalTaskScheduler;

    private static final long   TICKET_ID = 900L;
    private static final String BIZ_ID    = "ticket-biz-900";
    private static final String PUID      = "puid-001";
    private static final String UID       = "uid-001";
    private static final long   BIND_DS   = 20L;

    private DmApprovalDO rdpTicket;
    private DmApprovalDO dmTicket;

    @Before
    public void setUp() {
        service = new ApprovalControlServiceImpl();

        // DmTeamUtils static executionDal (nextExecJobBizId generator)
        ExecutionDal staticExecDal = mock(ExecutionDal.class);
        DmExecAutoJobMapper staticJobMapper = mock(DmExecAutoJobMapper.class);
        DmExecAutoTaskMapper staticTaskMapper = mock(DmExecAutoTaskMapper.class);
        when(staticExecDal.autoJobMapper()).thenReturn(staticJobMapper);
        when(staticExecDal.autoTaskMapper()).thenReturn(staticTaskMapper);
        when(staticJobMapper.queryByBizId(anyString())).thenReturn(null);
        when(staticTaskMapper.queryByBizId(anyString())).thenReturn(null);
        ReflectionTestUtils.setField(com.clougence.clouddm.console.web.util.DmTeamUtils.class, "executionDal", staticExecDal);

        ApprovalDal approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        when(authDal.roleMapper()).thenReturn(mock(DmAuthRoleMapper.class));
        TicketDbStmtDal ticketDbStmtDal = mock(TicketDbStmtDal.class);
        approvalStateService = mock(ApprovalStateService.class);
        approvalFlowService = mock(ApprovalFlowService.class);
        approvalTaskScheduler = mock(ApprovalTaskScheduler.class);
        when(approvalTaskScheduler.submitControlTask(anyLong(), any())).thenReturn(true);

        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(service, "autoExecService", mock(AutoExecService.class));
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(service, "approvalFlowService", approvalFlowService);
        ReflectionTestUtils.setField(service, "approvalService", mock(ApprovalService.class));
        ReflectionTestUtils.setField(service, "govExecutionGuardService", mock(GovExecutionGuardService.class));
        ReflectionTestUtils.setField(service, "schemaSnapshotService", mock(SchemaSnapshotService.class));
        ReflectionTestUtils.setField(service, "approvalTaskScheduler", approvalTaskScheduler);
        ReflectionTestUtils.setField(service, "objectCacheDao", mock(ObjectCacheDao.class));
        ReflectionTestUtils.setField(service, "txManager",
            mock(org.springframework.transaction.PlatformTransactionManager.class));

        // primary-account operator → checkJobOperationEnable passes without role lookups
        DmAuthUserDO user = new DmAuthUserDO();
        user.setUid(UID);
        user.setUsername("operator");
        user.setAccountType(AccountType.PRIMARY_ACCOUNT);
        when(userMapper.queryByUid(UID)).thenReturn(user);

        rdpTicket = ticket();
        dmTicket = ticket();
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(rdpTicket);
        when(approvalMapper.queryByBizId(BIZ_ID)).thenReturn(dmTicket);
        when(approvalMapper.selectByIdForUpdate(TICKET_ID)).thenReturn(rdpTicket);
    }

    // ==================== fixtures ====================

    private static DmApprovalDO ticket() {
        DmApprovalDO t = new DmApprovalDO();
        t.setId(TICKET_ID);
        t.setBizId(BIZ_ID);
        t.setPrimaryUid(PUID);
        t.setOwnerUid(UID);
        t.setApproBiz(ApprovalBiz.DM_CHANGE);
        t.setTicketStatus(ApprovalStatus.WAIT_CONFIRM);
        t.setBindDsId(BIND_DS);
        t.setLevels(List.of("1", String.valueOf(BIND_DS), "db"));
        return t;
    }

    private DmConfirmTicketFO confirmFo(AutoExecType execType) {
        DmAutoExecConfigFO config = new DmAutoExecConfigFO();
        config.setAutoExecType(execType);
        config.setEnableTransactional(false);
        config.setExecTime(execType == AutoExecType.SPECIFY_TIME ? System.currentTimeMillis() + 3600_000L : null);
        config.setSnapshot(false);
        DmConfirmTicketFO fo = new DmConfirmTicketFO();
        fo.setTicketId(TICKET_ID);
        fo.setConfirmActionType(DmConfirmActionType.CONFIRM);
        fo.setConfirmUid(UID);
        fo.setAutoExecConfig(config);
        return fo;
    }

    private static DmAutoExecConfigFO systemConfig(AutoExecType execType) {
        DmAutoExecConfigFO config = new DmAutoExecConfigFO();
        config.setAutoExecType(execType);
        config.setEnableTransactional(false);
        config.setExecTime(execType == AutoExecType.SPECIFY_TIME ? System.currentTimeMillis() + 3600_000L : null);
        return config;
    }

    private static String scheduleDisabledMessage() {
        return DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_SCHEDULE_EXECUTION_DISABLED.name());
    }

    // ==================== human confirm entry ====================

    @Test
    public void confirm_specifyTime_rejected_ticketStaysWaitConfirm() {
        try {
            service.confirmTicket(PUID, TICKET_ID, confirmFo(AutoExecType.SPECIFY_TIME));
            fail("expected the scheduled-execution rejection");
        } catch (ErrorMessageException expected) {
            assertEquals(scheduleDisabledMessage(), expected.getMessage());
        }
        // the rejection is synchronous and PRE-transition: no status write, no control task
        verify(approvalMapper, never()).updateStatusByEnum(anyLong(), any(), anyString());
        verify(approvalFlowService, never()).transitionTicketToTerminal(anyLong(), any(), anyString());
        verify(approvalTaskScheduler, never()).submitControlTask(anyLong(), any());
    }

    @Test
    public void confirm_immediate_proceeds() {
        assertNotNull(service.confirmTicket(PUID, TICKET_ID, confirmFo(AutoExecType.IMMEDIATE)));

        verify(approvalMapper).updateStatusByEnum(eq(TICKET_ID), eq(ApprovalStatus.WAIT_EXEC), anyString());
        verify(approvalTaskScheduler).submitControlTask(eq(TICKET_ID), any());
    }

    @Test
    public void confirm_manualExec_finishesWithoutExecutor() {
        service.confirmTicket(PUID, TICKET_ID, confirmFo(AutoExecType.MANUAL_EXEC));

        verify(approvalFlowService).transitionTicketToTerminal(eq(TICKET_ID), eq(ApprovalStatus.FINISHED), any());
        verify(approvalTaskScheduler, never()).submitControlTask(anyLong(), any());
    }

    @Test
    public void confirm_refuseWithStaleSpecifyTimeConfig_neverBlocked() {
        // a REFUSE must not be held hostage by a stale SPECIFY_TIME config
        DmConfirmTicketFO fo = confirmFo(AutoExecType.SPECIFY_TIME);
        fo.setConfirmActionType(DmConfirmActionType.REFUSE);

        service.confirmTicket(PUID, TICKET_ID, fo);

        verify(approvalFlowService).transitionTicketToTerminal(eq(TICKET_ID), eq(ApprovalStatus.REJECTED), any());
    }

    // ==================== SYSTEM copy (双副本同改契约) ====================

    @Test
    public void systemConfirm_specifyTime_rejected() {
        try {
            service.confirmTicketBySystem(TICKET_ID, systemConfig(AutoExecType.SPECIFY_TIME));
            fail("expected the SYSTEM copy to carry the identical rejection");
        } catch (ErrorMessageException expected) {
            assertEquals(scheduleDisabledMessage(), expected.getMessage());
        }
        verify(approvalMapper, never()).updateStatusByEnum(anyLong(), any(), anyString());
    }

    @Test
    public void systemConfirm_immediate_proceeds() {
        // today's SYSTEM callers pass IMMEDIATE by construction (auto-advance / open command)
        service.confirmTicketBySystem(TICKET_ID, systemConfig(AutoExecType.IMMEDIATE));

        verify(approvalMapper).updateStatusByEnum(eq(TICKET_ID), eq(ApprovalStatus.WAIT_EXEC), anyString());
        verify(approvalTaskScheduler).submitControlTask(eq(TICKET_ID), any());
    }

    // ==================== message key registration ====================

    @Test
    public void scheduleDisabledKey_resolvesNonEmpty() {
        String message = scheduleDisabledMessage();
        assertNotNull(message);
        assertTrue("the key must resolve to real copy, not the bare name",
            message.length() > 0 && !message.equals(I18nDmMsgKeys.GOV_TICKET_SCHEDULE_EXECUTION_DISABLED.name()));
    }
}