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

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.model.fo.ticket.DmQueryAutoExecFO;
import com.clougence.clouddm.console.web.service.governance.GovExecutionGuardService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthRoleMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.utils.JsonUtils;

/**
 * skipTask / canceledSkipTask wiring test (touchpoint #5).
 * <p>
 * P5: the legacy {@code assertNotGovernanceProd} guard is now a no-op (legacy PROD governance
 * tickets no longer exist). The guard is mocked to throw here so this test still pins the
 * <b>wiring</b> — the guard is called in the correct position (after ownership check, before
 * engine delegation) for both {@code skipTask} and {@code canceledSkipTask}.
 */
public class ApprovalControlSkipContinueTest {

    private ApprovalControlServiceImpl service;

    private ApprovalDal           approvalDal;
    private DmApprovalMapper      approvalMapper;
    private AuthDal               authDal;
    private DmAuthUserMapper      userMapper;
    private DmAuthRoleMapper      roleMapper;
    private GovExecutionGuardService govExecutionGuardService;
    private AutoExecService       autoExecService;

    private static final String PUID     = "puid-001";
    private static final String UID      = "uid-001";
    private static final long   TICKET_ID = 100L;
    private static final long   TASK_ID   = 200L;
    private static final String BIZ_ID    = "biz-001";

    @Before
    public void setUp() {
        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        authDal = mock(AuthDal.class);
        userMapper = mock(DmAuthUserMapper.class);
        roleMapper = mock(DmAuthRoleMapper.class);
        govExecutionGuardService = mock(GovExecutionGuardService.class);
        autoExecService = mock(AutoExecService.class);

        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        when(authDal.userMapper()).thenReturn(userMapper);
        when(authDal.roleMapper()).thenReturn(roleMapper);

        service = new ApprovalControlServiceImpl();
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "govExecutionGuardService", govExecutionGuardService);
        ReflectionTestUtils.setField(service, "autoExecService", autoExecService);

