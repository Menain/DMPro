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

import com.clougence.utils.JsonUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;

import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectMapper;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectGroupMapper;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectDO;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectGroupDO;
import org.junit.Before;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;

import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForBiz;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.component.governance.PrecheckConclusion;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO;
import com.clougence.clouddm.console.web.service.approval.ApprovalControlService;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.dbchange.DmDbChangeEventMapper;
import com.clougence.clouddm.platform.dal.mapper.dbpair.DmDbPairMapper;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSchemaMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;

/**
 * Tests for ProdReleaseServiceImpl covering:
 * a) createRelease source admission and independent releases on a shared production database
 * c) startExecution hash drift rejection + aggregation
 * d) handleRejected/handleCancelled delete rows (UK release)
 * e) retryReleaseStmt acceptance condition matrix
 */
public class ProdReleaseServiceImplTest {

    private ProdReleaseServiceImpl  service;
    private ProdReleaseDal           prodReleaseDal;
    private DmProdReleaseMapper      releaseMapper;
    private DmProdReleaseStmtMapper  stmtMapper;
    private TicketDbStmtDal          ticketDbStmtDal;
    private DmTicketDbStmtMapper     ticketStmtMapper;
    private ApprovalDal              approvalDal;
    private DmApprovalMapper         approvalMapper;
    private DbPairDal               dbPairDal;
    private DmDbPairMapper           pairMapper;
    private DataSourceDal            dsDal;
    private DmDsMapper               dsMapper;
    private ProdReleaseStateMachine  releaseStateMachine;
    private DmAuthServiceForBiz      dmAuthServiceForBiz;
    private AutoExecService          autoExecService;
    private ApprovalControlService   approvalControlService;
    private ApprovalStateService     approvalStateService;
    private DbChangeEventDal       dbChangeEventDal;
    private DmDbChangeEventMapper    eventMapper;
    private ReleaseSchemaPrecheckService releaseSchemaPrecheckService;
    private com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService releaseSchemaDiffService;
    private com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService schemaGateOverrideService;
    // ADR-013 M3: the frozen-manifest mapper (plan-drift gate reads) + the segment orchestrator
    private com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper segmentMapper;
    private com.clougence.clouddm.console.web.component.governance.ReleaseSegmentService releaseSegmentService;
    private com.clougence.clouddm.platform.dal.mapper.prodrelease.DmGovLedgerExclusionMapper ledgerExclusionMapper;

    private static final String PUID = "puid-001";
    private static final String UID  = "uid-001";

    private SqlUnitJobAdapter sqlUnitJobAdapter;

    @Before
    public void setUp() {
        service = new ProdReleaseServiceImpl();
        ReflectionTestUtils.setField(service, "dingBridgeOutboundService",
            mock(com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService.class));
        var authDal = mock(com.clougence.clouddm.platform.dal.access.AuthDal.class, RETURNS_DEEP_STUBS);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        sqlUnitJobAdapter = mock(SqlUnitJobAdapter.class);
        ReflectionTestUtils.setField(service, "sqlUnitJobAdapter", sqlUnitJobAdapter);
        ProjectOwnershipService ownershipService = new ProjectOwnershipService();
        DmGovProjectMapper ownershipProjectMapper = mock(DmGovProjectMapper.class);
        DmGovProjectGroupMapper ownershipGroupMapper = mock(DmGovProjectGroupMapper.class);
        DmGovProjectDO ownershipProject = new DmGovProjectDO();
        ownershipProject.setId(1L); ownershipProject.setName("灵启项目"); ownershipProject.setEnabled(true);
        DmGovProjectGroupDO ownershipGroup = new DmGovProjectGroupDO();
        ownershipGroup.setId(11L); ownershipGroup.setProjectId(1L); ownershipGroup.setName("产品线A"); ownershipGroup.setEnabled(true);
        when(ownershipProjectMapper.selectById(1L)).thenReturn(ownershipProject);
        when(ownershipGroupMapper.selectById(11L)).thenReturn(ownershipGroup);
        ReflectionTestUtils.setField(ownershipService, "projectMapper", ownershipProjectMapper);
        ReflectionTestUtils.setField(ownershipService, "groupMapper", ownershipGroupMapper);
        ReflectionTestUtils.setField(service, "ownershipService", ownershipService);


        // Set up DmTeamUtils static executionDal (required by nextExecJobBizId/nextExecTaskBizId)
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
        when(releaseMapper.selectByIdForUpdate(anyLong())).thenAnswer(call -> releaseMapper.queryById(call.getArgument(0)));
        stmtMapper = mock(DmProdReleaseStmtMapper.class);
        when(stmtMapper.queryByReleaseIdForUpdate(anyLong())).thenAnswer(call -> stmtMapper.queryByReleaseId(call.getArgument(0)));
        when(stmtMapper.queryByIdForUpdate(anyLong())).thenAnswer(call -> stmtMapper.queryById(call.getArgument(0)));
        when(prodReleaseDal.releaseMapper()).thenReturn(releaseMapper);
        when(prodReleaseDal.stmtMapper()).thenReturn(stmtMapper);
        // Sub-task A: schema mapper for freeze propagation
        DmProdReleaseStmtSchemaMapper prodSchemaMapper = mock(DmProdReleaseStmtSchemaMapper.class);
        when(prodReleaseDal.schemaMapper()).thenReturn(prodSchemaMapper);
        // ADR-013 M1: frozen segment manifest mapper (propagate + cascade deletes; M3: plan gate)
        segmentMapper = mock(
            com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtSegmentMapper.class);
        when(prodReleaseDal.segmentMapper()).thenReturn(segmentMapper);

        ticketDbStmtDal = mock(TicketDbStmtDal.class);
        ticketStmtMapper = mock(DmTicketDbStmtMapper.class);
        when(ticketDbStmtDal.stmtMapper()).thenReturn(ticketStmtMapper);
        // Sub-task A: ticket schema mapper for snapshot query during merge
        com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketStmtSchemaMapper ticketSchemaMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketStmtSchemaMapper.class);
        when(ticketDbStmtDal.schemaMapper()).thenReturn(ticketSchemaMapper);
        when(ticketSchemaMapper.queryByStmtId(anyLong())).thenReturn(java.util.Collections.emptyList());

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        when(approvalMapper.selectByIdForUpdate(anyLong())).thenAnswer(invocation -> approvalMapper.queryById(invocation.getArgument(0)));

        dbPairDal = mock(DbPairDal.class);
        pairMapper = mock(DmDbPairMapper.class);
        when(dbPairDal.pairMapper()).thenReturn(pairMapper);

        dsDal = mock(DataSourceDal.class);
        dsMapper = mock(DmDsMapper.class);
        when(dsDal.dsMapper()).thenReturn(dsMapper);

