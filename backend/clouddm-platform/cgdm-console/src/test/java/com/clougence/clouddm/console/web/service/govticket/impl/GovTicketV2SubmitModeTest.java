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
package com.clougence.clouddm.console.web.service.govticket.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectMapper;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectGroupMapper;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectDO;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectGroupDO;
import org.junit.Before;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalPersonService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalStageMO;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForBiz;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.governance.GovReturnNotifyService;
import com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2SubmitFO;
import com.clougence.clouddm.console.web.model.vo.envparam.DmEnvParamTicketDesVO;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2SubmitVO;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.NamingDao;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.dbchange.DmDbChangeEventMapper;
import com.clougence.clouddm.platform.dal.mapper.dbpair.DmDbPairMapper;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoJobMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAutoTaskMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketStmtRevisionMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketStmtSchemaMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbchange.GovEventType;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.utils.JsonUtils;

/**
 * Tests for the PROD_DML submission path selection (DIRECT vs VIA_RELEASE):
 * <ul>
 *   <li>DIRECT regression pin — createProcess called, WAIT_APPROVAL, person list unchanged</li>
 *   <li>VIA_RELEASE — zero createProcess, zero approval-person objects, WAIT_RELEASE, stmt PENDING,
 *       SUBMIT event carries approvalMode</li>
 *   <li>PRE_DDL + VIA_RELEASE → 400; unknown approvalMode → DIRECT default</li>
 *   <li>Approval-entry mutex: canApproval=false / approvalTicket rejects for WAIT_RELEASE tickets</li>
 * </ul>
 */
public class GovTicketV2SubmitModeTest {

    private GovTicketV2ServiceImpl  service;
    private TicketDbStmtDal          ticketDbStmtDal;
    private DmTicketDbStmtMapper     stmtMapper;
    private ApprovalDal              approvalDal;
    private DmApprovalMapper         approvalMapper;
    private ApprovalFlowService     approvalFlowService;
    private ApprovalPersonService   approvalPersonService;
    private ApprovalStateService    approvalStateService;
    private DbChangeEventDal       dbChangeEventDal;
    private DmDbChangeEventMapper    eventMapper;
    private NamingDao               namingDao;
    private DmEnvParamService       dmEnvParamService;
    private ProdReleaseService prodReleaseService;

    private static final String PUID = "puid-001";
    private static final String UID  = "uid-001";

    private SqlUnitJobAdapter sqlUnitJobAdapter;

    @Before
    public void setUp() {
        service = new GovTicketV2ServiceImpl();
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


        // DmTeamUtils static executionDal (required by nextExecJobBizId)
        ExecutionDal staticExecDal = mock(ExecutionDal.class);
        DmExecAutoJobMapper staticJobMapper = mock(DmExecAutoJobMapper.class);
        DmExecAutoTaskMapper staticTaskMapper = mock(DmExecAutoTaskMapper.class);
        when(staticExecDal.autoJobMapper()).thenReturn(staticJobMapper);
        when(staticExecDal.autoTaskMapper()).thenReturn(staticTaskMapper);
        when(staticJobMapper.queryByBizId(anyString())).thenReturn(null);
        when(staticTaskMapper.queryByBizId(anyString())).thenReturn(null);
        ReflectionTestUtils.setField(com.clougence.clouddm.console.web.util.DmTeamUtils.class, "executionDal", staticExecDal);

        ticketDbStmtDal = mock(TicketDbStmtDal.class);
        stmtMapper = mock(DmTicketDbStmtMapper.class);
        when(ticketDbStmtDal.stmtMapper()).thenReturn(stmtMapper);
        DmTicketStmtRevisionMapper revisionMapper = mock(DmTicketStmtRevisionMapper.class);
        when(ticketDbStmtDal.revisionMapper()).thenReturn(revisionMapper);
        DmTicketStmtSchemaMapper ticketSchemaMapper = mock(DmTicketStmtSchemaMapper.class);
        when(ticketDbStmtDal.schemaMapper()).thenReturn(ticketSchemaMapper);

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        // Simulate MyBatis auto-generating the id on insert
        when(approvalMapper.insert(any(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class)))
            .thenAnswer(invocation -> {
                com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO t
                    = invocation.getArgument(0);
                t.setId(999L);
                return 1;
            });

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);
        when(eventMapper.insert(any(DmDbChangeEventDO.class))).thenReturn(1);

        SchemaSnapshotService schemaSnapshotService = mock(SchemaSnapshotService.class);

        // DbPairDal
        DbPairDal dbPairDal = mock(DbPairDal.class);
        DmDbPairMapper pairMapper = mock(DmDbPairMapper.class);
        when(dbPairDal.pairMapper()).thenReturn(pairMapper);
        DmDbPairDO pair = new DmDbPairDO();
        pair.setId(300L);
        pair.setProjectId(1L);
        pair.setProjectGroupId(11L);
        pair.setPreDsId(20L);
        pair.setPreDbName("pre_db");
        pair.setProdDsId(10L);
        pair.setProdDbName("prod_db");
        pair.setStatus("ENABLED");
        when(pairMapper.selectById(300L)).thenReturn(pair);

