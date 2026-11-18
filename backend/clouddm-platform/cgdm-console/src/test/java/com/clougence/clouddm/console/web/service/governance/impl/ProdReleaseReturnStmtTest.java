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
package com.clougence.clouddm.console.web.service.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.GovReturnNotifyService;
import com.clougence.clouddm.console.web.component.governance.PrecheckConclusion;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnStmtFO;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.dbchange.DmDbChangeEventMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSchemaMapper;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;

/**
 * Tests for ProdReleaseServiceImpl.returnStmt (layer 2 release stmt return-for-revision):
 * - FAILED stmt return succeeds: six-step sequence (delete job, delete stmt, delete schema,
 *   source ticket REVISION + group FAILED, event, aggregation)
 * - SUCCESS stmt rejected
 * - Active job rejected
 * - Aggregation: remaining all SUCCESS -> DONE; still EXECUTING -> no-op
 * - Idempotent: same ticket multi-stmt return
 * - Event uses real uid (NOT SYSTEM)
 */
public class ProdReleaseReturnStmtTest {

    private ProdReleaseServiceImpl  service;
    private ProdReleaseDal           prodReleaseDal;
    private DmProdReleaseMapper      releaseMapper;
    private DmProdReleaseStmtMapper  stmtMapper;
    private DmProdReleaseStmtSchemaMapper schemaMapper;
    private TicketDbStmtDal          ticketDbStmtDal;
    private DmTicketDbStmtMapper     ticketStmtMapper;
    private ApprovalDal              approvalDal;
    private DmApprovalMapper         approvalMapper;
    private ApprovalStateService    approvalStateService;
    private AutoExecService          autoExecService;
    private DbChangeEventDal       dbChangeEventDal;
    private DmDbChangeEventMapper    eventMapper;
    private ExecutionDal            execDal;
    private DmExecAutoJobMapper      autoJobMapper;
    private ProdReleaseStateMachine  releaseStateMachine;

    private static final String PUID = "puid-001";
    private static final String UID  = "uid-001";

    @Before
    public void setUp() {
        service = new ProdReleaseServiceImpl();
        var authDal = mock(com.clougence.clouddm.platform.dal.access.AuthDal.class, RETURNS_DEEP_STUBS);
        var operator = new com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO(); operator.setMaintainer(true);
        when(authDal.userMapper().queryByUid(UID)).thenReturn(operator);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "sqlUnitJobAdapter",
            mock(com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter.class));