        // checkJobOperationEnable: primary account short-circuits to true
        DmAuthUserDO user = new DmAuthUserDO();
        user.setUid(UID);
        user.setAccountType(AccountType.PRIMARY_ACCOUNT);
        when(userMapper.queryByUid(UID)).thenReturn(user);
        // roleMapper.selectById is called before the PRIMARY_ACCOUNT short-circuit;
        // returning a minimal role avoids NPE on the unmocked roleMapper path
        com.clougence.clouddm.platform.dal.model.auth.DmAuthRoleDO role
            = new com.clougence.clouddm.platform.dal.model.auth.DmAuthRoleDO();
        role.setRoleAuthLabels(java.util.List.of());
        when(roleMapper.selectById(any())).thenReturn(role);
    }

    // ======= skipTask =======

    @Test(expected = ErrorMessageException.class)
    public void skipTask_prodGovernanceTicket_throwsBeforeEngine() {
        DmApprovalDO ticket = buildProdGovTicket();
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(ticket);
        doThrow(new ErrorMessageException("PROD governance tickets do not allow skip/continue"))
            .when(govExecutionGuardService).assertNotGovernanceProd(ticket);

        DmQueryAutoExecFO fo = buildFO();
        service.skipTask(PUID, UID, fo);

        verify(autoExecService, never()).skipTask(any(), anyLong());
    }

    @Test
    public void skipTask_nonGovernanceTicket_delegatesToEngine() {
        DmApprovalDO ticket = buildNonGovTicket();
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(ticket);
        // assertNotGovernanceProd is a no-op (no throw)

        DmQueryAutoExecFO fo = buildFO();
        service.skipTask(PUID, UID, fo);

        verify(govExecutionGuardService).assertNotGovernanceProd(ticket);
        verify(autoExecService).skipTask(BIZ_ID, TASK_ID);
    }

    // ======= canceledSkipTask (continueTask) =======

    @Test(expected = ErrorMessageException.class)
    public void canceledSkipTask_prodGovernanceTicket_throwsBeforeEngine() {
        DmApprovalDO ticket = buildProdGovTicket();
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(ticket);
        doThrow(new ErrorMessageException("PROD governance tickets do not allow skip/continue"))
            .when(govExecutionGuardService).assertNotGovernanceProd(ticket);

        DmQueryAutoExecFO fo = buildFO();
        service.canceledSkipTask(PUID, UID, fo);

        verify(autoExecService, never()).continueTask(any(), anyLong());
    }

    @Test
    public void canceledSkipTask_nonGovernanceTicket_delegatesToEngine() {
        DmApprovalDO ticket = buildNonGovTicket();
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(ticket);

        DmQueryAutoExecFO fo = buildFO();
        service.canceledSkipTask(PUID, UID, fo);

        verify(govExecutionGuardService).assertNotGovernanceProd(ticket);
        verify(autoExecService).continueTask(BIZ_ID, TASK_ID);
    }

    @Test
    public void skipTask_readOnlyDatasourceGrantCannotControlAnotherUsersJob() {
        DmAuthUserDO subAccount = new DmAuthUserDO();
        subAccount.setUid(UID);
        subAccount.setAccountType(AccountType.SUB_ACCOUNT);
        subAccount.setParentId(1L);
        when(userMapper.queryByUid(UID)).thenReturn(subAccount);

        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(TICKET_ID);
        ticket.setBizId(BIZ_ID);
        ticket.setOwnerUid("owner");
        ticket.setPrimaryUid(PUID);
        ticket.setBindDsId(10L);
        ticket.setTargetInfo("/inst/db");
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(ticket);

        com.clougence.clouddm.platform.dal.model.auth.RsAuthPersonObj person =
            new com.clougence.clouddm.platform.dal.model.auth.RsAuthPersonObj();
        person.setUid(UID);
        person.setResAuthLabel(java.util.List.of(
            com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel.DM_DAUTH_QUERY));
        when(userMapper.queryApproPerson(any(), anyLong(), any(), any())).thenReturn(java.util.List.of(person));

        try {
            service.skipTask(PUID, UID, buildFO());
            fail("a read-only datasource grant controlled another user's execution job");
        } catch (ErrorMessageException expected) {
            // expected: only DM_DAUTH_TICKET (processing authority) may skip/continue/end
        }
        verify(autoExecService, never()).skipTask(any(), anyLong());
    }

    // ======= helpers =======

    // ==================== C10 detail assembly (task 10-14, design D5 + red line 4) ====================

    private com.clougence.clouddm.console.web.model.vo.ticket.DmQueryTicketVO queryDetailWith(
            com.clougence.clouddm.platform.dal.model.approval.RecoveryType persisted,
            Boolean generatedFlag, String rollBackSql) {
        DmApprovalDO head = new DmApprovalDO();
        head.setId(TICKET_ID);
        head.setBizId(BIZ_ID);
        head.setApproBiz(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_QUERY);
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(head);

        DmApprovalDO detail = new DmApprovalDO();
        detail.setId(TICKET_ID);
        detail.setBizId(BIZ_ID);
        detail.setContentType(com.clougence.clouddm.platform.dal.model.approval.SqlContentType.INLINE);
        detail.setRecoveryType(persisted);
        detail.setRollBackSql(rollBackSql);
        ApprovalMO mo = new ApprovalMO();
        mo.setRollBackSqlGenerated(generatedFlag);
        detail.setTicketInfo(JsonUtils.toJson(mo));
        when(approvalMapper.queryByBizIdWithoutRawSql(BIZ_ID)).thenReturn(detail);

        com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalProcessActivityMapper activityMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalProcessActivityMapper.class);
        when(activityMapper.queryByTicketId(TICKET_ID)).thenReturn(java.util.Collections.emptyList());
        when(approvalDal.activityMapper()).thenReturn(activityMapper);

        com.clougence.clouddm.console.web.model.fo.ticket.DmQueryTicketDetailFO fo
            = new com.clougence.clouddm.console.web.model.fo.ticket.DmQueryTicketDetailFO();
        fo.setTicketId(TICKET_ID);
        return service.queryTicketDetail(PUID, fo);
    }

    @Test
    public void c10_detail_persistedGrade_passesThrough_verifiedConstantFalse() {
        var vo = queryDetailWith(
            com.clougence.clouddm.platform.dal.model.approval.RecoveryType.TRANSACTION,
            Boolean.TRUE, "-- 系统自动生成…");
        assertEquals("TRANSACTION", vo.getRecoveryType());
        // red line 4: the honesty flag is a read-time CONSTANT — no recovery_verified column exists
        assertEquals(Boolean.FALSE, vo.getRecoveryVerified());
    }

    @Test
    public void c10_detail_stockNullColumn_derivedAtReadTime_neverWrittenBack() {
        // stock row: column NULL + generated=true → read-time derivation to BACKUP_TEMPLATE
        var vo = queryDetailWith(null, Boolean.TRUE, "-- 系统自动生成…CREATE TABLE `t_bak_x` AS SELECT…");
        assertEquals("BACKUP_TEMPLATE", vo.getRecoveryType());
        assertEquals(Boolean.FALSE, vo.getRecoveryVerified());
        // the derivation NEVER writes back (推荐 a — no UPDATE of any shape on the read path)
        verify(approvalMapper, never()).updateById(any(DmApprovalDO.class));
    }

    @Test
    public void c10_detail_stockUserMaterial_derivesCompensationSql() {
        var vo = queryDetailWith(null, Boolean.FALSE, "DELETE FROM t WHERE id=1;");
        assertEquals("COMPENSATION_SQL", vo.getRecoveryType());
    }

    @Test
    public void c10_detail_missingGeneratedFlag_honestlyUnspecified() {
        // pre-09-17 stock: ticket_info without the rollBackSqlGenerated key → null flag → UNSPECIFIED
        // even when material exists (the source is ambiguous — never guess)
        var vo = queryDetailWith(null, null, "DELETE FROM t WHERE id=1;");
        assertEquals("UNSPECIFIED", vo.getRecoveryType());
        verify(approvalMapper, never()).updateById(any(DmApprovalDO.class));
    }

    private DmQueryAutoExecFO buildFO() {
        DmQueryAutoExecFO fo = new DmQueryAutoExecFO();
        fo.setTicketId(TICKET_ID);
        fo.setTaskId(TASK_ID);
        return fo;
    }

    private DmApprovalDO buildProdGovTicket() {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(TICKET_ID);
        ticket.setBizId(BIZ_ID);
        ticket.setOwnerUid(UID);
        ticket.setPrimaryUid(PUID);
        ApprovalMO mo = new ApprovalMO();
        // P5: legacy PROD governance fields removed from ApprovalMO.
        // The guard is mocked to throw here, so the ticket content is irrelevant — this pins the wiring
        // (assertNotGovernanceProd called before engine delegation) for both skipTask and canceledSkipTask.
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        return ticket;
    }

    private DmApprovalDO buildNonGovTicket() {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(TICKET_ID);
        ticket.setBizId(BIZ_ID);
        ticket.setOwnerUid(UID);
        ticket.setPrimaryUid(PUID);
        return ticket;
    }
}