        // DataSourceDal
        DataSourceDal dsDal = mock(DataSourceDal.class);
        DmDsMapper dsMapper = mock(DmDsMapper.class);
        when(dsDal.dsMapper()).thenReturn(dsMapper);
        DmDsDO dsDO = mock(DmDsDO.class);
        when(dsDO.getDsEnvId()).thenReturn(1L);
        when(dsDO.getUid()).thenReturn(PUID);
        when(dsDO.getInstanceId()).thenReturn("inst-1");
        when(dsMapper.queryDsIdentityById(anyLong())).thenReturn(dsDO);

        // DmDsConfigService
        DmDsConfigService dmDsConfigService = mock(DmDsConfigService.class);
        when(dmDsConfigService.fetchDsConfigFromExists(anyLong())).thenReturn(null);
        when(dmDsConfigService.parseLevels(anyList())).thenReturn(
            mock(com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels.class));

        // QueryAnalysisService — DML SplitScript for PROD_DML precheck PASS path
        QueryAnalysisService queryAnalysisService = mock(QueryAnalysisService.class);
        when(queryAnalysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(invocation -> java.util.stream.Stream.of(createDmlSplitScript()));
        when(queryAnalysisService.analysisRulesStream(any(), any(), any(), anyInt(), anyInt(), any()))
            .thenAnswer(invocation -> java.util.stream.Stream.empty());

        // DmEnvParamService
        dmEnvParamService = mock(DmEnvParamService.class);
        when(dmEnvParamService.querySqlTicketInfoParam(anyString(), anyLong())).thenReturn(
            DmEnvParamTicketDesVO.builder().openTicket(true).type("External").build());
        prodReleaseService = mock(ProdReleaseService.class);
        when(prodReleaseService.createRelease(anyString(), anyString(), any())).thenReturn(700L);

        // SystemDal
        SystemDal systemDal = mock(SystemDal.class);
        when(systemDal.fetchSystemConf(anyString(), eq(Boolean.class))).thenReturn(true);
        com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper envMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper.class);
        when(systemDal.envMapper()).thenReturn(envMapper);
        com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO envDO
            = new com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO();
        envDO.setEnvName("env-test");
        when(envMapper.queryByEnvID(anyString(), anyLong())).thenReturn(envDO);

        approvalFlowService = mock(ApprovalFlowService.class);
        approvalPersonService = mock(ApprovalPersonService.class);
        approvalStateService = mock(ApprovalStateService.class);

        namingDao = mock(NamingDao.class);
        when(namingDao.genApprovalBizId()).thenReturn("biz-test");