        // Set up DmTeamUtils static executionDal
        com.clougence.clouddm.platform.dal.access.ExecutionDal staticExecDal
            = mock(com.clougence.clouddm.platform.dal.access.ExecutionDal.class);
        com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper staticJobMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper.class);
        com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper staticTaskMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper.class);
        when(staticExecDal.autoJobMapper()).thenReturn(staticJobMapper);
        when(staticExecDal.autoTaskMapper()).thenReturn(staticTaskMapper);
        when(staticJobMapper.queryByBizId(anyString())).thenReturn(null);
        when(staticTaskMapper.queryByBizId(anyString())).thenReturn(null);
        ReflectionTestUtils.setField(DmTeamUtils.class, "executionDal", staticExecDal);

        prodReleaseDal = mock(ProdReleaseDal.class);
        releaseMapper = mock(DmProdReleaseMapper.class);
        stmtMapper = mock(DmProdReleaseStmtMapper.class);
        when(stmtMapper.queryByReleaseIdForUpdate(anyLong())).thenAnswer(call -> stmtMapper.queryByReleaseId(call.getArgument(0)));
        when(stmtMapper.queryByIdForUpdate(anyLong())).thenAnswer(call -> stmtMapper.queryById(call.getArgument(0)));
        schemaMapper = mock(DmProdReleaseStmtSchemaMapper.class);
        when(prodReleaseDal.releaseMapper()).thenReturn(releaseMapper);
        when(prodReleaseDal.stmtMapper()).thenReturn(stmtMapper);
        when(prodReleaseDal.schemaMapper()).thenReturn(schemaMapper);
        // ADR-013 M1: frozen segment manifest mapper (returnStmt cascade delete)
        when(prodReleaseDal.segmentMapper()).thenReturn(mock(
            com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper.class));

        ticketDbStmtDal = mock(TicketDbStmtDal.class);
        ticketStmtMapper = mock(DmTicketDbStmtMapper.class);
        when(ticketDbStmtDal.stmtMapper()).thenReturn(ticketStmtMapper);

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalMapper.selectByIdForUpdate(anyLong())).thenAnswer(invocation -> approvalMapper.queryById(invocation.getArgument(0)));
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);

        approvalStateService = mock(ApprovalStateService.class);
        autoExecService = mock(AutoExecService.class);

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);
        when(eventMapper.insert(any(DmDbChangeEventDO.class))).thenReturn(1);

        execDal = mock(ExecutionDal.class);
        autoJobMapper = mock(DmExecAutoJobMapper.class);
        when(execDal.autoJobMapper()).thenReturn(autoJobMapper);

        releaseStateMachine = mock(ProdReleaseStateMachine.class);

        // Mock DS / auth / precheck / diff
        DataSourceDal dsDal = mock(DataSourceDal.class);
        DmProdReleaseStmtSchemaMapper prodSchemaMapper = schemaMapper;
        ReleaseSchemaPrecheckService releaseSchemaPrecheckService = mock(ReleaseSchemaPrecheckService.class);
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(PrecheckConclusion.pass());
        ReleaseSchemaDiffService releaseSchemaDiffService = mock(ReleaseSchemaDiffService.class);
        when(releaseSchemaDiffService.diff(any())).thenReturn(PrecheckConclusion.pass());

        ReflectionTestUtils.setField(service, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(service, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(service, "autoExecService", autoExecService);
        ReflectionTestUtils.setField(service, "releaseStateMachine", releaseStateMachine);
        ReflectionTestUtils.setField(service, "execDal", execDal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "releaseSchemaPrecheckService", releaseSchemaPrecheckService);
        ReflectionTestUtils.setField(service, "releaseSchemaDiffService", releaseSchemaDiffService);

        // v2: IM notification service (mocked — all tests set sourceTicket ownerUid=UID so notify is skipped)
        GovReturnNotifyService govReturnNotifyService = mock(GovReturnNotifyService.class);
        ReflectionTestUtils.setField(service, "govReturnNotifyService", govReturnNotifyService);
    }

    @Test
    public void durableReturnRetainsOriginalSnapshotAndApproval() {
        var stmt = buildReleaseStmt(600L, 610L, "FAILED", 200L, 100L);
        when(stmtMapper.queryById(600L)).thenReturn(stmt);
        when(releaseMapper.selectByIdForUpdate(610L)).thenReturn(buildRelease(610L, ProdReleaseStatus.PARTIAL_FAILED));
        var source = new DmApprovalDO(); source.setPrimaryUid(PUID); source.setOwnerUid(UID);
        when(approvalMapper.queryById(100L)).thenReturn(source);
        when(stmtMapper.queryByReleaseIdForUpdate(610L)).thenReturn(List.of(stmt));
        when(releaseStateMachine.transit(610L, Set.of(ProdReleaseStatus.PARTIAL_FAILED), ProdReleaseStatus.REVISING)).thenReturn(true);
        var adapter = (com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter)
            ReflectionTestUtils.getField(service, "sqlUnitJobAdapter");
        var plan = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO();
        plan.setStatus("FAILED");
        when(adapter.forRelease(stmt)).thenReturn(plan);
        var states = mock(com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService.class);
        var view = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO();
        var failed = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO(); failed.setStatus("FAILED");
        view.setUnits(List.of(failed)); when(states.view(plan)).thenReturn(view);
        ReflectionTestUtils.setField(service, "sqlExecutionStates", states);
        var fo = new ProdReleaseReturnStmtFO(); fo.setStmtId(600L); fo.setReason("fix SQL");
        service.returnStmt(PUID, UID, fo);
        verify(stmtMapper).updateExecStatus(600L, "REVISION", "fix SQL");
        verify(stmtMapper, never()).deleteByStmtId(anyLong());
        verify(schemaMapper, never()).deleteByReleaseStmtId(anyLong());
        verifyNoInteractions(approvalStateService, autoExecService, ticketStmtMapper);
    }

    @Test(expected = ErrorMessageException.class)
    public void applicantCannotReturnWhileAnotherDatabaseIsExecuting() {
        var stmt = buildReleaseStmt(600L, 610L, "FAILED", 200L, 100L);
        var running = buildReleaseStmt(601L, 610L, "EXECUTING", 201L, 101L);
        when(stmtMapper.queryById(600L)).thenReturn(stmt);
        when(stmtMapper.queryByReleaseIdForUpdate(610L)).thenReturn(List.of(stmt, running));
        when(releaseMapper.selectByIdForUpdate(610L)).thenReturn(buildRelease(610L, ProdReleaseStatus.PARTIAL_FAILED));
        var source = new DmApprovalDO(); source.setPrimaryUid(PUID); source.setOwnerUid(UID);
        when(approvalMapper.queryById(100L)).thenReturn(source);
        var adapter = (com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter) ReflectionTestUtils.getField(service, "sqlUnitJobAdapter");
        var plan = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO(); plan.setStatus("FAILED");
        when(adapter.forRelease(stmt)).thenReturn(plan);
        var states = mock(com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService.class);
        var view = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO();
        var failed = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO(); failed.setStatus("FAILED");
        view.setUnits(List.of(failed)); when(states.view(plan)).thenReturn(view);
        ReflectionTestUtils.setField(service, "sqlExecutionStates", states);
        var fo = new ProdReleaseReturnStmtFO(); fo.setStmtId(600L); fo.setReason("too early");
        service.returnStmt(PUID, UID, fo);
    }

    @Test
    public void legacyReturnIsRejectedAndNeverReopensTheFinishedSourceTicket() {
        long stmtId = 600L;
        long releaseId = 610L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED", 200L, 100L);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(buildRelease(releaseId, ProdReleaseStatus.EXECUTING));
        when(autoJobMapper.queryByDependOnReleaseStmtId(stmtId)).thenReturn(null);

        ProdReleaseReturnStmtFO fo = new ProdReleaseReturnStmtFO();
        fo.setStmtId(stmtId);
        fo.setReason("fix SQL text");
        try {
            service.returnStmt(PUID, UID, fo);
            fail("Expected legacy return rejection");
        } catch (ErrorMessageException expected) {
            // the release never writes back to the source ticket
        }

        verifyNoInteractions(ticketStmtMapper);
        verify(approvalStateService, never()).updateApprovalStatus(anyLong(), any(), any());
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
    }

    @Test
    public void returnStmt_successStmt_throws() {
        long stmtId = 601L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 611L, "SUCCESS", 201L, 101L);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(611L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(611L)).thenReturn(release);

        ProdReleaseReturnStmtFO fo = new ProdReleaseReturnStmtFO();
        fo.setStmtId(stmtId);
        try {
            service.returnStmt(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
        verify(stmtMapper, never()).deleteByStmtId(anyLong());
    }

    @Test
    public void returnStmt_executingStmt_throws() {
        long stmtId = 602L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 612L, "EXECUTING", 202L, 102L);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(612L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(612L)).thenReturn(release);

        ProdReleaseReturnStmtFO fo = new ProdReleaseReturnStmtFO();
        fo.setStmtId(stmtId);
        try {
            service.returnStmt(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
    }

    @Test
    public void returnStmt_activeJob_throws() {
        long stmtId = 603L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 613L, "EXECUTING", 203L, 103L);
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(613L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(613L)).thenReturn(release);

        DmExecAutoJobDO activeJob = mock(DmExecAutoJobDO.class);
        when(activeJob.getStatus()).thenReturn(AutoExecJobStatus.EXECUTING);
        when(activeJob.getBizId()).thenReturn("job-biz-603");
        when(autoJobMapper.queryByDependOnReleaseStmtId(stmtId)).thenReturn(activeJob);

        ProdReleaseReturnStmtFO fo = new ProdReleaseReturnStmtFO();
        fo.setStmtId(stmtId);
        try {
            service.returnStmt(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
        verify(stmtMapper, never()).deleteByStmtId(anyLong());
    }

    // ==================== helpers ====================

    private DmProdReleaseDO buildRelease(long id, ProdReleaseStatus status) {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setId(id);
        release.setReleaseNo("REL-" + id);
        release.setStatus(status.name());
        release.setPrimaryUid(PUID);
        release.setCreatorUid(UID);
        return release;
    }

    private DmProdReleaseStmtDO buildReleaseStmt(long id, long releaseId, String execStatus,
                                                 long sourceStmtId, long sourceTicketId) {
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(id);
        stmt.setReleaseId(releaseId);
        stmt.setProdDsId(10L);
        stmt.setProdDbName("prod_db");
        stmt.setSeq(1);
        stmt.setSqlContent("CREATE TABLE t(id int);");
        stmt.setHash("some-hash");
        stmt.setSourceStmtId(sourceStmtId);
        stmt.setSourceTicketId(sourceTicketId);
        stmt.setExecutionKey("exec-key-" + id);
        stmt.setExecStatus(execStatus);
        return stmt;
    }
}
