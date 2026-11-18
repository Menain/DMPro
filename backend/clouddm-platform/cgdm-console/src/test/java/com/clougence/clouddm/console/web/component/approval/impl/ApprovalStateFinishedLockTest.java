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
package com.clougence.clouddm.console.web.component.approval.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.stream.Stream;

import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalHandler;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;

/** An executed governance ticket is a durable fact: nothing may move it out of FINISHED. */
public class ApprovalStateFinishedLockTest {

    private ApprovalStateServiceImpl service;
    private DmApprovalMapper         approvalMapper;
    private DmApprovalDO             ticket;

    @Before
    public void setUp() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ApprovalHandler> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenAnswer(invocation -> Stream.empty());
        service = new ApprovalStateServiceImpl(provider);
        ApprovalDal approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ticket = new DmApprovalDO();
        ticket.setId(100L);
        ticket.setApproBiz(ApprovalBiz.DM_CHANGE);
        ticket.setTicketStatus(ApprovalStatus.FINISHED);
        when(approvalMapper.queryById(100L)).thenReturn(ticket);
    }

    @Test
    public void finishedGovernanceTicketCannotBeReopened() {
        try {
            service.updateApprovalStatus(100L, ApprovalStatus.REVISION, "Release stmt returned for revision");
            fail("Expected the finished ticket to stay locked");
        } catch (ErrorMessageException expected) {
            // locked
        }
        verify(approvalMapper, never()).updateStatusByEnum(anyLong(), any(), any());
    }

    @Test
    public void repeatedFinishAndUnfinishedTicketsStillUpdate() {
        service.updateApprovalStatus(100L, ApprovalStatus.FINISHED, null);
        ticket.setTicketStatus(ApprovalStatus.EXEC_FAIL);
        service.updateApprovalStatus(100L, ApprovalStatus.REVISION, null);
        verify(approvalMapper, times(2)).updateStatusByEnum(eq(100L), any(), any());
    }
}