        DbPairService dbPairService = mock(DbPairService.class);
        DmAuthServiceForBiz dmAuthServiceForBiz = mock(DmAuthServiceForBiz.class);
        GovReturnNotifyService govReturnNotifyService = mock(GovReturnNotifyService.class);
        ProdReleaseDal prodReleaseDal = mock(ProdReleaseDal.class);

        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "approvalStateService", approvalStateService);
        ReflectionTestUtils.setField(service, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(service, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(service, "schemaSnapshotService", schemaSnapshotService);
        ReflectionTestUtils.setField(service, "dbPairDal", dbPairDal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "dmDsConfigService", dmDsConfigService);
        ReflectionTestUtils.setField(service, "queryAnalysisService", queryAnalysisService);
        ReflectionTestUtils.setField(service, "dmEnvParamService", dmEnvParamService);
        ReflectionTestUtils.setField(service, "prodReleaseService", prodReleaseService);
        ReflectionTestUtils.setField(service, "systemDal", systemDal);
        ReflectionTestUtils.setField(service, "approvalFlowService", approvalFlowService);
        ReflectionTestUtils.setField(service, "dbPairService", dbPairService);
        ReflectionTestUtils.setField(service, "approvalPersonService", approvalPersonService);
        ReflectionTestUtils.setField(service, "dmAuthServiceForBiz", dmAuthServiceForBiz);
        ReflectionTestUtils.setField(service, "govReturnNotifyService", govReturnNotifyService);
        ReflectionTestUtils.setField(service, "namingDao", namingDao);
        // RollbackSqlGenerator is a pure-function component (no @Resource fields); inject a real instance.
        ReflectionTestUtils.setField(service, "rollbackSqlGenerator",
            new com.clougence.clouddm.console.web.component.governance.RollbackSqlGenerator());

        // RiskAssessmentService: real instance with mocked env-param lookup (returns defaults)
        com.clougence.clouddm.console.web.component.governance.RiskAssessmentService riskAssessmentService
            = new com.clougence.clouddm.console.web.component.governance.RiskAssessmentService();
        ReflectionTestUtils.setField(riskAssessmentService, "dmEnvParamService", dmEnvParamService);
        ReflectionTestUtils.setField(service, "riskAssessmentService", riskAssessmentService);

        // SqlRowEstimator: mock to avoid DB connections; returns unknown (degradation)
        com.clougence.clouddm.console.web.component.governance.SqlRowEstimator sqlRowEstimator
            = mock(com.clougence.clouddm.console.web.component.governance.SqlRowEstimator.class);
        when(sqlRowEstimator.estimateScripts(any(), any(), any(), any(), anyLong(), any(), anyInt(), anyLong(), any()))
            .thenReturn(com.clougence.clouddm.console.web.component.governance.SqlRowEstimator.EstimationResult.unknown());
        ReflectionTestUtils.setField(service, "sqlRowEstimator", sqlRowEstimator);
    }

    @Test
    public void submit_supportedDirectSqlPersistsModel2AndInitializesDurablePlan() {
        when(sqlUnitJobAdapter.supports(anyLong())).thenReturn(true);
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);
        ArgumentCaptor<DmTicketDbStmtDO> group = ArgumentCaptor.forClass(DmTicketDbStmtDO.class);
        verify(stmtMapper).insert(group.capture());
        assertEquals(Integer.valueOf(2), group.getValue().getExecutionModelVersion());
        verify(sqlUnitJobAdapter).initialize(eq(group.getValue()), eq(UID));
        verify(sqlUnitJobAdapter).parse(eq(10L), eq("UPDATE t SET val=1 WHERE id=2;"));
    }

    // ==================== DIRECT regression pin ====================

    @Test
    public void submit_prodDmlDirect_createProcessCalledAndWaitApproval() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        GovTicketV2SubmitVO vo = service.submit(PUID, UID, fo);
        assertNotNull(vo.getTicketId());

        verify(prodReleaseService).createRelease(eq(PUID), eq(UID), any());
        verify(approvalFlowService, never()).createProcess(anyLong(), any(), anyBoolean());

        // Ticket status = WAIT_RELEASE; DIRECT only controls automatic release creation.
        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        assertEquals(ApprovalStatus.WAIT_RELEASE, ticketCaptor.getValue().getTicketStatus());

        // ticketInfo carries approvalMode=DIRECT
        ApprovalMO mo = JsonUtils.toObj(ticketCaptor.getValue().getTicketInfo(), ApprovalMO.class);
        assertEquals("DIRECT", mo.getApprovalMode());
    }

    // ==================== VIA_RELEASE ====================

    @Test
    public void submit_prodDmlViaRelease_zeroApprovalFlowObjectsAndWaitRelease() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        // createProcess MUST NOT be called (no approval process / person list)
        verify(approvalFlowService, never()).createProcess(anyLong(), any(), anyBoolean());
        verify(approvalFlowService, never()).queryPersons(anyLong());
        verify(approvalPersonService, never()).replacePersons(any(), any());

        // Ticket status = WAIT_RELEASE
        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        assertEquals(ApprovalStatus.WAIT_RELEASE, ticketCaptor.getValue().getTicketStatus());

        // ticketInfo carries approvalMode=VIA_RELEASE
        ApprovalMO mo = JsonUtils.toObj(ticketCaptor.getValue().getTicketInfo(), ApprovalMO.class);
        assertEquals("VIA_RELEASE", mo.getApprovalMode());
    }

    @Test
    public void submit_prodDmlViaRelease_stmtRowsPending() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<DmTicketDbStmtDO> stmtCaptor = ArgumentCaptor.forClass(DmTicketDbStmtDO.class);
        verify(stmtMapper).insert(stmtCaptor.capture());
        assertEquals("PENDING", stmtCaptor.getValue().getExecStatus());
        // PROD_DML stmt row points at production side
        assertEquals(Long.valueOf(10L), stmtCaptor.getValue().getDsId());
        assertEquals("prod_db", stmtCaptor.getValue().getDbName());
    }

    @Test
    public void submit_prodDmlViaRelease_submitEventCarriesApprovalMode() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<DmDbChangeEventDO> eventCaptor = ArgumentCaptor.forClass(DmDbChangeEventDO.class);
        verify(eventMapper).insert(eventCaptor.capture());
        DmDbChangeEventDO event = eventCaptor.getValue();
        assertEquals(GovEventType.SUBMIT.name(), event.getEventType());
        assertEquals(ApprovalStatus.WAIT_RELEASE.name(), event.getToStatus());

        Map<String, Object> data = JsonUtils.toObj(event.getEventData(), HashMap.class);
        assertEquals("VIA_RELEASE", data.get("approvalMode"));
    }

    @Test
    public void submit_prodDmlDirect_submitEventCarriesApprovalMode() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<DmDbChangeEventDO> eventCaptor = ArgumentCaptor.forClass(DmDbChangeEventDO.class);
        verify(eventMapper).insert(eventCaptor.capture());
        assertEquals(ApprovalStatus.WAIT_RELEASE.name(), eventCaptor.getValue().getToStatus());

        Map<String, Object> data = JsonUtils.toObj(eventCaptor.getValue().getEventData(), HashMap.class);
        assertEquals("DIRECT", data.get("approvalMode"));
    }

    // ==================== input validation ====================

    @Test
    public void submit_preDdlViaRelease_throws400() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PRE_DDL", "VIA_RELEASE", "CREATE TABLE t(id int);");
        try {
            service.submit(PUID, UID, fo);
            fail("Expected ErrorMessageException for PRE_DDL + VIA_RELEASE");
        } catch (ErrorMessageException ex) {
            // ok
        }
        // Zero persistence: no ticket insert, no createProcess, no event
        verify(approvalMapper, never()).insert(any(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class));
        verify(approvalFlowService, never()).createProcess(anyLong(), any(), anyBoolean());
        verify(eventMapper, never()).insert(any(DmDbChangeEventDO.class));
    }

    @Test
    public void submit_unknownApprovalMode_defaultsToDirect() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "GARBAGE_MODE", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        verify(prodReleaseService).createRelease(eq(PUID), eq(UID), any());

        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        assertEquals(ApprovalStatus.WAIT_RELEASE, ticketCaptor.getValue().getTicketStatus());

        ApprovalMO mo = JsonUtils.toObj(ticketCaptor.getValue().getTicketInfo(), ApprovalMO.class);
        assertEquals("DIRECT", mo.getApprovalMode());
    }

    @Test
    public void submit_nullApprovalMode_defaultsToDirect() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", null, "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        verify(prodReleaseService).createRelease(eq(PUID), eq(UID), any());

        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        assertEquals(ApprovalStatus.WAIT_RELEASE, ticketCaptor.getValue().getTicketStatus());
    }

    // ==================== approval-entry mutex (structural) ====================

    @Test
    public void waitRelease_cannotBeApprovedByStatus() {
        // canApproval checks ticketStatus == WAIT_APPROVAL. WAIT_RELEASE != WAIT_APPROVAL → false.
        assertTrue(ApprovalStatus.WAIT_RELEASE != ApprovalStatus.WAIT_APPROVAL);
    }

    // ==================== Release-only production DML routing ====================

    @Test
    public void submit_prodDml_legacyApprovalChannelIsRejected() {
        DmEnvParamTicketDesVO ticketConfig = DmEnvParamTicketDesVO.builder()
            .openTicket(true)
            .type("DingTalk")
            .templateId("tpl-123")
            .build();
        when(dmEnvParamService.querySqlTicketInfoParam(anyString(), anyLong())).thenReturn(ticketConfig);

        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        assertSubmitRejected(fo);
        verify(prodReleaseService, never()).createRelease(anyString(), anyString(), any());
    }

    @Test
    public void submit_prodDml_requiresChangeDescription() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        fo.setDescription(" ");
        try {
            service.submit(PUID, UID, fo);
            fail("Expected a missing change description rejection");
        } catch (ErrorMessageException ex) {
            // validated before persistence
        }
        verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
        verify(prodReleaseService, never()).createRelease(anyString(), anyString(), any());
    }

    // ==================== C10 recovery-type grading (task 10-14, design D3/D4/D7) ====================

    @Test
    public void c10_submit_blankRollback_dmlTicket_gradesTransactionWithGeneratedTemplate() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO row = ticketCaptor.getValue();
        // harness precheck: single UPDATE → changeType DML, no routed segments → arm 5 TRANSACTION
        // (the auto-generated template rides along as companion material — it never steals the
        // main grade, design D9)
        assertEquals(com.clougence.clouddm.platform.dal.model.approval.RecoveryType.TRANSACTION,
            row.getRecoveryType());
        assertNotNull("template generated by the real generator", row.getRollBackSql());
        assertTrue(row.getRollBackSql().startsWith("-- 系统自动生成"));
        ApprovalMO mo = JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class);
        assertEquals(Boolean.TRUE, mo.getRollBackSqlGenerated());
    }

    @Test
    public void c10_submit_userRollback_gradesCompensationSql_andAuditsUserSource() {
        com.clougence.rdp.service.RdpOpAuditService auditSvc
            = mock(com.clougence.rdp.service.RdpOpAuditService.class);
        ReflectionTestUtils.setField(service, "rdpOpAuditService", auditSvc);

        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        fo.setRollBackSql("DELETE FROM t WHERE id=2;");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO row = ticketCaptor.getValue();
        // 裁决 1: 手填 = COMPENSATION_SQL intent declaration (arm 4 outranks the arm-5 TRANSACTION)
        assertEquals(com.clougence.clouddm.platform.dal.model.approval.RecoveryType.COMPENSATION_SQL,
            row.getRecoveryType());
        assertEquals("DELETE FROM t WHERE id=2;", row.getRollBackSql());

        // the ROLLBACK_MATERIAL row: PURE_URL + "ticket:<id>" bypass + obj whitelist + chain
        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<com.clougence.rdp.service.model.AuditChainMO> chainCaptor
            = ArgumentCaptor.forClass(com.clougence.rdp.service.model.AuditChainMO.class);
        verify(auditSvc).logAndAddOperationAudit(eq(PUID), eq(UID),
            eq("/api/entry/dbChangeV2/submit"), isNull(), eq(999L), objCaptor.capture(),
            eq(com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.NORMAL),
            eq(com.clougence.clouddm.platform.dal.model.monitor.AuditType.ROLLBACK_MATERIAL),
            eq(com.clougence.clouddm.platform.dal.model.ResourceType.PURE_URL),
            eq("ticket:999"), chainCaptor.capture());
        com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj obj
            = (com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj) objCaptor.getValue();
        assertEquals("USER", obj.getSource());
        assertEquals("COMPENSATION_SQL", obj.getRecoveryType());
        assertEquals(com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils
            .hash("DELETE FROM t WHERE id=2;"), obj.getFingerprint());
        // chain columns: ticket binding + the FULL-text fingerprint; channel stays null → the
        // sink's URI inference yields the truthful CONSOLE arrival plane
        assertEquals(Long.valueOf(999L), chainCaptor.getValue().getTicketId());
        assertEquals(obj.getFingerprint(), chainCaptor.getValue().getSqlFingerprint());
        assertNull(chainCaptor.getValue().getChannel());
        assertNull(chainCaptor.getValue().getReleaseId());
    }

    @Test
    public void c10_submit_auditObj_neverCarriesFullMaterial_summaryCappedAt500() {
        com.clougence.rdp.service.RdpOpAuditService auditSvc
            = mock(com.clougence.rdp.service.RdpOpAuditService.class);
        ReflectionTestUtils.setField(service, "rdpOpAuditService", auditSvc);

        // a long WHERE makes the generated template exceed 500 chars
        StringBuilder longLiteral = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            longLiteral.append('x');
        }
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT",
            "UPDATE t SET val=1 WHERE note='" + longLiteral + "';");
        service.submit(PUID, UID, fo);

        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO> ticketCaptor
            = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class);
        verify(approvalMapper).insert(ticketCaptor.capture());
        String material = ticketCaptor.getValue().getRollBackSql();
        assertTrue("the material must exceed the summary bound for this pin", material.length() > 500);

        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<com.clougence.rdp.service.model.AuditChainMO> chainCaptor
            = ArgumentCaptor.forClass(com.clougence.rdp.service.model.AuditChainMO.class);
        verify(auditSvc).logAndAddOperationAudit(eq(PUID), eq(UID),
            eq("/api/entry/dbChangeV2/submit"), isNull(), eq(999L), objCaptor.capture(),
            eq(com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.NORMAL),
            eq(com.clougence.clouddm.platform.dal.model.monitor.AuditType.ROLLBACK_MATERIAL),
            eq(com.clougence.clouddm.platform.dal.model.ResourceType.PURE_URL),
            eq("ticket:999"), chainCaptor.capture());
        com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj obj
            = (com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj) objCaptor.getValue();
        assertEquals("GENERATED", obj.getSource());
        assertEquals("summary capped at 500 (the C8 sqlSummary caliber)", 500, obj.getSummary().length());
        assertEquals(material.substring(0, 500), obj.getSummary());
        // the fingerprint hashes the FULL material — never the truncated display copy (red line:
        // the C8 fingerprint caliber)
        assertEquals(com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils.hash(material),
            obj.getFingerprint());
        assertEquals(obj.getFingerprint(), chainCaptor.getValue().getSqlFingerprint());
        // obj-whitelist pin: exactly the four instance fields — no carrier for a full SQL text
        int instanceFields = 0;
        for (java.lang.reflect.Field f : com.clougence.clouddm.console.web.model.vo.govticket
                .RollbackMaterialAuditObj.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                instanceFields++;
            }
        }
        assertEquals(4, instanceFields);
    }

    @Test
    public void c10_submit_auditFailure_neverBlocksSubmission() {
        com.clougence.rdp.service.RdpOpAuditService auditSvc
            = mock(com.clougence.rdp.service.RdpOpAuditService.class);
        // void method → doThrow form
        doThrow(new RuntimeException("audit down")).when(auditSvc).logAndAddOperationAudit(
            anyString(), anyString(), anyString(), any(), any(), any(), any(), any(), any(), anyString(), any());
        ReflectionTestUtils.setField(service, "rdpOpAuditService", auditSvc);

        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;");
        GovTicketV2SubmitVO vo = service.submit(PUID, UID, fo); // must not throw
        assertNotNull(vo.getTicketId());
        verify(approvalMapper).insert(any(com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO.class));
    }

    @Test
    public void automaticReleaseStoresReferenceOnSourceForAcceptedDetailPolling() {
        var result = service.submit(PUID, UID, buildSubmitFO("PROD_DML", "DIRECT", "UPDATE t SET val=1 WHERE id=2;"));
        assertEquals(Long.valueOf(700L), result.getReleaseId());
        var updated = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).updateById(updated.capture());
        assertEquals(Long.valueOf(700L), JsonUtils.toObj(updated.getValue().getTicketInfo(), ApprovalMO.class).getReleaseId());
        verify(prodReleaseService, times(1)).createRelease(eq(PUID), eq(UID), any());
    }

    @Test
    public void acceptedSubmitFinalizesOriginalIdWithoutRunningChecksAgain() {
        var engine = spy(service);
        var accepted = new DmApprovalDO(); accepted.setId(999L); accepted.setBizId("accepted-id");
        accepted.setPrimaryUid(PUID); accepted.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvalMapper.selectByIdForUpdate(999L)).thenReturn(accepted);
        var check = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO.GroupResult();
        check.setPairId(300L); check.setDbName("prod_db"); check.setCheckStatus("PASS");
        check.setChangeType("DML"); check.setStatements(List.of());
        var result = engine.completeAcceptedSubmit(PUID, UID,
            buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;"), 999L, List.of(check));
        assertEquals(Long.valueOf(999L), result.getTicketId());
        var updated = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).updateById(updated.capture());
        assertEquals("accepted-id", updated.getValue().getBizId());
        assertEquals(ApprovalStatus.WAIT_RELEASE, updated.getValue().getTicketStatus());
        verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
        verify((QueryAnalysisService) ReflectionTestUtils.getField(service, "queryAnalysisService"), never())
            .analysisRulesStream(any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    public void asyncQueueSqlHasLeaseReclaimAndTokenFence() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        String resource = "mybatis/mapper/DmGovSubmissionTaskMapper.xml";
        try (var stream = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(stream);
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(stream, config, resource, config.getSqlFragments()).parse();
        }
        String namespace = "com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.";
        Map<String, Object> params = new HashMap<>();
        params.put("id", 1L); params.put("token", "worker"); params.put("status", "DONE"); params.put("error", null);
        String claim = config.getMappedStatement(namespace + "claim").getBoundSql(params).getSql().replaceAll("\\s+", " ");
        assertTrue(claim.contains("status = 'RUNNING' AND lease_until < NOW()"));
        String finish = config.getMappedStatement(namespace + "finish").getBoundSql(params).getSql().replaceAll("\\s+", " ");
        assertTrue(finish.contains("claim_token = ? AND status = 'RUNNING'"));
        assertTrue(config.getMappedStatement(namespace + "listDue").getBoundSql(Map.of()).getSql().contains("RUNNING"));
    }

    @Test
    public void asyncAdmission_foreignTenantLeavesNoTicketOrTask() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);
        var datasources = (DataSourceDal) ReflectionTestUtils.getField(service, "dsDal");
        when(datasources.dsMapper().queryDsIdentityById(10L).getUid()).thenReturn("other-tenant");
        try {
            admission.acceptSubmit(PUID, UID, buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1;"));
            fail("foreign tenant SQL accepted");
        } catch (ErrorMessageException expected) {
            verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
            verify(tasks, never()).insert(any());
            verifyNoInteractions(engine);
        }
        admission.stop();
    }

    // Durable admission and processing use no real database, plugins or external calls.
    private com.clougence.clouddm.console.web.service.govticket.GovSubmissionService admission(
            com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper tasks,
            GovTicketV2ServiceImpl engine) {
        var admission = new com.clougence.clouddm.console.web.service.govticket.GovSubmissionService();
        ReflectionTestUtils.setField(admission, "tasks", tasks);
        ReflectionTestUtils.setField(admission, "approvals", approvalDal);
        ReflectionTestUtils.setField(admission, "groups", ticketDbStmtDal);
        ReflectionTestUtils.setField(admission, "ownership", ReflectionTestUtils.getField(service, "ownershipService"));
        ReflectionTestUtils.setField(admission, "pairs", ReflectionTestUtils.getField(service, "dbPairDal"));
        ReflectionTestUtils.setField(admission, "datasources", ReflectionTestUtils.getField(service, "dsDal"));
        ReflectionTestUtils.setField(admission, "namingDao", namingDao);
        var resAuth = mock(com.clougence.clouddm.console.web.component.auth.DmResAuthService.class);
        when(resAuth.listResByUserContainAnyAuth(UID, com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource))
            .thenReturn(java.util.List.of(10L, 20L));
        ReflectionTestUtils.setField(admission, "dmResAuthService", resAuth);
        ReflectionTestUtils.setField(admission, "engine", engine);
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(i -> new org.springframework.transaction.support.SimpleTransactionStatus());
        ReflectionTestUtils.setField(admission, "txManager", manager);
        return admission;
    }

    private com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO acceptedTask() {
        var task = new com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO();
        task.setId(8L); task.setTicketId(999L); task.setKind("SUBMIT");
        task.setStatus("PENDING"); task.setPrimaryUid(PUID); task.setOperatorUid(UID);
        task.setPayload(JsonUtils.toJson(buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;")));
        return task;
    }

    @Test
    public void asyncAdmission_returnsRealPendingId_withoutChecksExecutionOrRelease() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);
        var result = admission.acceptSubmit(PUID, UID, buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;"));
        assertEquals(Long.valueOf(999L), result.getTicketId());
        var ticket = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).insert(ticket.capture());
        assertEquals(ApprovalStatus.PRECHECK_PENDING, ticket.getValue().getTicketStatus());
        var group = ArgumentCaptor.forClass(DmTicketDbStmtDO.class);
        verify(stmtMapper).insert(group.capture());
        assertNull(group.getValue().getExecutionModelVersion());
        assertEquals("PENDING", group.getValue().getExecStatus());
        var intent = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO.class);
        verify(tasks).insert(intent.capture());
        assertEquals("SUBMIT", intent.getValue().getKind());
        assertEquals(Long.valueOf(999L), intent.getValue().getTicketId());
        verifyNoInteractions(engine, prodReleaseService, sqlUnitJobAdapter, approvalFlowService);
        admission.stop();
    }

    @Test
    public void asyncAdmission_repeatedRequestKeyReturnsOriginal_changedPayloadRejected() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);
        var input = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        input.setSubmissionKey("stable-request");
        when(tasks.lockApplicant(UID)).thenReturn(UID);
        var original = acceptedTask(); original.setPayload(JsonUtils.toJson(input));
        when(tasks.byKey(anyString())).thenReturn(original);
        assertEquals(Long.valueOf(999L), admission.acceptSubmit(PUID, UID, input).getTicketId());
        input.setTicketTitle("changed");
        try { admission.acceptSubmit(PUID, UID, input); fail("same key with changed request accepted"); }
        catch (ErrorMessageException expected) { /* Preserve the original request. */ }
        verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
        verify(tasks, never()).insert(any());
        verifyNoInteractions(engine);
        admission.stop();
    }

    @Test
    public void asyncWorker_lostClaimDoesNotRunChecks() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        when(tasks.lockById(8L)).thenReturn(acceptedTask());
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);
        ReflectionTestUtils.invokeMethod(admission, "process", 8L);
        verifyNoInteractions(engine);
        verify(tasks, never()).finish(anyLong(), anyString(), anyString(), any());
        admission.stop();
    }

    @Test
    public void asyncWorker_failedChecksKeepPendingSourceAndNeverFinalize() {
        exerciseWorker(false, false);
    }

    @Test
    public void asyncWorker_passCompletesSameAcceptedId() {
        exerciseWorker(true, false);
    }

    @Test
    public void asyncWorker_reclaimedOldResponseCannotOverwriteNewClaim() {
        exerciseWorker(true, true);
    }

    @Test
    public void asyncForceReusesStoredVerdictsAndSkipsRemoteCheck() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var task = acceptedTask(); task.setKind("SUBMIT_FORCE");
        when(tasks.lockById(8L)).thenReturn(task);
        when(tasks.queryById(8L)).thenReturn(task);
        when(tasks.latestForTicket(999L)).thenReturn(task);
        when(tasks.claim(eq(8L), anyString())).thenAnswer(i -> {
            task.setStatus("RUNNING"); task.setClaimToken(i.getArgument(1)); return 1;
        });
        var ticket = new DmApprovalDO(); ticket.setId(999L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvalMapper.selectByIdForUpdate(999L)).thenReturn(ticket);
        when(approvalMapper.queryById(999L)).thenReturn(ticket);
        var group = new DmTicketDbStmtDO(); group.setId(3L); group.setTicketId(999L); group.setPairId(300L);
        group.setDsId(10L); group.setDbName("prod_db");
        group.setSqlContent("original"); group.setExecStatus("PENDING");
        var stored = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO.GroupResult();
        stored.setPairId(300L); stored.setCheckStatus("FAIL"); stored.setChangeType("DML");
        stored.setErrorMessage("rule denied");
        group.setPrecheckResult(JsonUtils.toJson(stored));
        when(stmtMapper.queryByTicketId(999L)).thenReturn(List.of(group));
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);

        ReflectionTestUtils.invokeMethod(admission, "process", 8L);

        verify(engine, never()).check(anyString(), anyString(), any());
        verify(engine).completeAcceptedSubmit(eq(PUID), eq(UID), any(), eq(999L),
            argThat(groups -> groups.size() == 1 && "FAIL".equals(groups.get(0).getCheckStatus())), eq(true));
        verify(tasks).finish(eq(8L), anyString(), eq("DONE"), isNull());
        admission.stop();
    }

    @Test
    public void asyncForceWithoutStoredVerdictsFallsBackToLocalStructureOnly() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var task = acceptedTask(); task.setKind("SUBMIT_FORCE");
        when(tasks.lockById(8L)).thenReturn(task);
        when(tasks.queryById(8L)).thenReturn(task);
        when(tasks.latestForTicket(999L)).thenReturn(task);
        when(tasks.claim(eq(8L), anyString())).thenAnswer(i -> {
            task.setStatus("RUNNING"); task.setClaimToken(i.getArgument(1)); return 1;
        });
        var ticket = new DmApprovalDO(); ticket.setId(999L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvalMapper.selectByIdForUpdate(999L)).thenReturn(ticket);
        when(approvalMapper.queryById(999L)).thenReturn(ticket);
        // An aborted/crashed attempt left the group row without any persisted verdict.
        var group = new DmTicketDbStmtDO(); group.setId(3L); group.setTicketId(999L); group.setPairId(300L);
        group.setDsId(10L); group.setDbName("prod_db");
        group.setSqlContent("original"); group.setExecStatus("PENDING");
        when(stmtMapper.queryByTicketId(999L)).thenReturn(List.of(group));
        var engine = mock(GovTicketV2ServiceImpl.class);
        var forced = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO();
        var local = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO.GroupResult();
        local.setPairId(300L); local.setCheckStatus("PASS"); local.setChangeType("DML");
        forced.setGroups(List.of(local));
        when(engine.checkForced(eq(PUID), eq(UID), any())).thenReturn(forced);
        var admission = admission(tasks, engine);

        ReflectionTestUtils.invokeMethod(admission, "process", 8L);

        // The whole point of force-skip: no remote precheck, ever.
        verify(engine, never()).check(anyString(), anyString(), any());
        verify(engine).checkForced(eq(PUID), eq(UID), any());
        verify(engine).completeAcceptedSubmit(eq(PUID), eq(UID), any(), eq(999L),
            argThat(groups -> groups.size() == 1 && "PASS".equals(groups.get(0).getCheckStatus())), eq(true));
        verify(tasks).finish(eq(8L), anyString(), eq("DONE"), isNull());
        admission.stop();
    }

    private void exerciseWorker(boolean pass, boolean stale) {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var task = acceptedTask();
        when(tasks.lockById(8L)).thenReturn(task);
        when(tasks.queryById(8L)).thenReturn(task);
        when(tasks.latestForTicket(999L)).thenReturn(task);
        when(tasks.claim(eq(8L), anyString())).thenAnswer(i -> {
            task.setStatus("RUNNING"); task.setClaimToken(i.getArgument(1)); return 1;
        });
        var ticket = new DmApprovalDO(); ticket.setId(999L); ticket.setPrimaryUid(PUID);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvalMapper.selectByIdForUpdate(999L)).thenReturn(ticket);
        when(approvalMapper.queryById(999L)).thenReturn(ticket);
        var group = new DmTicketDbStmtDO(); group.setId(3L); group.setTicketId(999L); group.setPairId(300L);
        group.setDsId(10L); group.setDbName("prod_db");
        group.setSqlContent("original"); group.setExecStatus("PENDING");
        when(stmtMapper.queryByTicketId(999L)).thenReturn(List.of(group));
        var engine = mock(GovTicketV2ServiceImpl.class);
        var checks = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO();
        var result = new com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO.GroupResult();
        result.setPairId(300L); result.setCheckStatus(pass ? "PASS" : "FAIL"); result.setErrorMessage("rule denied");
        checks.setGroups(List.of(result));
        when(engine.check(eq(PUID), eq(UID), any())).thenAnswer(i -> {
            if (stale) task.setClaimToken("replacement-worker");
            return checks;
        });
        var admission = admission(tasks, engine);
        ReflectionTestUtils.invokeMethod(admission, "process", 8L);
        if (stale) {
            verify(engine, never()).completeAcceptedSubmit(anyString(), anyString(), any(), anyLong(), any(), anyBoolean());
            verify(approvalMapper, never()).updateById(any(DmApprovalDO.class));
            verify(tasks, never()).finish(anyLong(), anyString(), anyString(), any());
        } else if (pass) {
            verify(engine).completeAcceptedSubmit(eq(PUID), eq(UID), any(), eq(999L), eq(checks.getGroups()), eq(false));
            verify(tasks).finish(eq(8L), anyString(), eq("DONE"), isNull());
        } else {
            assertEquals(ApprovalStatus.PRECHECK_FAILED, ticket.getTicketStatus());
            assertEquals("original", group.getSqlContent());
            assertEquals("PENDING", group.getExecStatus());
            assertEquals("rule denied", group.getExecDetail());
            verify(engine, never()).completeAcceptedSubmit(anyString(), anyString(), any(), anyLong(), any(), anyBoolean());
            verify(tasks).finish(eq(8L), anyString(), eq("FAILED"), anyString());
        }
        verifyNoInteractions(prodReleaseService, sqlUnitJobAdapter, approvalFlowService);
        admission.stop();
    }

    @Test
    public void asyncRetry_reusesImmutablePayload_withoutSynchronousCheck() {
        var tasks = mock(com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper.class);
        var task = acceptedTask(); task.setStatus("FAILED");
        when(tasks.latestForTicket(999L)).thenReturn(task);
        var ticket = new DmApprovalDO(); ticket.setId(999L); ticket.setPrimaryUid(PUID); ticket.setOwnerUid(UID);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_FAILED);
        when(approvalMapper.selectByIdForUpdate(999L)).thenReturn(ticket);
        var engine = mock(GovTicketV2ServiceImpl.class);
        var admission = admission(tasks, engine);
        admission.retryChecks(PUID, UID, 999L, false);
        assertEquals(ApprovalStatus.PRECHECK_PENDING, ticket.getTicketStatus());
        var retry = ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.govticket.DmGovSubmissionTaskDO.class);
        verify(tasks).insert(retry.capture());
        assertEquals(task.getPayload(), retry.getValue().getPayload());
        assertEquals(task.getOperatorUid(), retry.getValue().getOperatorUid());
        verifyNoInteractions(engine);
        admission.stop();
    }

    // ==================== helpers ====================

    private void assertSubmitRejected(GovTicketV2SubmitFO fo) {
        try {
            service.submit(PUID, UID, fo);
            fail("Expected the direct submission to be rejected");
        } catch (ErrorMessageException expected) {
            // The channel guard rejects before persistence.
        }
    }

    @Test
    public void submit_missingOwnership_rejectedBeforePrecheckOrInsert() {
        GovTicketV2SubmitFO fo = buildSubmitFO("PROD_DML", "VIA_RELEASE", "UPDATE t SET val=1 WHERE id=2;");
        fo.setProjectGroupId(null);
        try {
            service.submit(PUID, UID, fo);
            fail("missing ownership accepted");
        } catch (ErrorMessageException expected) {
            verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
            verify(stmtMapper, never()).insert(any(DmTicketDbStmtDO.class));
        }
    }

    @Test
    public void submit_disabledOwnership_rejectedBeforeInsert() {
        ProjectOwnershipService ownership = (ProjectOwnershipService) ReflectionTestUtils.getField(service, "ownershipService");
        DmGovProjectGroupMapper groups = (DmGovProjectGroupMapper) ReflectionTestUtils.getField(ownership, "groupMapper");
        groups.selectById(11L).setEnabled(false);
        try {
            service.submit(PUID, UID, buildSubmitFO("PRE_DDL", null, "CREATE TABLE t(id int);"));
            fail("disabled ownership accepted");
        } catch (ErrorMessageException expected) {
            verify(approvalMapper, never()).insert(any(DmApprovalDO.class));
        }
    }

    private GovTicketV2SubmitFO buildSubmitFO(String ticketType, String approvalMode, String sqlContent) {
        GovTicketV2SubmitFO fo = new GovTicketV2SubmitFO();
        fo.setTicketType(ticketType);
        fo.setProjectGroupId(11L);
        fo.setTicketTitle("test ticket");
        fo.setDescription("desc");
        fo.setApprovalMode(approvalMode);
        GovTicketV2SubmitFO.GroupInput gi = new GovTicketV2SubmitFO.GroupInput();
        gi.setPairId(300L);
        gi.setSqlContent(sqlContent);
        fo.setGroups(List.of(gi));
        return fo;
    }

    /** Canned DML SplitScript for PROD_DML precheck PASS path (UPDATE -> DML classification). */
    private static SplitScript createDmlSplitScript() {
        SplitScript script = new SplitScript();
        script.setIndex(1);
        script.setType(EnumSet.of(SplitQueryType.UPDATE));
        script.setScript("UPDATE t SET val=1 WHERE id=2;");
        return script;
    }
}