        releaseStateMachine = mock(ProdReleaseStateMachine.class);
        dmAuthServiceForBiz = mock(DmAuthServiceForBiz.class);
        autoExecService = mock(AutoExecService.class);
        // ADR-013 M2: createReleaseStmtJob now returns boolean (callerMustStart) — legacy null-plan
        // stmts return true so the caller's startJob fires (byte-identical to the pre-M2 shape).
        when(autoExecService.createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString()))
            .thenReturn(true);
        approvalControlService = mock(ApprovalControlService.class);
        approvalStateService = mock(ApprovalStateService.class);
        releaseSchemaPrecheckService = mock(ReleaseSchemaPrecheckService.class);
        // Default: precheck passes
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(PrecheckConclusion.pass());
        // Sub-task A: extractTables default (no tables → no shared detection)
        when(releaseSchemaPrecheckService.extractTables(anyString())).thenReturn(java.util.Collections.emptySet());
        // Sub-task A: diff service (default pass — no drift)
        releaseSchemaDiffService = mock(com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService.class);
        when(releaseSchemaDiffService.diff(any())).thenReturn(PrecheckConclusion.pass());
        // ADR-011: governed override consumption (default: nothing consumable → denials stand)
        schemaGateOverrideService = mock(com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.class);
        when(schemaGateOverrideService.findAndConsume(anyLong(), anyLong(), anyString(), any())).thenReturn(null);

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);
        when(eventMapper.insert(any(DmDbChangeEventDO.class))).thenReturn(1);

        // execDal for retryReleaseStmt's active-job check
        com.clougence.clouddm.platform.dal.access.ExecutionDal execDal
            = mock(com.clougence.clouddm.platform.dal.access.ExecutionDal.class);
        when(execDal.autoJobMapper()).thenReturn(staticJobMapper);

        ReflectionTestUtils.setField(service, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(service, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "dbPairDal", dbPairDal);
        ReflectionTestUtils.setField(service, "approvalControlService", approvalControlService);
        ReflectionTestUtils.setField(service, "releaseStateMachine", releaseStateMachine);
        ReflectionTestUtils.setField(service, "dmAuthServiceForBiz", dmAuthServiceForBiz);
        ReflectionTestUtils.setField(service, "autoExecService", autoExecService);
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(service, "releaseSchemaPrecheckService", releaseSchemaPrecheckService);
        ReflectionTestUtils.setField(service, "releaseSchemaDiffService", releaseSchemaDiffService);
        ReflectionTestUtils.setField(service, "schemaGateOverrideService", schemaGateOverrideService);
        ReflectionTestUtils.setField(service, "execDal", execDal);
        // ADR-013 M2: retryReleaseStmt delegates the segment reset to the release orchestrator
        releaseSegmentService = mock(com.clougence.clouddm.console.web.component.governance.ReleaseSegmentService.class);
        ReflectionTestUtils.setField(service, "releaseSegmentService", releaseSegmentService);
        ReflectionTestUtils.setField(service, "releaseUnitRouteService",
            mock(com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.class));
        // Administrator ledger exclusions: no ticket excluded unless a test says so.
        ledgerExclusionMapper = mock(com.clougence.clouddm.platform.dal.mapper.prodrelease.DmGovLedgerExclusionMapper.class);
        when(ledgerExclusionMapper.selectCount(any())).thenReturn(0L);
        ReflectionTestUtils.setField(service, "ledgerExclusionMapper", ledgerExclusionMapper);
    }

    // ==================== createRelease four-condition rejection branches ====================

    @Test
    public void createRelease_ticketNotFinished_throws() {
        DmApprovalDO ticket = buildTicket(100L, ApprovalStatus.WAIT_APPROVAL, "PRE_DDL");
        when(approvalMapper.queryById(100L)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(100L));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains("100"));
        }
    }

    @Test
    public void createRelease_ticketNotPreDdl_throws() {
        DmApprovalDO ticket = buildTicket(101L, ApprovalStatus.FINISHED, "PROD_DML");
        when(approvalMapper.queryById(101L)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(101L));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains("101"));
        }
    }

    @Test
    public void createRelease_stmtNotSuccess_throws() {
        long ticketId = 102L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        DmTicketDbStmtDO stmt = buildTicketStmt(200L, ticketId, "EXECUTING");
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(stmt));

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains("102"));
        }
    }

    @Test
    public void createRelease_stmtAlreadyMerged_throws() {
        long ticketId = 103L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        DmTicketDbStmtDO stmt = buildTicketStmt(201L, ticketId, "SUCCESS");
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(stmt));

        DmProdReleaseStmtDO existing = new DmProdReleaseStmtDO();
        existing.setReleaseId(999L);
        when(stmtMapper.queryBySourceStmtId(201L)).thenReturn(existing);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains("103"));
        }
    }

    @Test
    public void createRelease_independentTicketsOnSameProductionDatabase_bothSucceed() {
        for (long ticketId : List.of(104L, 105L)) {
            var ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
            when(approvalMapper.queryById(ticketId)).thenReturn(ticket);
            when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(buildTicketStmt(ticketId + 100L, ticketId, "SUCCESS")));
        }
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 10L, "prod_db"));
        var ds = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO(); ds.setDsEnvId(1L);
        when(dsMapper.queryDsIdentityById(10L)).thenReturn(ds);
        var nextId = new java.util.concurrent.atomic.AtomicLong(600L);
        when(releaseMapper.insert(any(DmProdReleaseDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseDO.class).setId(nextId.getAndIncrement()); return 1;
        });
        when(stmtMapper.insert(any(DmProdReleaseStmtDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseStmtDO.class).setId(nextId.getAndIncrement()); return 1;
        });
        var result = new com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO(); result.setTicketId(700L);
        when(approvalControlService.createSqlTicket(any(), any(), any(), eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE))).thenReturn(result);
        var approval = new DmApprovalDO(); approval.setTicketInfo(JsonUtils.toJson(new ApprovalMO()));
        when(approvalMapper.queryById(700L)).thenReturn(approval);
        ReflectionTestUtils.setField(service, "riskAssessmentService", new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());
        var first = new ProdReleaseCreateFO(); first.setTicketIds(List.of(104L));
        var second = new ProdReleaseCreateFO(); second.setTicketIds(List.of(105L));
        assertNotEquals(service.createRelease(PUID, UID, first), service.createRelease(PUID, UID, second));
        verify(releaseMapper, times(2)).insert(any(DmProdReleaseDO.class));
        verify(stmtMapper, times(2)).insert(argThat((DmProdReleaseStmtDO stmt) -> stmt.getProdDsId() == 10L && "prod_db".equals(stmt.getProdDbName())));
    }

    @Test
    public void createRelease_postgresLegacySourceJoinsTheUnitModel() {
        long ticketId = 106L;
        prepareSingleTicketCreateRelease(ticketId, 206L, DataSourceType.PostgreSQL);
        DmTicketDbStmtDO source = ticketStmtMapper.queryByTicketId(ticketId).get(0);
        when(sqlUnitJobAdapter.supports(10L)).thenReturn(true);
        when(sqlUnitJobAdapter.parse(10L, source.getSqlContent())).thenReturn(unitPlan(1));

        service.createRelease(PUID, UID, createFo(ticketId));

        verify(stmtMapper).insert(argThat((DmProdReleaseStmtDO stmt) -> Integer.valueOf(2).equals(stmt.getExecutionModelVersion())));
    }

    @Test
    public void createRelease_postgresUnplannableSourceKeepsTheWholeTextChain() {
        long ticketId = 107L;
        prepareSingleTicketCreateRelease(ticketId, 207L, DataSourceType.PostgreSQL);
        DmTicketDbStmtDO source = ticketStmtMapper.queryByTicketId(ticketId).get(0);
        when(sqlUnitJobAdapter.supports(10L)).thenReturn(true);
        when(sqlUnitJobAdapter.parse(10L, source.getSqlContent())).thenThrow(new IllegalStateException("PROCEDURAL_STATEMENT"));

        service.createRelease(PUID, UID, createFo(ticketId));

        verify(stmtMapper).insert(argThat((DmProdReleaseStmtDO stmt) -> stmt.getExecutionModelVersion() == null));
    }

    @Test
    public void createRelease_mysqlLegacySourceKeepsTheWholeTextChain() {
        long ticketId = 108L;
        prepareSingleTicketCreateRelease(ticketId, 208L, DataSourceType.MySQL);

        service.createRelease(PUID, UID, createFo(ticketId));

        verify(stmtMapper).insert(argThat((DmProdReleaseStmtDO stmt) -> stmt.getExecutionModelVersion() == null));
        verify(sqlUnitJobAdapter, never()).supports(anyLong());
        verify(sqlUnitJobAdapter, never()).parse(anyLong(), anyString());
    }

    private void prepareSingleTicketCreateRelease(long ticketId, long sourceStmtId, DataSourceType dsType) {
        when(approvalMapper.queryById(ticketId)).thenReturn(buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL"));
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(buildTicketStmt(sourceStmtId, ticketId, "SUCCESS")));
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 10L, "prod_db"));
        var ds = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO();
        ds.setDsEnvId(1L);
        ds.setDataSourceType(dsType);
        when(dsMapper.queryDsIdentityById(10L)).thenReturn(ds);
        var nextId = new java.util.concurrent.atomic.AtomicLong(600L);
        when(releaseMapper.insert(any(DmProdReleaseDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseDO.class).setId(nextId.getAndIncrement()); return 1;
        });
        when(stmtMapper.insert(any(DmProdReleaseStmtDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseStmtDO.class).setId(nextId.getAndIncrement()); return 1;
        });
        var result = new com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO(); result.setTicketId(700L);
        when(approvalControlService.createSqlTicket(any(), any(), any(), eq(ApprovalBiz.DM_PROD_RELEASE))).thenReturn(result);
        var approval = new DmApprovalDO(); approval.setTicketInfo(JsonUtils.toJson(new ApprovalMO()));
        when(approvalMapper.queryById(700L)).thenReturn(approval);
        ReflectionTestUtils.setField(service, "riskAssessmentService", new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());
    }

    private static ProdReleaseCreateFO createFo(long ticketId) {
        var fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));
        return fo;
    }

    private static SqlExecutionUnitPlan unitPlan(int unitCount) {
        SqlExecutionUnitPlan plan = new SqlExecutionUnitPlan();
        List<SqlExecutionUnit> units = new ArrayList<>();
        for (int i = 0; i < unitCount; i++) {
            SqlExecutionUnit unit = new SqlExecutionUnit();
            unit.setUnitOrder(i + 1);
            unit.setKind("STATEMENT");
            unit.setStatements(new ArrayList<>());
            units.add(unit);
        }
        plan.setUnits(units);
        return plan;
    }

    @Test
    public void createRelease_multipleSourceTicketsBindOneCallerToken() {
        for (long ticketId : List.of(104L, 105L)) {
            when(approvalMapper.queryById(ticketId)).thenReturn(buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL"));
            when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(buildTicketStmt(ticketId + 100L, ticketId, "SUCCESS")));
        }
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 10L, "prod_db"));
        var ds = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO(); ds.setDsEnvId(1L);
        when(dsMapper.queryDsIdentityById(10L)).thenReturn(ds);
        when(releaseMapper.insert(any(DmProdReleaseDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseDO.class).setId(600L); return 1;
        });
        var nextStmtId = new java.util.concurrent.atomic.AtomicLong(601L);
        when(stmtMapper.insert(any(DmProdReleaseStmtDO.class))).thenAnswer(call -> {
            call.getArgument(0, DmProdReleaseStmtDO.class).setId(nextStmtId.getAndIncrement()); return 1;
        });
        var result = new com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO(); result.setTicketId(700L);
        when(approvalControlService.createSqlTicket(any(), any(), any(), eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE))).thenReturn(result);
        var approval = new DmApprovalDO(); approval.setTicketInfo(JsonUtils.toJson(new ApprovalMO()));
        when(approvalMapper.queryById(700L)).thenReturn(approval);
        ReflectionTestUtils.setField(service, "riskAssessmentService", new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());
        var publicLinks = mock(com.clougence.clouddm.console.web.component.bridge.ReleasePublicLinkService.class);
        ReflectionTestUtils.setField(service, "releasePublicLinkService", publicLinks);
        // Reverse input and equal timestamps still freeze the order by creation time, then ticket ID.
        when(approvalMapper.queryById(104L)).thenAnswer(call -> {
            var ticket = buildTicket(104L, ApprovalStatus.FINISHED, "PRE_DDL"); ticket.setGmtCreate(new Date(1000)); return ticket;
        });
        when(approvalMapper.queryById(105L)).thenAnswer(call -> {
            var ticket = buildTicket(105L, ApprovalStatus.FINISHED, "PRE_DDL"); ticket.setGmtCreate(new Date(1000)); return ticket;
        });
        var fo = new ProdReleaseCreateFO(); fo.setTicketIds(List.of(105L, 104L)); fo.setPublicLinkToken("aB1234567890cDef");
        fo.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        assertEquals(600L, service.createRelease(PUID, UID, fo));
        verify(publicLinks).bind(PUID, "aB1234567890cDef", 600L);
        var releaseCaptor = org.mockito.ArgumentCaptor.forClass(DmProdReleaseDO.class);
        verify(releaseMapper).insert(releaseCaptor.capture());
        assertEquals("[104,105]", releaseCaptor.getValue().getExecutionTicketOrder());
        assertEquals(fo.getExecutionMode(), releaseCaptor.getValue().getExecutionMode());
        verify(stmtMapper, times(2)).insert(any(DmProdReleaseStmtDO.class));
    }

    @Test
    public void returnedTicketAvailabilityDoesNotDependOnOtherReleasesInSameDatabase() {
        var ticket = buildTicket(104L, ApprovalStatus.FINISHED, "PRE_DDL");
        when(ticketStmtMapper.queryByTicketId(104L)).thenReturn(List.of(buildTicketStmt(204L, 104L, "SUCCESS")));
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 10L, "prod_db"));
        assertNull(ReflectionTestUtils.invokeMethod(service, "checkTicketAvailability", ticket));
    }

    @Test
    public void createRelease_emptyTicketList_throws() {
        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(Collections.emptyList());
        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
    }

    // ==================== branch B: VIA_RELEASE PROD_DML merge eligibility ====================

    @Test
    public void createRelease_directProdDml_throwsNotViaRelease() {
        long ticketId = 130L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.WAIT_APPROVAL, "PROD_DML", "DIRECT");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for DIRECT PROD_DML merge");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains(String.valueOf(ticketId)));
        }
    }

    @Test
    public void createRelease_viaReleaseWrongStatus_throwsNotWaitRelease() {
        long ticketId = 131L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.WAIT_APPROVAL, "PROD_DML", "VIA_RELEASE");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for VIA_RELEASE ticket in wrong status");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains(String.valueOf(ticketId)));
        }
    }

    @Test
    public void createRelease_viaReleaseStmtNotPending_throws() {
        long ticketId = 132L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.WAIT_RELEASE, "PROD_DML", "VIA_RELEASE");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        DmTicketDbStmtDO stmt = buildTicketStmt(230L, ticketId, "SUCCESS");
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(stmt));

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for VIA_RELEASE ticket with non-PENDING stmt");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains(String.valueOf(ticketId)));
        }
    }

    @Test
    public void createRelease_viaReleaseFinished_throwsNotWaitRelease() {
        // FINISHED VIA_RELEASE ticket (via-release-completed) is visible in ledger for traceability
        // but NOT mergeable into a new release — only WAIT_RELEASE tickets can be merged.
        long ticketId = 133L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PROD_DML", "VIA_RELEASE");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for FINISHED VIA_RELEASE ticket");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains(String.valueOf(ticketId)));
        }
    }

    @Test
    public void createRelease_ledgerExcludedTicket_throws_zeroInserts() {
        // An administrator removed the ticket from the ledger because it was already executed
        // by hand on production. Merging it into a release would execute it a second time.
        long ticketId = 135L;
        when(approvalMapper.queryById(ticketId)).thenReturn(buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL"));
        when(ledgerExclusionMapper.selectCount(any())).thenReturn(1L);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for ledger-excluded ticket");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains(String.valueOf(ticketId)));
        }
        verify(releaseMapper, never()).insert(any(DmProdReleaseDO.class));
    }

    // ==================== createRelease tenant check (R1: open-to-all + cross-tenant block) ====================
    @Test
    public void createRelease_crossTenantTicket_throws_zeroInserts() {
        long ticketId = 110L;
        // Ticket exists, is FINISHED + PRE_DDL, but belongs to a different tenant
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
        ticket.setPrimaryUid("puid-other-tenant"); // cross-tenant
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for cross-tenant ticket");
        } catch (ErrorMessageException ex) {
            assertTrue("Error message must contain the ticketId",
                ex.getMessage().contains(String.valueOf(ticketId)));
        }
        // Zero objects created — verify no inserts on any mapper
        verify(releaseMapper, never()).insert(any(DmProdReleaseDO.class));
        verify(stmtMapper, never()).insert(any(DmProdReleaseStmtDO.class));
        // checkResAuth must NOT be called (R1: removed from createRelease)
        verifyNoInteractions(dmAuthServiceForBiz);
    }

    @Test
    public void createRelease_mixedBatch_crossTenantSecond_throws_zeroInserts() {
        // First ticket: same-tenant, fully valid
        long ticketIdA = 120L;
        DmApprovalDO ticketA = buildTicket(ticketIdA, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(ticketIdA)).thenReturn(ticketA);

        DmTicketDbStmtDO stmtA = buildTicketStmt(220L, ticketIdA, "SUCCESS");
        when(ticketStmtMapper.queryByTicketId(ticketIdA)).thenReturn(List.of(stmtA));
        when(stmtMapper.queryBySourceStmtId(220L)).thenReturn(null);

        // buildTicketStmt sets pairId=300L; mock pairMapper for that id
        DmDbPairDO pairA = buildPair(300L, 11L, "prod_db_a");
        when(pairMapper.selectById(300L)).thenReturn(pairA);

        // Second ticket: cross-tenant
        long ticketIdB = 121L;
        DmApprovalDO ticketB = buildTicket(ticketIdB, ApprovalStatus.FINISHED, "PRE_DDL");
        ticketB.setPrimaryUid("puid-other-tenant");
        when(approvalMapper.queryById(ticketIdB)).thenReturn(ticketB);

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketIdA, ticketIdB));

        try {
            service.createRelease(PUID, UID, fo);
            fail("Expected ErrorMessageException for mixed-batch with cross-tenant ticket");
        } catch (ErrorMessageException ex) {
            assertTrue("Error message must contain the cross-tenant ticketId",
                ex.getMessage().contains(String.valueOf(ticketIdB)));
        }
        // Whole batch rejected — zero inserts despite first ticket being valid
        verify(releaseMapper, never()).insert(any(DmProdReleaseDO.class));
        verify(stmtMapper, never()).insert(any(DmProdReleaseStmtDO.class));
    }

    // ==================== B6 M3 发布链过渡明示: gate_result additive ghost hint ====================

    @Test
    public void createRelease_ghostRoutedSource_gateResultCarriesAdditiveHint_m3() {
        // the source group ran a lock-free (gh-ost) segment on pre — the frozen snapshot carries
        // the additive display hint (PROD replay = DIRECT execution until M5); merge/replay logic
        // never reads it
        long ticketId = 130L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        DmTicketDbStmtDO stmt = buildTicketStmt(230L, ticketId, "SUCCESS");
        stmt.setPrecheckResult("{\"checkStatus\":\"PASS\",\"changeType\":\"DDL\",\"segments\":["
            + "{\"segIdx\":1,\"type\":\"GHOST\",\"stmtIndex\":1,\"table\":\"t_big\","
            + "\"sql\":\"ALTER TABLE t_big ADD c INT\"}]}");
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(stmt));
        when(stmtMapper.queryBySourceStmtId(230L)).thenReturn(null);
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 11L, "prod_db_a"));
        when(releaseMapper.insert(any(DmProdReleaseDO.class))).thenAnswer(inv -> {
            inv.getArgument(0, DmProdReleaseDO.class).setId(600L);
            return 1;
        });
        when(stmtMapper.insert(any(DmProdReleaseStmtDO.class))).thenAnswer(inv -> {
            inv.getArgument(0, DmProdReleaseStmtDO.class).setId(800L);
            return 1;
        });

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO();
        prodDs.setDsEnvId(1L);
        when(dsMapper.queryDsIdentityById(11L)).thenReturn(prodDs);
        com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO ticketResult
            = new com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO();
        ticketResult.setTicketId(700L);
        when(approvalControlService.createSqlTicket(any(), any(), any(),
            eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE)))
            .thenReturn(ticketResult);
        DmApprovalDO newApproval = new DmApprovalDO();
        newApproval.setId(700L);
        newApproval.setTicketInfo(com.clougence.utils.JsonUtils.toJson(new ApprovalMO()));
        when(approvalMapper.queryById(700L)).thenReturn(newApproval);
        ReflectionTestUtils.setField(service, "riskAssessmentService",
            new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));
        service.createRelease(PUID, UID, fo);

        org.mockito.ArgumentCaptor<DmProdReleaseDO> captor
            = org.mockito.ArgumentCaptor.forClass(DmProdReleaseDO.class);
        verify(releaseMapper).insert(captor.capture());
        java.util.Map<?, ?> gr = com.clougence.utils.JsonUtils.toObj(
            captor.getValue().getGateResult(), java.util.Map.class);
        assertEquals("the additive top-level hint count", 1, gr.get("ghostRoutedStmtCount"));
        java.util.List<?> stmts = (java.util.List<?>) gr.get("stmts");
        assertEquals(1, stmts.size());
        assertEquals("the per-stmt additive flag", Boolean.TRUE,
            ((java.util.Map<?, ?>) stmts.get(0)).get("ghostRouted"));
        // the frozen contract keys are untouched
        assertEquals(1, gr.get("sourceTicketCount"));
        assertEquals(1, gr.get("stmtCount"));
    }

    @Test
    public void createRelease_plainSource_gateResultStaysByteShape_m3() {
        // no ghost route → NO hint keys at all (a plain release keeps the legacy gate_result shape)
        long ticketId = 131L;
        DmApprovalDO ticket = buildTicket(ticketId, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(ticketId)).thenReturn(ticket);

        DmTicketDbStmtDO stmt = buildTicketStmt(231L, ticketId, "SUCCESS");
        stmt.setPrecheckResult("{\"checkStatus\":\"PASS\",\"changeType\":\"DDL\"}");
        when(ticketStmtMapper.queryByTicketId(ticketId)).thenReturn(List.of(stmt));
        when(stmtMapper.queryBySourceStmtId(231L)).thenReturn(null);
        when(pairMapper.selectById(300L)).thenReturn(buildPair(300L, 11L, "prod_db_a"));
        when(releaseMapper.insert(any(DmProdReleaseDO.class))).thenAnswer(inv -> {
            inv.getArgument(0, DmProdReleaseDO.class).setId(600L);
            return 1;
        });
        when(stmtMapper.insert(any(DmProdReleaseStmtDO.class))).thenAnswer(inv -> {
            inv.getArgument(0, DmProdReleaseStmtDO.class).setId(800L);
            return 1;
        });

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO();
        prodDs.setDsEnvId(1L);
        when(dsMapper.queryDsIdentityById(11L)).thenReturn(prodDs);
        com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO ticketResult
            = new com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO();
        ticketResult.setTicketId(700L);
        when(approvalControlService.createSqlTicket(any(), any(), any(),
            eq(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE)))
            .thenReturn(ticketResult);
        DmApprovalDO newApproval = new DmApprovalDO();
        newApproval.setId(700L);
        newApproval.setTicketInfo(com.clougence.utils.JsonUtils.toJson(new ApprovalMO()));
        when(approvalMapper.queryById(700L)).thenReturn(newApproval);
        ReflectionTestUtils.setField(service, "riskAssessmentService",
            new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());

        ProdReleaseCreateFO fo = new ProdReleaseCreateFO();
        fo.setTicketIds(List.of(ticketId));
        service.createRelease(PUID, UID, fo);

        org.mockito.ArgumentCaptor<DmProdReleaseDO> captor
            = org.mockito.ArgumentCaptor.forClass(DmProdReleaseDO.class);
        verify(releaseMapper).insert(captor.capture());
        java.util.Map<?, ?> gr = com.clougence.utils.JsonUtils.toObj(
            captor.getValue().getGateResult(), java.util.Map.class);
        assertFalse(gr.containsKey("ghostRoutedStmtCount"));
        java.util.List<?> stmts = (java.util.List<?>) gr.get("stmts");
        assertFalse(((java.util.Map<?, ?>) stmts.get(0)).containsKey("ghostRouted"));
    }

    // ==================== startExecution hash drift rejection ====================

    @Test
    public void startExecution_hashDrift_marksStmtFailedAndAggregates() {
        long releaseId = 500L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        // Stmt with a wrong hash (drift)
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(600L);
        stmt.setReleaseId(releaseId);
        stmt.setProdDsId(10L);
        stmt.setProdDbName("prod_db");
        stmt.setSeq(1);
        stmt.setSqlContent("CREATE TABLE t1(id int);");
        stmt.setHash("WRONG_HASH_NOT_MATCHING");
        stmt.setExecStatus("PENDING");

        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        // After drift, aggregation: all terminal (only 1 stmt, now FAILED)
        DmProdReleaseStmtDO failedStmt = new DmProdReleaseStmtDO();
        failedStmt.setId(600L);
        failedStmt.setExecStatus("FAILED");

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-500");
        when(approvalMapper.queryById(anyLong())).thenReturn(approval);

        when(releaseStateMachine.transit(releaseId, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PARTIAL_FAILED)).thenReturn(true);
        // queryByReleaseId called twice: once for grouping, once for aggregation
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt), List.of(failedStmt));

        service.startExecution(releaseId, UID);

        // Verify stmt marked FAILED
        verify(stmtMapper).updateExecStatus(eq(600L), eq("FAILED"), anyString());
        // Hash drift event is operator-driven (startExecution carries uid) — the null/blank
        // fallback must NOT mask the real uid for RELEASE_CREATED/EXEC_STARTED/HASH_DRIFT.
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && e.getEventType() != null && e.getEventType().contains("HASH_DRIFT")
                && UID.equals(e.getOperatorUid())));
        // aggregateIfAllTerminal has no operator in scope -> RELEASE_STMT_FAILED must fall
        // back to SYSTEM (operator_uid column is NOT NULL without default).
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_STMT_FAILED".equals(e.getEventType())
                && "SYSTEM".equals(e.getOperatorUid())));
        // Verify aggregation: transit to PARTIAL_FAILED
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
        // Verify no job created
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        // A7 order pin: the hash gate runs BEFORE the plan gate — a text drift never reaches the
        // manifest comparison (the frozen plan is not even read)
        verify(segmentMapper, never()).queryByReleaseStmtId(anyLong());
    }

    @Test
    public void startExecution_notApproved_throws() {
        long releaseId = 501L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(false);

        try {
            service.startExecution(releaseId, UID);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
    }

    // ==================== ADR-013 M3 frozen-plan integrity gate (design D7) ====================

    /**
     * A5 pin: a dirty-written (tampered) manifest row flips the recomputed canonical hash away
     * from the plan_hash pin → stmt FAILED + RELEASE_PLAN_DRIFT + dispatch denied, and the
     * denial is NEVER overridable (integrity class — no override surface is consulted; the C4
     * schema gates are not even reached — A7 order pin hash → PLAN → precheck → diff).
     */
    @Test
    public void startExecution_planDrift_marksStmtFailedNoJob_neverOverridable() {
        long releaseId = 560L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(660L, releaseId, "PENDING");
        // the pin was computed over the ORIGINAL manifest; the row was then dirty-written
        stmt.setPlanHash(com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils
            .hash(List.of(segmentRow(1, "GHOST", "t_big"))));
        when(segmentMapper.queryByReleaseStmtId(660L))
            .thenReturn(List.of(segmentRow(1, "GHOST", "t_TAMPERED")));

        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);
        DmProdReleaseStmtDO failedStmt = buildReleaseStmt(660L, releaseId, "FAILED");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt), List.of(failedStmt));
        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-560");
        when(approvalMapper.queryById(anyLong())).thenReturn(approval);

        service.startExecution(releaseId, UID);

        verify(stmtMapper).updateExecStatus(eq(660L), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType()) && UID.equals(e.getOperatorUid())
                && e.getEventData() != null && e.getEventData().contains("\"stmtId\":660")));
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        // A7 order pin: the plan gate runs BEFORE the C4 schema gates — a drift never reaches them
        verify(releaseSchemaPrecheckService, never()).precheck(any());
        verify(releaseSchemaDiffService, never()).diff(any());
        // NEVER overridable: the C4 schema-gate override surface is not consulted
        verify(schemaGateOverrideService, never()).findAndConsume(anyLong(), anyLong(), anyString(), any());
        // aggregation: all terminal → PARTIAL_FAILED (the release never sticks EXECUTING)
        verify(releaseStateMachine).transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.EXECUTING)), eq(ProdReleaseStatus.PARTIAL_FAILED));
    }

    /** plan_hash set + manifest EMPTY → recomputed null ≠ pin → drift (the D7 second arm). */
    @Test
    public void startExecution_planHashWithEmptyManifest_drift() {
        long releaseId = 561L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(661L, releaseId, "PENDING");
        stmt.setPlanHash(com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils
            .hash(List.of(segmentRow(1, "DML_BATCH", "t_order"))));
        when(segmentMapper.queryByReleaseStmtId(661L)).thenReturn(List.of()); // manifest deleted

        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);
        DmProdReleaseStmtDO failedStmt = buildReleaseStmt(661L, releaseId, "FAILED");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt), List.of(failedStmt));
        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-561");
        when(approvalMapper.queryById(anyLong())).thenReturn(approval);

        service.startExecution(releaseId, UID);

        verify(stmtMapper).updateExecStatus(eq(661L), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    /** A matching pin passes the gate — the C4 precheck runs next and the job is created (A7 order). */
    @Test
    public void startExecution_planHashMatches_proceeds() {
        long releaseId = 562L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(662L, releaseId, "PENDING");
        List<com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO> manifest
            = List.of(segmentRow(1, "GHOST", "t_big"));
        stmt.setPlanHash(com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils.hash(manifest));
        when(segmentMapper.queryByReleaseStmtId(662L)).thenReturn(manifest);

        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        service.startExecution(releaseId, UID);

        // plan gate passed → the C4 precheck gate ran → the segment-aware dispatch was reached
        verify(releaseSchemaPrecheckService).precheck(stmt);
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(eventMapper, never()).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
    }

    /**
     * Null-plan legacy (plan_hash NULL) + EMPTY manifest → the genuine legacy/stock shape passes
     * and dispatch proceeds byte-identical through the C4 gates.
     * <p>
     * C8 M5.2 EXPLICIT PIN REVISION (O-C7-5 residual face): the former pin here was "the gate
     * skips entirely — NO manifest read". The revised contract reads the manifest ONCE even for
     * a null pin: empty = legacy pass (this test), non-empty = the pin was lost/dirty-written →
     * drift (the next test). The plan_hash and the manifest propagate in ONE transaction
     * (ADR-013 M1), so the drift arm is unreachable through any writer — accidental damage is
     * the threat model.
     */
    @Test
    public void startExecution_nullPlanEmptyManifest_legacyPass_singleManifestRead() {
        long releaseId = 563L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(663L, releaseId, "PENDING"); // planHash null
        when(segmentMapper.queryByReleaseStmtId(663L)).thenReturn(List.of()); // no plan rows
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        service.startExecution(releaseId, UID);

        // the revised contract: ONE manifest read, the legacy pass stands, dispatch byte-identical
        verify(segmentMapper).queryByReleaseStmtId(663L);
        verify(releaseSchemaPrecheckService).precheck(stmt);
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(eventMapper, never()).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
    }

    /** C8 M5.2 (O-C7-5): null pin + a NON-EMPTY manifest = the pin was lost → drift disposal. */
    @Test
    public void startExecution_nullPlanWithManifest_marksStmtFailed_planDrift() {
        long releaseId = 564L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(664L, releaseId, "PENDING"); // planHash null
        // a manifest exists under the null pin — unreachable via any writer (same-tx propagate),
        // accidental damage is the threat model → treated as drift
        when(segmentMapper.queryByReleaseStmtId(664L)).thenReturn(List.of(segmentRow(1, "GHOST", "t_big")));
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);
        DmProdReleaseStmtDO failedStmt = buildReleaseStmt(664L, releaseId, "FAILED");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt), List.of(failedStmt));
        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-564");
        when(approvalMapper.queryById(anyLong())).thenReturn(approval);

        service.startExecution(releaseId, UID);

        verify(stmtMapper).updateExecStatus(eq(664L), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())
                && e.getEventData() != null && e.getEventData().contains("\"stmtId\":664")));
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        // integrity class: NEVER overridable (no override surface consulted)
        verify(schemaGateOverrideService, never()).findAndConsume(anyLong(), anyLong(), anyString(), any());
    }

    /** retryReleaseStmt carries the same gate (three-point consistency): drift denies the retry. */
    @Test
    public void retryReleaseStmt_planDrift_marksFailedNoRedispatch() {
        long stmtId = 905L;
        long releaseId = 915L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        stmt.setPlanHash(com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils
            .hash(List.of(segmentRow(1, "DML_BATCH", "t_order"))));
        when(segmentMapper.queryByReleaseStmtId(stmtId)).thenReturn(List.of()); // emptied manifest
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        service.retryReleaseStmt(PUID, UID, stmtId);

        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("FAILED"), contains("Plan drift"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_PLAN_DRIFT".equals(e.getEventType())));
        // denied BEFORE the segment reset + re-dispatch; the C4 gates are never reached (A7 order)
        verify(releaseSegmentService, never()).prepareRetry(any());
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(releaseSchemaPrecheckService, never()).precheck(any());
    }

    // ==================== C8 M5.4 (O-C7-6b): getDetail merged manifest read ====================

    /**
     * The per-stmt queryByReleaseStmtId N+1 is replaced by ONE by-release read + in-memory
     * groupBy — each stmt entry must still carry exactly its own manifest rows, in seg_idx
     * order (the merged query's (release_stmt_id, seg_idx) ordering).
     */
    @Test
    public void getDetail_singleManifestRead_groupedByStmt() {
        long releaseId = 570L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setGmtCreate(new java.util.Date());
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        DmProdReleaseStmtDO s1 = buildReleaseStmt(701L, releaseId, "SUCCESS");
        s1.setGmtCreate(new java.util.Date());
        s1.setSourceTicketId(0L); // the VO's source id fields are primitive — getDetail unboxes them
        s1.setSourceStmtId(0L);
        DmProdReleaseStmtDO s2 = buildReleaseStmt(702L, releaseId, "PENDING");
        s2.setGmtCreate(new java.util.Date());
        s2.setSourceTicketId(0L);
        s2.setSourceStmtId(0L);
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(s1, s2));

        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO seg1
            = segmentRow(1, "GHOST", "t_a");
        seg1.setReleaseStmtId(701L);
        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO seg2
            = segmentRow(1, "AUTOEXEC", "t_b");
        seg2.setReleaseStmtId(702L);
        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO seg3
            = segmentRow(2, "DML_BATCH", "t_b");
        seg3.setReleaseStmtId(702L);
        when(segmentMapper.queryByReleaseId(releaseId)).thenReturn(List.of(seg1, seg2, seg3));

        com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO vo
            = service.getDetail(PUID, releaseId);

        assertEquals("1/2", vo.getExecuteStatus());
        // the single-query pin: ONE by-release manifest read, the per-stmt N+1 is gone
        verify(segmentMapper).queryByReleaseId(releaseId);
        verify(segmentMapper, never()).queryByReleaseStmtId(anyLong());

        // grouping fidelity: same (prodDsId, prodDbName) → one group holding both stmts;
        // each stmt entry carries exactly its own rows in seg_idx order
        assertEquals(1, vo.getStmtGroups().size());
        com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO.StmtGroup group
            = vo.getStmtGroups().get(0);
        assertEquals(2, group.getStmts().size());
        com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO.StmtEntry e1
            = group.getStmts().get(0);
        com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO.StmtEntry e2
            = group.getStmts().get(1);
        assertEquals(701L, e1.getId());
        assertEquals(1, e1.getSegments().size());
        assertEquals("t_a", e1.getSegments().get(0).getTableName());
        assertEquals(702L, e2.getId());
        assertEquals(2, e2.getSegments().size());
        assertEquals(1, e2.getSegments().get(0).getSegIdx());
        assertEquals(2, e2.getSegments().get(1).getSegIdx());
    }

    private static com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO segmentRow(
        int segIdx, String type, String table) {
        com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO row
            = new com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO();
        row.setSegIdx(segIdx);
        row.setType(type);
        row.setStmtIndex(segIdx);
        row.setTableName(table);
        row.setSqlText("ALTER TABLE " + table + " ADD c INT");
        row.setStatus("PENDING");
        return row;
    }

    // ==================== handleRejected / handleCancelled delete rows ====================

    @Test
    public void handleRejected_deletesStmtRowsAndReleasesUk() {
        long releaseId = 700L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED)),
            eq(ProdReleaseStatus.REJECTED))).thenReturn(true);

        service.handleRejected(releaseId);

        verify(stmtMapper).deleteByReleaseId(releaseId);
        // operator_uid column is NOT NULL — callback events must fall back to SYSTEM
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && e.getEventType() != null && e.getEventType().contains("REJECTED")
                && "SYSTEM".equals(e.getOperatorUid())));
    }

    @Test
    public void handleRejected_executingRelease_transitFails_noDelete() {
        long releaseId = 701L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED)),
            eq(ProdReleaseStatus.REJECTED))).thenReturn(false);

        service.handleRejected(releaseId);

        verify(stmtMapper, never()).deleteByReleaseId(anyLong());
    }

    @Test
    public void handleCancelled_deletesStmtRows() {
        long releaseId = 702L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVING);
        when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED)),
            eq(ProdReleaseStatus.CANCELLED))).thenReturn(true);

        service.handleCancelled(releaseId);

        verify(stmtMapper).deleteByReleaseId(releaseId);
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && e.getEventType() != null && e.getEventType().contains("CANCELLED")
                && "SYSTEM".equals(e.getOperatorUid())));
    }

    // ==================== handleApproved event ====================

    @Test
    public void handleApproved_transitsAndAppendsEvent() {
        long releaseId = 800L;
        when(releaseStateMachine.transit(eq(releaseId),
            eq(Set.of(ProdReleaseStatus.APPROVING)),
            eq(ProdReleaseStatus.APPROVED))).thenReturn(true);

        service.handleApproved(releaseId);

        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && e.getEventType() != null && e.getEventType().contains("APPROVED")
                && "SYSTEM".equals(e.getOperatorUid())));
    }

    // ==================== retryReleaseStmt acceptance matrix ====================

    @Test
    public void retryReleaseStmt_successStmt_throws() {
        long stmtId = 900L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 910L, "SUCCESS");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(910L, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(910L)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        try {
            service.retryReleaseStmt(PUID, UID, stmtId);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            assertTrue(ex.getMessage().contains("SUCCESS"));
        }
    }

    @Test
    public void retryReleaseStmt_wrongTenant_throws() {
        long stmtId = 901L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 911L, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(911L, ProdReleaseStatus.PARTIAL_FAILED);
        release.setPrimaryUid("other-tenant");
        when(releaseMapper.queryById(911L)).thenReturn(release);

        try {
            service.retryReleaseStmt(PUID, UID, stmtId);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
    }

    @Test
    public void retryReleaseStmt_releaseNotRetryable_throws() {
        long stmtId = 902L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, 912L, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(912L, ProdReleaseStatus.APPROVING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(912L)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        try {
            service.retryReleaseStmt(PUID, UID, stmtId);
            fail("Expected ErrorMessageException");
        } catch (ErrorMessageException ex) {
            // ok
        }
    }

    @Test
    public void retryReleaseStmt_failedStmt_executingRelease_accepted() {
        long stmtId = 903L;
        long releaseId = 913L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        service.retryReleaseStmt(PUID, UID, stmtId);

        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("PENDING"), isNull());
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService).startJob(anyString(), eq(UID));
    }

    // ==================== Schema precheck wiring tests ====================

    @Test
    public void startExecution_precheckBlock_marksStmtFailedNoJob() {
        long releaseId = 550L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(650L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        // Precheck returns BLOCK
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.block(List.of(
                new com.clougence.clouddm.console.web.component.governance.SchemaViolation(
                    1, "CREATE TABLE t(id int)", "t", null, "table to not exist", "exists"))));

        // All terminal after BLOCK
        DmProdReleaseStmtDO failedStmt = buildReleaseStmt(650L, releaseId, "FAILED");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt), List.of(failedStmt));

        DmApprovalDO approval = mock(DmApprovalDO.class);
        when(approval.getBizId()).thenReturn("biz-550");
        when(approvalMapper.queryById(anyLong())).thenReturn(approval);

        service.startExecution(releaseId, UID);

        // Verify stmt marked FAILED with precheck detail
        verify(stmtMapper).updateExecStatus(eq(650L), eq("FAILED"), contains("table"));
        // Verify precheck failed event written
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_PRECHECK_FAILED".equals(e.getEventType())
                && UID.equals(e.getOperatorUid())));
        // Verify no job created
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    /**
     * ADR-011 pin flip (was startExecution_precheckWarnSkip_proceedsWithJobAndEvent): the
     * dispatch gate is now fail-closed — UNVERIFIABLE (the engine's replacement for the former
     * WARN_SKIP infra-failure outcomes) DENIES with the dedicated event type and the distinct
     * exec_detail wording; NO job is created.
     */
    @Test
    public void startExecution_precheckUnverifiable_marksStmtFailedNoJob() {
        long releaseId = 551L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(651L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        // Precheck returns UNVERIFIABLE (ADR-011: former WARN_SKIP infra outcomes)
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.unverifiable("worker unreachable"));

        service.startExecution(releaseId, UID);

        // Stmt FAILED with the UNVERIFIABLE wording (not the legacy "skipped:" text)
        verify(stmtMapper).updateExecStatus(eq(651L), eq("FAILED"), contains("Cannot verify"));
        // Dedicated GATE_UNVERIFIABLE event (NOT PRECHECK_FAILED — remediation owners differ)
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_UNVERIFIABLE".equals(e.getEventType())
                && UID.equals(e.getOperatorUid())
                && e.getEventData().contains("PRECHECK")));
        // No job created — fail-closed
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    /**
     * ADR-011 governed override at the dispatch gate: a consumable grant downgrades the
     * UNVERIFIABLE denial to a pass — GATE_OVERRIDE event carries the grantor trail
     * (reason/expiry/operator) and the job IS created.
     */
    @Test
    public void startExecution_precheckUnverifiable_withOverride_consumesAndProceeds() {
        long releaseId = 553L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(653L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.unverifiable("worker unreachable"));

        com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override
            = new com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO();
        override.setId(88L);
        override.setReleaseId(releaseId);
        override.setGateType("PRECHECK");
        override.setOperatorUid("dba-001");
        override.setReason("infra window approved by ops");
        override.setExpireAt(new Date(System.currentTimeMillis() + 3600_000L));
        when(schemaGateOverrideService.findAndConsume(eq(releaseId), eq(653L), eq("PRECHECK"), any()))
            .thenReturn(override);

        service.startExecution(releaseId, UID);

        // Override event with reason/operator trail
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_OVERRIDE".equals(e.getEventType())
                && e.getEventData().contains("dba-001")
                && e.getEventData().contains("infra window approved by ops")
                && e.getEventData().contains("UNVERIFIABLE")));
        // Denial event NOT written, stmt NOT failed, job created (downgraded to pass)
        verify(eventMapper, never()).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_UNVERIFIABLE".equals(e.getEventType())));
        verify(stmtMapper, never()).updateExecStatus(eq(653L), eq("FAILED"), any());
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
    }

    /**
     * ADR-011: the diff gate consumes overrides under its OWN gateType (DIFF) — one grant
     * releases exactly one gate class; the PRECHECK denial of the same stmt would need a
     * second grant (strictness per design §3).
     */
    @Test
    public void startExecution_diffUnverifiable_withOverride_consumesDiffGateOnly() {
        long releaseId = 554L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(654L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        // Precheck passes; diff gate denies
        when(releaseSchemaDiffService.diff(any())).thenReturn(
            PrecheckConclusion.unverifiable("live schema fetch failed"));

        com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override
            = new com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO();
        override.setId(89L);
        override.setReleaseId(releaseId);
        override.setGateType("DIFF");
        override.setOperatorUid("dba-002");
        override.setReason("drift probe window");
        override.setExpireAt(new Date(System.currentTimeMillis() + 3600_000L));
        when(schemaGateOverrideService.findAndConsume(eq(releaseId), eq(654L), eq("DIFF"), any()))
            .thenReturn(override);

        service.startExecution(releaseId, UID);

        // The DIFF gate looked for a DIFF override (gateType separation pinned)
        verify(schemaGateOverrideService).findAndConsume(eq(releaseId), eq(654L), eq("DIFF"), any());
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_OVERRIDE".equals(e.getEventType())
                && e.getEventData().contains("DIFF")));
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
    }

    /**
     * ADR-011 S-face regularization: a PASS carrying uncertain notes proceeds but leaves the
     * RELEASE_SCHEMA_PRECHECK_UNCERTAIN trail (formerly silent fail-open).
     */
    @Test
    public void startExecution_precheckPassWithNotes_writesUncertainEventAndProceeds() {
        long releaseId = 555L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(655L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.passWithNotes(List.of(
                new PrecheckConclusion.Note(PrecheckConclusion.Note.UNKNOWN_STMT_TYPE,
                    "Unclassified statement at sql#1 — not verified: GRANT SELECT ..."))));

        service.startExecution(releaseId, UID);

        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_PRECHECK_UNCERTAIN".equals(e.getEventType())
                && e.getEventData().contains("UNKNOWN_STMT_TYPE")));
        verify(stmtMapper, never()).updateExecStatus(eq(655L), eq("FAILED"), any());
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
    }

    /** ADR-011: retryReleaseStmt re-runs the same fail-closed gate (three-gate consistency). */
    @Test
    public void retryReleaseStmt_unverifiable_marksFailedNoRebuild() {
        long stmtId = 926L;
        long releaseId = 927L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.unverifiable("Failed to fetch DS config: timeout"));

        service.retryReleaseStmt(PUID, UID, stmtId);

        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("FAILED"), contains("Cannot verify"));
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_GATE_UNVERIFIABLE".equals(e.getEventType())
                && UID.equals(e.getOperatorUid())));
        verify(stmtMapper, never()).updateExecStatus(eq(stmtId), eq("PENDING"), any());
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    @Test
    public void startExecution_precheckPass_noEvent() {
        long releaseId = 552L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        when(releaseStateMachine.transit(eq(releaseId), anySet(), eq(ProdReleaseStatus.EXECUTING))).thenReturn(true);

        DmProdReleaseStmtDO stmt = buildReleaseStmt(652L, releaseId, "PENDING");
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
        when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);

        // Precheck returns PASS (default mock)
        service.startExecution(releaseId, UID);

        // No precheck events
        verify(eventMapper, never()).insert(argThat((DmDbChangeEventDO e) ->
            e != null && e.getEventType() != null
                && e.getEventType().contains("PRECHECK")));
        // Job created
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
    }

    // ==================== retryReleaseStmt hash gate + precheck wiring ====================

    @Test
    public void retryReleaseStmt_hashDrift_marksFailedNoJob() {
        long stmtId = 920L;
        long releaseId = 921L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        // Corrupt the hash to trigger drift
        stmt.setHash("WRONG_HASH");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        service.retryReleaseStmt(PUID, UID, stmtId);

        // Verify stmt marked FAILED with hash drift detail
        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("FAILED"), contains("Hash drift"));
        // Verify hash drift event
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_HASH_DRIFT".equals(e.getEventType())
                && UID.equals(e.getOperatorUid())));
        // Verify no PENDING reset and no job
        verify(stmtMapper, never()).updateExecStatus(eq(stmtId), eq("PENDING"), any());
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    @Test
    public void retryReleaseStmt_precheckBlock_doesNotRebuild() {
        long stmtId = 922L;
        long releaseId = 923L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        // Precheck returns BLOCK
        when(releaseSchemaPrecheckService.precheck(any())).thenReturn(
            PrecheckConclusion.block(List.of(
                new com.clougence.clouddm.console.web.component.governance.SchemaViolation(
                    1, "CREATE TABLE t(id int)", "t", null, "table to not exist", "exists"))));

        service.retryReleaseStmt(PUID, UID, stmtId);

        // Verify stmt marked FAILED with precheck detail (not PENDING)
        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("FAILED"), contains("table"));
        // Verify precheck failed event
        verify(eventMapper).insert(argThat((DmDbChangeEventDO e) ->
            e != null && "RELEASE_SCHEMA_PRECHECK_FAILED".equals(e.getEventType())
                && UID.equals(e.getOperatorUid())));
        // Verify no PENDING reset and no job
        verify(stmtMapper, never()).updateExecStatus(eq(stmtId), eq("PENDING"), any());
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    @Test
    public void retryReleaseStmt_precheckPass_rebuildsJob() {
        long stmtId = 924L;
        long releaseId = 925L;
        DmProdReleaseStmtDO stmt = buildReleaseStmt(stmtId, releaseId, "FAILED");
        when(stmtMapper.queryById(stmtId)).thenReturn(stmt);

        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.EXECUTING);
        release.setPrimaryUid(PUID);
        when(releaseMapper.queryById(releaseId)).thenReturn(release);

        com.clougence.clouddm.platform.dal.model.datasource.DmDsDO prodDs
            = mock(com.clougence.clouddm.platform.dal.model.datasource.DmDsDO.class);
        when(prodDs.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(prodDs);

        // Precheck returns PASS (default mock)
        service.retryReleaseStmt(PUID, UID, stmtId);

        // Verify PENDING reset happened
        verify(stmtMapper).updateExecStatus(eq(stmtId), eq("PENDING"), isNull());
        // Verify job created
        verify(autoExecService).createReleaseStmtJob(eq(stmt), anyString(), anyBoolean(), any(), anyString(), eq(UID));
    }

    // ==================== helpers ====================

    @Test
    public void aggregateRisk_keepsHighLevelWhenImpactScopeCannotBeParsed() {
        DmApprovalDO ticket = buildTicket(991L, ApprovalStatus.FINISHED, "PRE_DDL");
        ApprovalMO info = com.clougence.utils.JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        info.setRiskLevel("HIGH");
        info.setImpactScope("{not-json}");
        ticket.setTicketInfo(com.clougence.utils.JsonUtils.toJson(info));
        when(approvalMapper.queryById(991L)).thenReturn(ticket);
        ReflectionTestUtils.setField(service, "riskAssessmentService",
            new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService());
        com.clougence.clouddm.console.web.component.governance.RiskAssessment result =
            ReflectionTestUtils.invokeMethod(service, "aggregateSourceRiskLevels", PUID, List.of(991L));
        assertEquals(com.clougence.clouddm.console.web.component.governance.RiskLevel.HIGH, result.getLevel());
    }

    @Test
    public void collectSources_rejectsUnassignedAndCrossGroupWithSortedLocks() {
        DmApprovalDO first = buildTicket(10L, ApprovalStatus.FINISHED, "PRE_DDL");
        DmApprovalDO second = buildTicket(20L, ApprovalStatus.FINISHED, "PRE_DDL");
        when(approvalMapper.queryById(10L)).thenReturn(first);
        when(approvalMapper.queryById(20L)).thenReturn(second);
        when(ticketStmtMapper.queryByTicketId(anyLong())).thenReturn(java.util.Collections.emptyList());
        first.setProjectGroupId(null);
        try {
            ReflectionTestUtils.invokeMethod(service, "collectSourceEntries", PUID, List.of(20L, 10L));
            fail("unassigned source accepted");
        } catch (ErrorMessageException expected) { }
        verify(approvalMapper, never()).selectByIdForUpdate(20L);
        first.setProjectGroupId(11L);
        second.setProjectGroupId(12L);
        ProjectOwnershipService ownership = (ProjectOwnershipService) ReflectionTestUtils.getField(service, "ownershipService");
        DmGovProjectGroupMapper groups = (DmGovProjectGroupMapper) ReflectionTestUtils.getField(ownership, "groupMapper");
        DmGovProjectGroupDO other = new DmGovProjectGroupDO();
        other.setId(12L); other.setProjectId(1L); other.setName("产品线A"); other.setEnabled(true);
        when(groups.selectById(12L)).thenReturn(other);
        try {
            ReflectionTestUtils.invokeMethod(service, "collectSourceEntries", PUID, List.of(20L, 10L));
            fail("same-name groups with distinct IDs accepted");
        } catch (ErrorMessageException expected) { }
        org.mockito.InOrder order = inOrder(approvalMapper);
        order.verify(approvalMapper, times(2)).selectByIdForUpdate(10L);
        order.verify(approvalMapper).selectByIdForUpdate(20L);
        verify(releaseMapper, never()).insert(any(DmProdReleaseDO.class));
    }

    private DmApprovalDO buildTicket(long id, ApprovalStatus status, String ticketType) {
        return buildTicket(id, status, ticketType, null);
    }

    private DmApprovalDO buildTicket(long id, ApprovalStatus status, String ticketType, String approvalMode) {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(id);
        ticket.setProjectGroupId(11L);
        ticket.setBizId("biz-" + id);
        ticket.setTicketStatus(status);
        ticket.setPrimaryUid(PUID);
        ticket.setOwnerUid(UID);
        ticket.setGmtCreate(new Date());
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType(ticketType);
        mo.setApprovalMode(approvalMode);
        ticket.setTicketInfo(com.clougence.utils.JsonUtils.toJson(mo));
        return ticket;
    }

    private DmTicketDbStmtDO buildTicketStmt(long id, long ticketId, String execStatus) {
        DmTicketDbStmtDO stmt = new DmTicketDbStmtDO();
        stmt.setId(id);
        stmt.setTicketId(ticketId);
        stmt.setPairId(300L);
        stmt.setDsId(20L);
        stmt.setDbName("pre_db");
        stmt.setSqlContent("CREATE TABLE t(id int);");
        stmt.setExecStatus(execStatus);
        return stmt;
    }

    private DmDbPairDO buildPair(long id, long prodDsId, String prodDbName) {
        DmDbPairDO pair = new DmDbPairDO();
        pair.setId(id);
        pair.setProdDsId(prodDsId);
        pair.setProdDbName(prodDbName);
        pair.setStatus("ENABLED");
        return pair;
    }

    @Test
    public void detailContainsDisplayNameUnitCountAndVerifiedPreTicket() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED);
        release.setGmtCreate(new Date());
        when(releaseMapper.queryById(801L)).thenReturn(release);
        var auth = (com.clougence.clouddm.platform.dal.access.AuthDal) ReflectionTestUtils.getField(service, "authDal");
        var creator = new com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO();
        creator.setUsername("张三");
        when(auth.userMapper().queryByUid(UID)).thenReturn(creator);
        var stmt = buildReleaseStmt(800L, 801L, "PENDING");
        stmt.setSourceTicketId(100L); stmt.setSourceStmtId(101L); stmt.setGmtCreate(new Date());
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(stmt));
        var ticket = buildTicket(100L, ApprovalStatus.FINISHED, "PRE_DDL");
        ticket.setPrimaryUid(PUID);
        when(approvalMapper.queryById(100L)).thenReturn(ticket);
        var group = new DmTicketDbStmtDO(); group.setId(101L); group.setSqlContent(stmt.getSqlContent()); group.setExecStatus("SUCCESS");
        when(ticketStmtMapper.queryByTicketId(100L)).thenReturn(List.of(group));
        var plan = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO();
        plan.setPlanJson("{\"units\":[{},{}]}");
        when(sqlUnitJobAdapter.forGroup(group)).thenReturn(plan);
        var detail = service.getDetail(PUID, 801L);
        assertEquals("张三", detail.getCreatorDisplayName());
        assertEquals(Integer.valueOf(2), detail.getIncludedTickets().get(0).getExecutionUnitCount());
        assertTrue(detail.getIncludedTickets().get(0).isPreEnvironmentVerified());
        stmt.setHash(GovSqlHashUtils.hash("modified production SQL"));
        assertFalse(service.getDetail(PUID, 801L).getIncludedTickets().get(0).isPreEnvironmentVerified());
        when(sqlUnitJobAdapter.forGroup(group)).thenReturn(null);
        assertNull(service.getDetail(PUID, 801L).getIncludedTickets().get(0).getExecutionUnitCount());
    }

    @Test
    public void detailFlagsTrimSqlAndPreviewIndependently() {
        long releaseId = 910L;
        DmProdReleaseDO release = buildRelease(releaseId, ProdReleaseStatus.APPROVING);
        release.setGmtCreate(new Date());
        when(releaseMapper.queryById(releaseId)).thenReturn(release);
        DmProdReleaseStmtDO stmt = buildReleaseStmt(911L, releaseId, "PENDING");
        stmt.setSourceTicketId(0L);
        stmt.setSourceStmtId(0L);
        stmt.setGmtCreate(new Date());
        stmt.setExecutionModelVersion(2);
        when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));

        var slim = service.getDetail(PUID, releaseId, false, false);
        assertNull(slim.getStmtGroups().get(0).getStmts().get(0).getSqlContent());
        verify(sqlUnitJobAdapter, never()).previewRelease(any());

        var full = service.getDetail(PUID, releaseId, true, false);
        assertEquals("CREATE TABLE t(id int);", full.getStmtGroups().get(0).getStmts().get(0).getSqlContent());
        verify(sqlUnitJobAdapter, never()).previewRelease(any());

        when(sqlUnitJobAdapter.isUnitRelease(stmt)).thenReturn(true);
        var preview = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO();
        when(sqlUnitJobAdapter.previewRelease(stmt)).thenReturn(preview);
        var withPreview = service.getDetail(PUID, releaseId, false, true);
        assertNull(withPreview.getStmtGroups().get(0).getStmts().get(0).getSqlContent());
        assertSame(preview, withPreview.getStmtGroups().get(0).getStmts().get(0).getExecution());
    }

    @Test
    public void applicantCannotDiscardReturnedRelease() {
        var release = buildRelease(801L, ProdReleaseStatus.RETURNED); release.setCreatorUid(UID);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        try { service.cancelRelease(PUID, UID, false, 801L, null); fail("Applicant cancelled release locally"); }
        catch (ErrorMessageException expected) { assertEquals("GOV_RELEASE_CANCEL_EXTERNAL_AUTHORITY", expected.getErrorCode()); }
        verifyNoInteractions(releaseStateMachine);
    }

    @Test
    public void callbackCannotDeleteSnapshotsWhenApprovedReleaseHasPriorExecutionHistory() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        when(eventMapper.hasReleaseExecutionHistory(801L)).thenReturn(true);
        assertRevisionRejected(() -> service.handleCancelled(801L));
        assertRevisionRejected(() -> service.handleRejected(801L));
        assertRevisionRejected(() -> service.returnRelease(PUID, UID, 801L, "cannot undo execution"));
        verify(stmtMapper, never()).deleteByReleaseId(anyLong());
        verifyNoInteractions(releaseStateMachine);
    }

    @Test
    public void executionCommandUsesCurrentApprovalAndRoundUnderHeaderLock() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setPrimaryUid(PUID);
        approval.setApproBiz(ApprovalBiz.DM_PROD_RELEASE); approval.setApproType(com.clougence.clouddm.platform.dal.model.approval.ApprovalType.External);
        approval.setTicketStatus(ApprovalStatus.WAIT_EXEC); approval.setApprovalRound(3); approval.setApproIdentity("current-flow");
        var info = new ApprovalMO(); info.setReleaseId(801L); approval.setTicketInfo(JsonUtils.toJson(info));
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        var meta = new com.clougence.clouddm.console.web.component.approval.model.ExternalCommandMeta(UID, null, null, "current-flow", 3);
        // The same current binding is accepted for a running duplicate without re-dispatch.
        release.setStatus("EXECUTING");
        service.executeApprovalCommand(PUID, UID, 801L, 802L, meta);
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(autoExecService, never()).startJob(anyString(), anyString());
        assertRevisionRejected(() -> service.executeApprovalCommand(PUID, UID, 801L, 999L, meta));
        assertRevisionRejected(() -> service.executeApprovalCommand(PUID, UID, 801L, 802L,
            new com.clougence.clouddm.console.web.component.approval.model.ExternalCommandMeta(UID, null, null, "old-flow", 3)));
        assertRevisionRejected(() -> service.executeApprovalCommand(PUID, UID, 801L, 802L,
            new com.clougence.clouddm.console.web.component.approval.model.ExternalCommandMeta(UID, null, null, "current-flow", 2)));
        // A terminal event that won the header lock makes even a valid execute fail.
        release.setStatus("CANCELLED"); approval.setTicketStatus(ApprovalStatus.CANCELED);
        assertRevisionRejected(() -> service.executeApprovalCommand(PUID, UID, 801L, 802L, meta));
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void confirmReleaseChangesApprovalToWaitExecWithoutDispatch() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setPrimaryUid(PUID); approval.setTicketStatus(ApprovalStatus.WAIT_CONFIRM);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        service.confirmRelease(PUID, UID, 801L);
        verify(approvalStateService).updateApprovalStatus(802L, ApprovalStatus.WAIT_EXEC, null);
        verifyNoInteractions(autoExecService);
    }

    @Test
    public void executeReleaseRequiresConfirmationAndRejectsUncorrectedRelease() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.WAIT_CONFIRM);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        release.setStatus("REVISING"); approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        verifyNoInteractions(autoExecService);
    }

    @Test
    public void executeRelease_independentReleasesOnSameDatabase_bothDispatch() {
        for (long releaseId : List.of(901L, 902L)) {
            var release = buildRelease(releaseId, ProdReleaseStatus.APPROVED);
            release.setApprovalId(releaseId + 100L);
            when(releaseMapper.selectByIdForUpdate(releaseId)).thenReturn(release);
            var approval = new DmApprovalDO(); approval.setId(releaseId + 100L);
            approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
            when(approvalMapper.selectByIdForUpdate(releaseId + 100L)).thenReturn(approval);
            when(releaseStateMachine.transit(releaseId, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
            var stmt = buildReleaseStmt(releaseId + 200L, releaseId, "PENDING");
            when(stmtMapper.queryByReleaseId(releaseId)).thenReturn(List.of(stmt));
            when(stmtMapper.firstPendingStmt(releaseId, 10L, "prod_db")).thenReturn(stmt);
            service.executeRelease(PUID, UID, releaseId);
        }
        verify(autoExecService, times(2)).createReleaseStmtJob(argThat(stmt -> stmt.getProdDsId() == 10L
            && "prod_db".equals(stmt.getProdDbName())), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService, times(2)).startJob(anyString(), eq(UID));
    }

    @Test
    public void perTicketExecuteDispatchesOnlyOldestIncompleteTicketAcrossDatabases() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[102,101]");
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        var firstDb = buildReleaseStmt(800L, 801L, "PENDING"); firstDb.setSourceTicketId(102L); firstDb.setSeq(1);
        var otherDb = buildReleaseStmt(803L, 801L, "PENDING"); otherDb.setSourceTicketId(102L); otherDb.setProdDbName("other_db"); otherDb.setSeq(1);
        var later = buildReleaseStmt(804L, 801L, "PENDING"); later.setSourceTicketId(101L); later.setProdDbName("later_db");
        var all = List.of(firstDb, otherDb, later);
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(all);
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(all);
        when(stmtMapper.firstPendingStmt(801L, 10L, "prod_db")).thenReturn(firstDb);
        when(stmtMapper.firstPendingStmt(801L, 10L, "other_db")).thenReturn(otherDb);
        service.executeRelease(PUID, UID, 801L);
        verify(releaseMapper).updateActiveTicketId(801L, 102L);
        verify(autoExecService).createReleaseStmtJob(eq(firstDb), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService).createReleaseStmtJob(eq(otherDb), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService, never()).createReleaseStmtJob(eq(later), anyString(), anyBoolean(), any(), anyString(), any());
    }

    @Test
    public void perTicketResumeSkipsCompletedTicketAndResumesFromPausedApproval() {
        var release = buildRelease(801L, ProdReleaseStatus.PAUSED); release.setApprovalId(802L);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[100,101]"); release.setActiveTicketId(100L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.EXEC_PAUSE);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        var done = buildReleaseStmt(800L, 801L, "SUCCESS"); done.setSourceTicketId(100L); done.setSeq(1);
        var next = buildReleaseStmt(803L, 801L, "PENDING"); next.setSourceTicketId(101L); next.setSeq(2);
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(done, next));
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(done, next));
        when(stmtMapper.firstPendingStmt(801L, 10L, "prod_db")).thenReturn(next);
        service.executeRelease(PUID, UID, 801L);
        verify(releaseMapper).updateActiveTicketId(801L, 101L);
        verify(autoExecService).createReleaseStmtJob(eq(next), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService, never()).createReleaseStmtJob(eq(done), anyString(), anyBoolean(), any(), anyString(), any());
        verify(approvalStateService).updateApprovalStatus(802L, ApprovalStatus.RUNNING, null);
    }

    @Test
    public void perTicketRetryKeepsFailedTicketInsteadOfAdvancingToLaterTicket() {
        var release = buildRelease(801L, ProdReleaseStatus.PARTIAL_FAILED); release.setApprovalId(802L);
        release.setExecutionMode(com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode.PER_TICKET_CONFIRM);
        release.setExecutionTicketOrder("[100,101]"); release.setActiveTicketId(100L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.EXEC_FAIL);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.PARTIAL_FAILED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        var failed = buildReleaseStmt(800L, 801L, "FAILED"); failed.setSourceTicketId(100L); failed.setSeq(1);
        var later = buildReleaseStmt(803L, 801L, "PENDING"); later.setSourceTicketId(101L); later.setSeq(2);
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(failed, later));
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(failed, later));
        when(stmtMapper.firstPendingStmt(801L, 10L, "prod_db")).thenReturn(failed);
        service.executeRelease(PUID, UID, 801L);
        verify(releaseMapper).updateActiveTicketId(801L, 100L);
        verify(autoExecService).createReleaseStmtJob(eq(failed), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService, never()).createReleaseStmtJob(eq(later), anyString(), anyBoolean(), any(), anyString(), any());
    }

    @Test
    public void executeReleaseStartsPendingCorrectedGroupButNeverSuccessfulGroup() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        var done = buildReleaseStmt(800L, 801L, "SUCCESS"); done.setSeq(1);
        var corrected = buildReleaseStmt(803L, 801L, "PENDING"); corrected.setSeq(2);
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(done, corrected));
        when(stmtMapper.firstPendingStmt(801L, 10L, "prod_db")).thenReturn(corrected);
        service.executeRelease(PUID, UID, 801L);
        verify(autoExecService).createReleaseStmtJob(eq(corrected), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(autoExecService, never()).createReleaseStmtJob(eq(done), anyString(), anyBoolean(), any(), anyString(), anyString());
    }

    @Test
    public void executeReleaseWithNoRemainingUnitsCompletesSourceWithoutReplayingSql() {
        var release = buildRelease(801L, ProdReleaseStatus.APPROVED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        when(releaseMapper.queryById(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setBizId("release-approval"); approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval); when(approvalMapper.queryById(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE)).thenReturn(true);
        var done = buildReleaseStmt(800L, 801L, "SUCCESS"); done.setSourceTicketId(100L);
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(done));
        var source = buildTicket(100L, ApprovalStatus.WAIT_RELEASE, "PROD_DML");
        var info = JsonUtils.toObj(source.getTicketInfo(), ApprovalMO.class); info.setApprovalMode("VIA_RELEASE");
        source.setTicketInfo(JsonUtils.toJson(info)); when(approvalMapper.queryById(100L)).thenReturn(source);
        service.executeRelease(PUID, UID, 801L);
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(approvalStateService).updateApprovalStatus(100L, ApprovalStatus.FINISHED, null);
        verify(approvalStateService).completeExecution("release-approval");
    }

    @Test
    public void executeReleaseWithNoRemainingUnitsCompletesDirectProdDmlSource() {
        var release = buildRelease(811L, ProdReleaseStatus.APPROVED); release.setApprovalId(812L);
        when(releaseMapper.selectByIdForUpdate(811L)).thenReturn(release);
        when(releaseMapper.queryById(811L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(812L); approval.setBizId("release-approval-direct"); approval.setTicketStatus(ApprovalStatus.WAIT_EXEC);
        when(approvalMapper.selectByIdForUpdate(812L)).thenReturn(approval); when(approvalMapper.queryById(812L)).thenReturn(approval);
        when(releaseStateMachine.transit(811L, Set.of(ProdReleaseStatus.APPROVED, ProdReleaseStatus.PAUSED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        when(releaseStateMachine.transit(811L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE)).thenReturn(true);
        var done = buildReleaseStmt(810L, 811L, "SUCCESS"); done.setSourceTicketId(110L);
        when(stmtMapper.queryByReleaseId(811L)).thenReturn(List.of(done));
        var source = buildTicket(110L, ApprovalStatus.WAIT_RELEASE, "PROD_DML", "DIRECT");
        when(approvalMapper.queryById(110L)).thenReturn(source);
        service.executeRelease(PUID, UID, 811L);
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(approvalStateService).updateApprovalStatus(110L, ApprovalStatus.FINISHED, null);
        verify(approvalStateService).completeExecution("release-approval-direct");
    }

    @Test
    public void reviseReleaseWaitsForOtherFailedGroupsBeforeReady() {
        var fo = prepareRevision();
        var current = stmtMapper.queryById(800L);
        var other = buildReleaseStmt(803L, 801L, "FAILED"); other.setProdDbName("other_db");
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(current, other));
        service.reviseReleaseStmt(PUID, UID, fo);
        verify(releaseStateMachine, never()).transit(801L, Set.of(ProdReleaseStatus.REVISING), ProdReleaseStatus.APPROVED);
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void reviseReleaseRejectsUnexecutedUnitEvenWhenClientSendsIt() {
        var fo = prepareRevision(); fo.getUnitChanges().get(0).setUnitId("unexecuted-unit");
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, UID, fo));
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void reviseRelease_preservesApprovalAndWaitsForExplicitExecution() {
        var fo = prepareRevision();
        service.reviseReleaseStmt(PUID, UID, fo);
        verifyNoInteractions(approvalControlService);
        // the applicant correcting their own returned statement needs no 处理工单 data auth on the prod database
        verifyNoInteractions(dmAuthServiceForBiz);
        verify(releaseMapper, never()).insert(any(DmProdReleaseDO.class));
        verify(stmtMapper, never()).deleteByStmtId(anyLong());
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(autoExecService, never()).startJob(anyString(), anyString());
        verify(approvalStateService).updateApprovalStatus(802L, ApprovalStatus.WAIT_EXEC, null);
        verify(releaseStateMachine).transit(801L, Set.of(ProdReleaseStatus.REVISING), ProdReleaseStatus.APPROVED);
    }

    @Test
    public void reviseRelease_ruleDenialNeverDispatches() {
        var fo = prepareRevision();
        var ruleCheck = (com.clougence.clouddm.console.web.component.governance.ReleaseRuleCheckService)
            ReflectionTestUtils.getField(service, "releaseRuleCheck");
        when(ruleCheck.check(anyLong(), anyString(), anyString(), anyString())).thenReturn("denied");
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, UID, fo));
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(approvalStateService, never()).resetExecutionProgress(anyLong());
    }

    @Test
    public void reviseRelease_rejectsOtherApplicantAndStaleSnapshot() {
        var fo = prepareRevision();
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, "other-user", fo));
        var locked = stmtMapper.queryByIdForUpdate(800L);
        locked.setExecStatus("SUCCESS");
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, UID, fo));
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void reviseRelease_activeAttemptNeverDispatches() {
        var fo = prepareRevision();
        var plan = sqlUnitJobAdapter.forRelease(stmtMapper.queryById(800L));
        plan.setActiveAttemptId("attempt-5");
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, UID, fo));
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void reviseRelease_unknownUnitMustBeChangedOrDeleted() {
        var fo = prepareRevision();
        var plan = sqlUnitJobAdapter.forRelease(stmtMapper.queryById(800L));
        var view = ((com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService)
            ReflectionTestUtils.getField(service, "sqlExecutionStates")).view(plan);
        var unknown = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO();
        var definition = new com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit(); definition.setUnitId("unknown-unit");
        unknown.setUnit(definition); unknown.setStatus("UNKNOWN");
        view.setUnits(List.of(view.getUnits().get(0), unknown));
        assertRevisionRejected(() -> service.reviseReleaseStmt(PUID, UID, fo));
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    private void assertRevisionRejected(Runnable action) {
        try { action.run(); fail("Expected revision rejection"); }
        catch (ErrorMessageException expected) { }
    }

    private com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReviseStmtFO prepareRevision() {
        var stmt = buildReleaseStmt(800L, 801L, "REVISION");
        stmt.setSourceTicketId(100L); stmt.setSourceStmtId(101L);
        when(stmtMapper.queryById(800L)).thenReturn(stmt);
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(stmt));
        var release = buildRelease(801L, ProdReleaseStatus.REVISING);
        release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.REVISING), ProdReleaseStatus.APPROVED)).thenReturn(true);
        var source = buildTicket(100L, ApprovalStatus.FINISHED, "PRE_DDL");
        source.setPrimaryUid(PUID); source.setOwnerUid(UID);
        when(approvalMapper.queryById(100L)).thenReturn(source);
        var plan = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO();
        plan.setId(900L); plan.setRevision(1); plan.setStatus("FAILED"); plan.setFullSql(stmt.getSqlContent());
        when(sqlUnitJobAdapter.forRelease(stmt)).thenReturn(plan);
        when(sqlUnitJobAdapter.isUnitRelease(stmt)).thenReturn(true);
        var states = mock(com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService.class);
        var view = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO();
        var failedUnit = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO();
        var definition = new com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit(); definition.setUnitId("failed-unit");
        failedUnit.setUnit(definition); failedUnit.setStatus("FAILED"); view.setUnits(List.of(failedUnit));
        when(states.view(plan)).thenReturn(view);
        var revised = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO();
        revised.setId(900L); revised.setRevision(2); revised.setFullSql("CREATE TABLE corrected(id int);");
        revised.setSqlHash(GovSqlHashUtils.hash(revised.getFullSql()));
        var replacement = new com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan(); replacement.setUnits(List.of(definition));
        when(sqlUnitJobAdapter.parse(anyLong(), anyString())).thenReturn(replacement);
        when(states.reviseFailedUnits(eq(900L), eq(1), anyMap(), eq("fix"), eq(UID))).thenReturn(revised);
        var revisedView = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO();
        var pending = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO();
        pending.setUnit(definition); pending.setStatus("PENDING"); revisedView.setUnits(List.of(pending));
        when(states.view(revised)).thenReturn(revisedView);
        ReflectionTestUtils.setField(service, "sqlExecutionStates", states);
        var config = mock(com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService.class, RETURNS_DEEP_STUBS);
        ReflectionTestUtils.setField(service, "revisionConfigService", config);
        ReflectionTestUtils.setField(service, "releaseRuleCheck",
            mock(com.clougence.clouddm.console.web.component.governance.ReleaseRuleCheckService.class));
        var ds = new com.clougence.clouddm.platform.dal.model.datasource.DmDsDO();
        ds.setId(10L); ds.setDsEnvId(1L); ds.setInstanceId("instance-2");
        when(dsMapper.queryDsIdentityById(10L)).thenReturn(ds);
        var fo = new com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReviseStmtFO();
        fo.setStmtId(800L); fo.setExpectedRevision(1); fo.setReason("fix");
        var change = new com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReviseStmtFO.UnitChange();
        change.setUnitId("failed-unit"); change.setSql(revised.getFullSql()); fo.setUnitChanges(List.of(change));
        return fo;
    }

    @Test
    public void executeFailedReleaseResumesWithoutChangingSqlOrReplayingSuccessfulGroup() {
        var release = buildRelease(801L, ProdReleaseStatus.PARTIAL_FAILED); release.setApprovalId(802L);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var approval = new DmApprovalDO(); approval.setId(802L); approval.setTicketStatus(ApprovalStatus.EXEC_FAIL);
        when(approvalMapper.selectByIdForUpdate(802L)).thenReturn(approval);
        when(releaseStateMachine.transit(801L, Set.of(ProdReleaseStatus.PARTIAL_FAILED), ProdReleaseStatus.EXECUTING)).thenReturn(true);
        var done = buildReleaseStmt(800L, 801L, "SUCCESS"); done.setSeq(1);
        var failed = buildReleaseStmt(803L, 801L, "FAILED"); failed.setSeq(2);
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(done, failed));
        when(stmtMapper.queryByReleaseId(801L)).thenReturn(List.of(done, failed));
        when(stmtMapper.firstPendingStmt(801L, 10L, "prod_db")).thenReturn(failed);
        service.executeRelease(PUID, UID, 801L);
        verify(stmtMapper).updateExecStatus(803L, "PENDING", null);
        verify(stmtMapper, never()).updateExecStatus(eq(800L), anyString(), any());
        verify(autoExecService).createReleaseStmtJob(eq(failed), anyString(), anyBoolean(), any(), anyString(), eq(UID));
        verify(approvalStateService).updateApprovalStatus(802L, ApprovalStatus.RUNNING, null);
        verify(stmtMapper, never()).updateById(any(DmProdReleaseStmtDO.class));
    }

    @Test
    public void retryRejectsUnknownOrActiveExecutionBeforeResettingAnyGroup() {
        var release = buildRelease(801L, ProdReleaseStatus.PARTIAL_FAILED);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var failed = buildReleaseStmt(803L, 801L, "FAILED");
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(failed));
        var plan = new com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO(); plan.setStatus("UNKNOWN");
        when(sqlUnitJobAdapter.forRelease(failed)).thenReturn(plan);
        var states = mock(com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService.class);
        ReflectionTestUtils.setField(service, "sqlExecutionStates", states);
        var view = new com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO(); view.setUnits(List.of());
        when(states.view(plan)).thenReturn(view);
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        plan.setStatus("FAILED"); plan.setActiveAttemptId("active");
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        verify(stmtMapper, never()).updateExecStatus(anyLong(), anyString(), any());
        verifyNoInteractions(autoExecService);
    }

    @Test
    public void retryRejectsReturnedOrRunningGroupAndRunningReleaseIsIdempotent() {
        var release = buildRelease(801L, ProdReleaseStatus.PARTIAL_FAILED);
        when(releaseMapper.selectByIdForUpdate(801L)).thenReturn(release);
        var failed = buildReleaseStmt(803L, 801L, "REVISION");
        when(stmtMapper.queryByReleaseIdForUpdate(801L)).thenReturn(List.of(failed));
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        failed.setExecStatus("EXECUTING");
        assertRevisionRejected(() -> service.executeRelease(PUID, UID, 801L));
        // A running release only recovers a lost write-back; it must not dispatch again.
        release.setStatus("EXECUTING"); service.executeRelease(PUID, UID, 801L);
        verify(autoExecService, never()).createReleaseStmtJob(any(), anyString(), anyBoolean(), any(), anyString(), anyString());
        verify(autoExecService, never()).startJob(anyString(), anyString());
    }

    @Test
    public void adminRepairRequiresAdministratorAndReason() {
        var release = buildRelease(901L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(901L)).thenReturn(release);
        assertRevisionRejected(() -> service.adminRetryRelease(PUID, UID, 901L, "stuck"));
        assertRevisionRejected(() -> service.adminRetryRelease(PUID, PUID, 901L, "  "));
        release.setStatus("DONE");
        assertRevisionRejected(() -> service.adminFinishRelease(PUID, PUID, 901L, "DONE", "stuck"));
        verifyNoInteractions(releaseStateMachine);
    }

    @Test
    public void adminFinishDoneVoidsRunningWorkAndAggregatesThroughNormalCompletion() {
        var release = buildRelease(901L, ProdReleaseStatus.EXECUTING);
        when(releaseMapper.selectByIdForUpdate(901L)).thenReturn(release);
        var done = buildReleaseStmt(910L, 901L, "SUCCESS");
        var stuck = buildReleaseStmt(911L, 901L, "EXECUTING"); stuck.setSeq(2);
        when(stmtMapper.queryByReleaseIdForUpdate(901L)).thenReturn(List.of(done, stuck));
        doAnswer(call -> {
            if (Long.valueOf(911L).equals(call.getArgument(0))) stuck.setExecStatus(call.getArgument(1));
            return 1;
        }).when(stmtMapper).updateExecStatus(anyLong(), anyString(), any());
        var job = new com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO(); job.setBizId("job-911");
        var jobs = ((com.clougence.clouddm.platform.dal.access.ExecutionDal) ReflectionTestUtils.getField(service, "execDal")).autoJobMapper();
        when(jobs.queryByDependOnReleaseStmtId(911L)).thenReturn(job);
        when(releaseStateMachine.transit(901L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE)).thenReturn(true);

        service.adminFinishRelease(PUID, PUID, 901L, "DONE", "applied manually");

        verify(autoExecService).deleteJob("job-911");
        verify(releaseSegmentService).adminSettle(stuck, true, "applied manually");
        verify(stmtMapper).updateExecStatus(911L, "SUCCESS", null);
        verify(stmtMapper, never()).updateExecStatus(eq(910L), anyString(), any());
        verify(releaseStateMachine).transit(901L, Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE);
    }

    private DmProdReleaseDO buildRelease(long id, ProdReleaseStatus status) {
        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setId(id);
        release.setReleaseNo("REL-" + id);
        release.setStatus(status.name());
        release.setPrimaryUid(PUID);
        release.setCreatorUid(UID);
        release.setApprovalId(0L);
        return release;
    }

    private DmProdReleaseStmtDO buildReleaseStmt(long id, long releaseId, String execStatus) {
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setId(id);
        stmt.setReleaseId(releaseId);
        stmt.setProdDsId(10L);
        stmt.setProdDbName("prod_db");
        stmt.setSeq(1);
        stmt.setSqlContent("CREATE TABLE t(id int);");
        stmt.setHash(GovSqlHashUtils.hash("CREATE TABLE t(id int);"));
        stmt.setExecStatus(execStatus);
        return stmt;
    }
}
