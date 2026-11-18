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
package com.clougence.clouddm.console.web.service.govticket;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;
import com.clougence.clouddm.console.web.component.governance.TicketSegmentService;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;

public class GovTicketAdminRepairServiceTest {

    private static final String PUID = "puid";

    private GovTicketAdminRepairService service;
    private DmApprovalDO                ticket;
    private DmTicketDbStmtMapper        groups;
    private DmProdReleaseStmtMapper     releaseStmts;
    private ApprovalStateService        approvalState;
    private GovTicketV2Service          tickets;
    private DmTicketDbStmtDO            done;
    private DmTicketDbStmtDO            failed;

    @Before
    public void setUp() {
        service = new GovTicketAdminRepairService();
        ApprovalDal approvalDal = mock(ApprovalDal.class);
        DmApprovalMapper approvals = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvals);
        ticket = new DmApprovalDO();
        ticket.setId(100L); ticket.setBizId("biz-100"); ticket.setPrimaryUid(PUID);
        ticket.setApproBiz(ApprovalBiz.DM_CHANGE); ticket.setTicketStatus(ApprovalStatus.EXEC_FAIL);
        when(approvals.selectByIdForUpdate(100L)).thenReturn(ticket);
        TicketDbStmtDal ticketDal = mock(TicketDbStmtDal.class);
        groups = mock(DmTicketDbStmtMapper.class);
        when(ticketDal.stmtMapper()).thenReturn(groups);
        done = group(1L, "SUCCESS");
        failed = group(2L, "FAILED");
        when(groups.queryByTicketId(100L)).thenReturn(List.of(done, failed));
        when(groups.queryById(2L)).thenReturn(failed);
        ProdReleaseDal releaseDal = mock(ProdReleaseDal.class);
        releaseStmts = mock(DmProdReleaseStmtMapper.class);
        when(releaseDal.stmtMapper()).thenReturn(releaseStmts);
        approvalState = mock(ApprovalStateService.class);
        tickets = mock(GovTicketV2Service.class);
        ReflectionTestUtils.setField(service, "authDal", mock(AuthDal.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDal);
        ReflectionTestUtils.setField(service, "prodReleaseDal", releaseDal);
        ReflectionTestUtils.setField(service, "execDal", mock(ExecutionDal.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.setField(service, "dbChangeEventDal", mock(DbChangeEventDal.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.setField(service, "sqlUnitJobAdapter", mock(SqlUnitJobAdapter.class));
        ReflectionTestUtils.setField(service, "sqlExecutionStates", mock(SqlExecutionStateService.class));
        ReflectionTestUtils.setField(service, "approvalStateService", approvalState);
        ReflectionTestUtils.setField(service, "ticketSegmentService", mock(TicketSegmentService.class));
        ReflectionTestUtils.setField(service, "autoExecService", mock(AutoExecService.class));
        ReflectionTestUtils.setField(service, "govTicketV2Service", tickets);
    }

    @Test
    public void finishedTicketIsLockedForEveryAction() {
        ticket.setTicketStatus(ApprovalStatus.FINISHED);
        for (String action : List.of("RETRY", "DONE", "CANCELLED")) {
            assertRejected(() -> service.repairTicket(PUID, PUID, 100L, action, "stuck"));
        }
        assertRejected(() -> service.repairGroup(PUID, PUID, 2L, "SUCCESS", "stuck"));
        verifyNoInteractions(approvalState, tickets);
        verify(groups, never()).updateExecStatus(anyLong(), anyString(), any());
    }

    @Test
    public void mergedGroupsBelongToTheReleaseExceptRestoringCompletion() {
        when(releaseStmts.countBySourceStmtIds(anyList())).thenReturn(1);
        assertRejected(() -> service.repairGroup(PUID, PUID, 2L, "RETRY", "stuck"));
        assertRejected(() -> service.repairTicket(PUID, PUID, 100L, "CANCELLED", "stuck"));
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        service.repairTicket(PUID, PUID, 100L, "DONE", "reopened by an old release return");
        verify(groups).updateExecStatus(2L, "SUCCESS", null);
        verify(groups, never()).updateExecStatus(eq(1L), anyString(), any());
        verify(approvalState).completeExecution("biz-100");
    }

    @Test
    public void groupRetryLeavesTheGroupStoppedAndUsesTheNormalRetryEntry() {
        service.repairGroup(PUID, PUID, 2L, "RETRY", "worker lost");
        verify(groups).updateExecStatus(2L, "FAILED", "worker lost");
        verify(tickets).retryGroup(PUID, PUID, 2L);
    }

    private DmTicketDbStmtDO group(long id, String status) {
        DmTicketDbStmtDO group = new DmTicketDbStmtDO();
        group.setId(id); group.setTicketId(100L); group.setExecStatus(status);
        return group;
    }

    private void assertRejected(Runnable action) {
        try {
            action.run();
            fail("Expected rejection");
        } catch (ErrorMessageException expected) {
            // rejected
        }
    }
}
