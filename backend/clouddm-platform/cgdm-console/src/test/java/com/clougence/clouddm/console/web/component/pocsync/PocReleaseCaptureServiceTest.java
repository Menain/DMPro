/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.pocsync;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncBindingMapper;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;

public class PocReleaseCaptureServiceTest {

    private PocReleaseCaptureService service;
    private DmPocReleaseStmtMapper      releaseStmtMapper;
    private DmPocReleaseMapper          releaseMapper;
    private DmPocSyncBindingMapper      bindingMapper;
    private DmApprovalMapper            approvalMapper;

    @Before
    public void setUp() {
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(
            new MybatisConfiguration(), "poc");
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseStmtDO.class);
        TableInfoHelper.initTableInfo(assistant, DmPocSyncBindingDO.class);
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseDO.class);
        service = new PocReleaseCaptureService();
        PocSyncDal dal = mock(PocSyncDal.class);
        releaseStmtMapper = mock(DmPocReleaseStmtMapper.class);
        releaseMapper = mock(DmPocReleaseMapper.class);
        bindingMapper = mock(DmPocSyncBindingMapper.class);
        when(dal.releaseStmtMapper()).thenReturn(releaseStmtMapper);
        when(dal.releaseMapper()).thenReturn(releaseMapper);
        when(dal.bindingMapper()).thenReturn(bindingMapper);

        ApprovalDal approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);

        ReflectionTestUtils.setField(service, "pocSyncDal", dal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
    }

    @Test
    public void capture_preDdlAppendsToOpenTicket() {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setId(10L);
        release.setPrimaryUid("p1");
        release.setProjectGroupId(9L);
        release.setProjectGroupName("Group A");

        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(100L);
        stmt.setReleaseId(10L);
        stmt.setSourceTicketId(500L);
        stmt.setProdDsId(11L);
        stmt.setProdDbName("orders");
        stmt.setSqlContent("ALTER TABLE t ADD COLUMN a int");
        stmt.setHash("hash");

        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setTicketInfo("{\"ticketType\":\"PRE_DDL\"}");
        when(approvalMapper.queryById(500L)).thenReturn(ticket);

        DmPocSyncBindingDO binding = new DmPocSyncBindingDO();
        binding.setId(3L);
        when(bindingMapper.selectList(any())).thenReturn(List.of(binding));

        when(releaseStmtMapper.selectOne(any())).thenReturn(null);
        DmPocReleaseDO open = new DmPocReleaseDO();
        open.setId(30L);
        open.setReleaseNo("POC-20261204-1200");
        when(releaseMapper.selectOne(any())).thenReturn(open);

        service.captureQuietly(release, stmt);

        verify(releaseStmtMapper, times(1)).insert(any(DmPocReleaseStmtDO.class));
    }

    @Test
    public void capture_ignoresProdDmlTicket() {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setPrimaryUid("p1");
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(101L);
        stmt.setSourceTicketId(501L);
        stmt.setSqlContent("UPDATE t SET a=1");

        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setTicketInfo("{\"ticketType\":\"PROD_DML\"}");
        when(approvalMapper.queryById(501L)).thenReturn(ticket);

        service.captureQuietly(release, stmt);

        verifyNoInteractions(bindingMapper);
        verify(releaseStmtMapper, never()).insert(any(DmPocReleaseStmtDO.class));
    }
}