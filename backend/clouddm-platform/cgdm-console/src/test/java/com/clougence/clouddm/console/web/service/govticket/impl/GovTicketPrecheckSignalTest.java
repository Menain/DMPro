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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectMapper;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectGroupMapper;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectDO;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectGroupDO;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.alert.AlertPushService;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalPersonService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForBiz;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.detectrule.SecRulesCheckResult;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.GovReturnNotifyService;
import com.clougence.clouddm.console.web.component.governance.ImpactScope;
import com.clougence.clouddm.console.web.component.governance.RollbackSqlGenerator;
import com.clougence.clouddm.console.web.component.governance.RiskAssessmentService;
import com.clougence.clouddm.console.web.component.governance.SqlRowEstimator;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2CheckFO;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2SubmitFO;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.console.web.service.ghost.GhostService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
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
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.approval.RecoveryType;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.service.secrules.RuleLevel;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorObject;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;
import com.clougence.clouddm.sdk.sql.analysis.behavior.TargetType;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.utils.JsonUtils;

/**
 * C12 (task 10-25-risk-recovery-signal-integrity — the ONE authorized new test class): the
 * full-chain signal integrity of the v2 precheck carriers (design D1/D3).
 * <p>
 * Coverage:
 * <ul>
 * <li><b>D-01 (A1)</b>: the parser's ORDERED FULL type set survives the whole chain —
 *     runPrecheck → StmtPreview.types (additive) → precheck_result JSON "types" key → the risk
 *     consumer (RiskAssessor type dimension: a compound {@code ALTER TABLE … DROP COLUMN} lands
 *     HIGH via the DROP_COLUMN arm) and the recovery consumer (the IRREVERSIBLE first-hit branch
 *     becomes reachable in the production chain) — with {@code type} staying the first-item
 *     display projection (frontend zero-change); multi-clause ALTER; the pure ADD COLUMN control
 *     (no false IRREVERSIBLE, MEDIUM); the PG-dialect control (same carrier shape);</li>
 * <li><b>A2 stock fallback</b>: a stored precheck_result JSON WITHOUT the "types" key reads
 *     exactly as pre-C12 (the single-value [type] fallback through the single-point
 *     RecoveryTypeInferrer.stmtTypeNames rule — the resubmit untouched-group arm grades from it;
 *     an unparsable statement keeps the UNKNOWN fail-closed HIGH);</li>
 * <li><b>D-06 (A4)</b>: the impact scope's tables carry ONLY provable change-target table
 *     objects (same-db different tables render their own names; one statement's multiple tables
 *     all listed; READ-only sources excluded); unresolved tables + known db context render the
 *     honest 「涉及库 …(表对象未解析)」 fallback copy — a dbName NEVER masquerades as a table
 *     object; stock scope JSON (tables=[库名] historical rows) deserializes read-side compatible
 *     (no databases key → null, no special case).</li>
 * </ul>
 * D-07 (the PRE_INIT write-back) is pinned in DmlExplainPreInitHandlerTest (the existing approval
 * handler suite — implement.md authorization).
 * <p>
 * Discipline: JUnit4 + hand-written mocks + ReflectionTestUtils (the GhostRoutePrecheckTest
 * harness pattern), no Spring context. The split/rules/behavior streams are mocked at the
 * QueryAnalysisService seam with PARSER-FAITHFUL fixtures: the console module carries no test
 * dependency on the dialect plugins, so the type sets replicate the exact LinkedHashSet shape
 * MySplitAnalysisSpi.collectTypes / PgSplitAnalysisSpi.collectTypes produce (MySplitVisitor
 * visitAlterTable→ALTER_TABLE + visitAlterByDropColumn→DROP_COLUMN; the PG visitor mirrors the
 * pair) — the parser-side emission itself is corroborated by the :sql-mysql suite (63/0).
 */
public class GovTicketPrecheckSignalTest {

    private GovTicketV2ServiceImpl  service;
    private TicketDbStmtDal         ticketDbStmtDal;
    private DmTicketDbStmtMapper    stmtMapper;
    private ApprovalDal             approvalDal;
    private DmApprovalMapper        approvalMapper;
    private DbChangeEventDal        dbChangeEventDal;
    private DmDbChangeEventMapper   eventMapper;
    private SystemDal               systemDal;
    private GhostService            ghostService;
    private DmDsMapper              dsMapper;
    private QueryAnalysisService    queryAnalysisService;

    private static final String PUID    = "puid-001";
    private static final String UID     = "uid-001";
    private static final long   PAIR_ID = 300L;
    private static final long   DS_ID   = 20L;
    private static final String DB      = "pre_db";

    /** per-test swap fixtures */
    private DmDsDO           dsDO;
    private DataSourceConfig dsConfig;
    private List<SplitScript> splitScripts;
    private List<QueryRequest> behaviorRequests;

    @Before
    public void setUp() {
        service = new GovTicketV2ServiceImpl();
        ReflectionTestUtils.setField(service, "sqlUnitJobAdapter",
            mock(com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter.class));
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


        // DmTeamUtils static executionDal (required by nextExecJobBizId on the submit path)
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
        when(ticketDbStmtDal.revisionMapper()).thenReturn(mock(DmTicketStmtRevisionMapper.class));
        when(ticketDbStmtDal.schemaMapper()).thenReturn(mock(DmTicketStmtSchemaMapper.class));

        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalMapper.selectByIdForUpdate(anyLong())).thenAnswer(invocation -> approvalMapper.queryById(invocation.getArgument(0)));
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        when(approvalMapper.insert(any(DmApprovalDO.class))).thenAnswer(inv -> {
            inv.getArgument(0, DmApprovalDO.class).setId(999L);
            return 1;
        });

        dbChangeEventDal = mock(DbChangeEventDal.class);
        eventMapper = mock(DmDbChangeEventMapper.class);
        when(dbChangeEventDal.eventMapper()).thenReturn(eventMapper);

        // pair → PRE side
        DbPairDal dbPairDal = mock(DbPairDal.class);
        DmDbPairMapper pairMapper = mock(DmDbPairMapper.class);
        when(dbPairDal.pairMapper()).thenReturn(pairMapper);
        DmDbPairDO pair = new DmDbPairDO();
        pair.setId(PAIR_ID);
        pair.setProjectId(1L);
        pair.setProjectGroupId(11L);
        pair.setPreDsId(DS_ID);
        pair.setPreDbName(DB);
        pair.setProdDsId(10L);
        pair.setProdDbName("prod_db");
        pair.setStatus("ENABLED");
        when(pairMapper.selectById(PAIR_ID)).thenReturn(pair);

        // datasource: plain direct MySQL by default (swap per test)
        DataSourceDal dsDal = mock(DataSourceDal.class);
        dsMapper = mock(DmDsMapper.class);
        when(dsDal.dsMapper()).thenReturn(dsMapper);
        dsDO = new DmDsDO();
        dsDO.setId(DS_ID);
        dsDO.setDsEnvId(1L);
        dsDO.setInstanceId("inst-1");
        dsDO.setDataSourceType(DataSourceType.MySQL);
        when(dsMapper.queryDsIdentityById(anyLong())).thenAnswer(inv -> dsDO);

        DmDsConfigService dmDsConfigService = mock(DmDsConfigService.class);
        dsConfig = new DataSourceConfig();
        dsConfig.setDataSourceType(DataSourceType.MySQL);
        when(dmDsConfigService.fetchDsConfigFromExists(anyLong())).thenAnswer(inv -> dsConfig);
        when(dmDsConfigService.parseLevels(anyList())).thenReturn(
            mock(com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels.class));

        // analysis seams: per-test fixtures (split types + behavior relations)
        queryAnalysisService = mock(QueryAnalysisService.class);
        when(queryAnalysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> splitScripts == null ? java.util.stream.Stream.<SplitScript>empty()
                                                    : splitScripts.stream());
        when(queryAnalysisService.analysisRulesStream(any(), any(), any(), anyInt(), anyInt(), any()))
            .thenAnswer(inv -> java.util.stream.Stream.empty());
        when(queryAnalysisService.analysisRequestsStream(any(), any(), any(), anyInt(), anyInt(), any()))
            .thenAnswer(inv -> behaviorRequests == null ? null : behaviorRequests.stream());

        // system KV: switches ON by default (2-arg Boolean reads)
        systemDal = mock(SystemDal.class);
        when(systemDal.fetchSystemConf(anyString(), eq(Boolean.class))).thenReturn(Boolean.TRUE);
        com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper envMapper
            = mock(com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper.class);
        when(systemDal.envMapper()).thenReturn(envMapper);
        com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO envDO
            = new com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO();
        envDO.setEnvName("env-test");
        when(envMapper.queryByEnvID(anyString(), anyLong())).thenReturn(envDO);

        ghostService = mock(GhostService.class);
        AlertPushService alertPushService = mock(AlertPushService.class);
        when(alertPushService.isAlertPushEnabled()).thenReturn(true);

        NamingDao namingDao = mock(NamingDao.class);
        when(namingDao.genApprovalBizId()).thenReturn("biz-test");

        SqlRowEstimator sqlRowEstimator = mock(SqlRowEstimator.class);
        when(sqlRowEstimator.estimateScripts(any(), any(), any(), any(), anyLong(), any(), anyInt(), anyLong(), any()))
            .thenReturn(SqlRowEstimator.EstimationResult.unknown());

        DmEnvParamService dmEnvParamService = mock(DmEnvParamService.class);
        RiskAssessmentService riskAssessmentService = new RiskAssessmentService();
        ReflectionTestUtils.setField(riskAssessmentService, "dmEnvParamService", dmEnvParamService);

        ReflectionTestUtils.setField(service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "dbChangeEventDal", dbChangeEventDal);
        ReflectionTestUtils.setField(service, "dbPairDal", dbPairDal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "dmDsConfigService", dmDsConfigService);
        ReflectionTestUtils.setField(service, "queryAnalysisService", queryAnalysisService);
        ReflectionTestUtils.setField(service, "systemDal", systemDal);
        ReflectionTestUtils.setField(service, "namingDao", namingDao);
        ReflectionTestUtils.setField(service, "sqlRowEstimator", sqlRowEstimator);
        ReflectionTestUtils.setField(service, "riskAssessmentService", riskAssessmentService);
        ReflectionTestUtils.setField(service, "rollbackSqlGenerator", new RollbackSqlGenerator());
        ReflectionTestUtils.setField(service, "ghostService", ghostService);
        ReflectionTestUtils.setField(service, "alertPushService", alertPushService);
        ReflectionTestUtils.setField(service, "approvalFlowService", mock(ApprovalFlowService.class));
        ReflectionTestUtils.setField(service, "approvalPersonService", mock(ApprovalPersonService.class));
        ReflectionTestUtils.setField(service, "approvalStateService", mock(ApprovalStateService.class));
        ReflectionTestUtils.setField(service, "dbPairService", mock(DbPairService.class));
        ReflectionTestUtils.setField(service, "dmAuthServiceForBiz", mock(DmAuthServiceForBiz.class));
        ReflectionTestUtils.setField(service, "govReturnNotifyService", mock(GovReturnNotifyService.class));
        ReflectionTestUtils.setField(service, "prodReleaseDal", mock(ProdReleaseDal.class));
        ReflectionTestUtils.setField(service, "schemaSnapshotService",
            mock(com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService.class));
        ReflectionTestUtils.setField(service, "autoExecService", mock(AutoExecService.class));
        ReflectionTestUtils.setField(service, "dmEnvParamService", dmEnvParamService);
        ReflectionTestUtils.setField(service, "rdpOpAuditService",
            mock(com.clougence.rdp.service.RdpOpAuditService.class));

        // routing kill-switches OFF by default here: this suite pins the SIGNAL carriers, not the
        // route evaluation (the GhostRoutePrecheckTest / DmlBatchRoutePrecheckTest own those)
        when(systemDal.fetchSystemConf(eq(RootUserConfig.Fields.ghostAutoRoute), eq(Boolean.class)))
            .thenReturn(Boolean.FALSE);

        splitScripts = List.of(script(0, "ALTER TABLE t_big DROP COLUMN c1",
            SplitQueryType.ALTER_TABLE, SplitQueryType.DROP_COLUMN));
    }

    // ==================== D-01 (A1): the full type set survives the whole chain ====================

    @Test
    public void submit_compoundAlterDropColumn_highRiskAndIrreversible_fullSetPersisted() {
        service.submit(PUID, UID, submitFO("ALTER TABLE t_big DROP COLUMN c1"));

        DmApprovalDO ticket = captureTicket();
        // the risk type dimension reaches HIGH through the DROP_COLUMN arm of the FULL set
        // (pre-C12 the first-item collapse left only ALTER_TABLE → MEDIUM)
        ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        assertEquals("HIGH", mo.getRiskLevel());
        // the recovery ladder's IRREVERSIBLE first-hit branch is reachable in the production chain
        assertEquals(RecoveryType.IRREVERSIBLE, ticket.getRecoveryType());
        // the impact scope carries BOTH sub-operation types (the display list is the deduped set)
        ImpactScope scope = JsonUtils.toObj(mo.getImpactScope(), ImpactScope.class);
        assertTrue(scope.getStmtTypes().contains("ALTER_TABLE"));
        assertTrue(scope.getStmtTypes().contains("DROP_COLUMN"));
        assertEquals(Integer.valueOf(1), scope.getStmtCount());

        // the persisted precheck JSON: additive "types" full set + the legacy "type" projection
        Map<?, ?> stmt0 = firstPersistedStmt();
        assertEquals("ALTER_TABLE", stmt0.get("type")); // display main-type projection (first item)
        assertEquals(List.of("ALTER_TABLE", "DROP_COLUMN"), stmt0.get("types"));
    }

    @Test
    public void submit_multiClauseAlter_everySubOperationPersisted_gradesIrreversible() {
        // ALTER TABLE t DROP COLUMN a, ADD COLUMN b INT → the parser's ordered three-member set
        splitScripts = List.of(script(0, "ALTER TABLE t DROP COLUMN a, ADD COLUMN b INT",
            SplitQueryType.ALTER_TABLE, SplitQueryType.DROP_COLUMN, SplitQueryType.ADD_COLUMN));

        service.submit(PUID, UID, submitFO("ALTER TABLE t DROP COLUMN a, ADD COLUMN b INT"));

        Map<?, ?> stmt0 = firstPersistedStmt();
        assertEquals(List.of("ALTER_TABLE", "DROP_COLUMN", "ADD_COLUMN"), stmt0.get("types"));
        assertEquals("ALTER_TABLE", stmt0.get("type"));
        DmApprovalDO ticket = captureTicket();
        assertEquals("HIGH", JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class).getRiskLevel());
        assertEquals(RecoveryType.IRREVERSIBLE, ticket.getRecoveryType());
    }

    @Test
    public void submit_pureAddColumn_control_noFalseIrreversible_mediumRisk() {
        // the control arm: a NON-destructive compound ALTER keeps its honest grade — the full set
        // never fabricates IRREVERSIBLE, and the risk stays at the members' real severity (MEDIUM)
        splitScripts = List.of(script(0, "ALTER TABLE t ADD COLUMN c INT",
            SplitQueryType.ALTER_TABLE, SplitQueryType.ADD_COLUMN));

        service.submit(PUID, UID, submitFO("ALTER TABLE t ADD COLUMN c INT"));

        Map<?, ?> stmt0 = firstPersistedStmt();
        assertEquals(List.of("ALTER_TABLE", "ADD_COLUMN"), stmt0.get("types"));
        DmApprovalDO ticket = captureTicket();
        assertEquals("MEDIUM", JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class).getRiskLevel());
        assertNotEquals(RecoveryType.IRREVERSIBLE, ticket.getRecoveryType());
    }

    @Test
    public void submit_pgDialect_compoundAlterDropColumn_sameCarrierAndGrading() {
        // the PG visitor emits the same ordered pair — the carrier and both consumers are
        // dialect-agnostic (ghost/batch routing never interfere: PRE_DDL+PG / null batch service)
        dsDO.setDataSourceType(DataSourceType.PostgreSQL);
        // DataSourceConfig.setDataSourceType is write-once — swap the whole config
        dsConfig = new DataSourceConfig();
        dsConfig.setDataSourceType(DataSourceType.PostgreSQL);

        service.submit(PUID, UID, submitFO("ALTER TABLE t_big DROP COLUMN c1"));

        DmApprovalDO ticket = captureTicket();
        assertEquals("HIGH", JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class).getRiskLevel());
        assertEquals(RecoveryType.IRREVERSIBLE, ticket.getRecoveryType());
        assertEquals(List.of("ALTER_TABLE", "DROP_COLUMN"), firstPersistedStmt().get("types"));
    }

    @Test
    public void check_stmtPreview_carriesFullSetAndMainTypeProjection() {
        // the /check preview face: additive types list + the untouched single-value projection
        GovTicketV2CheckVO.GroupResult gr = checkPreDdl("ALTER TABLE t_big DROP COLUMN c1");

        assertEquals("PASS", gr.getCheckStatus());
        GovTicketV2CheckVO.StmtPreview sp = gr.getStatements().get(0);
        assertEquals("ALTER_TABLE", sp.getType());
        assertEquals(List.of("ALTER_TABLE", "DROP_COLUMN"), sp.getTypes());
    }

    // ==================== A2: stock shapes read exactly as pre-C12 ====================

    @Test
    public void resubmit_untouchedStockGroupJson_singleTypeFallback_stillGradesIrreversible() {
        // the untouched SUCCESS group carries a STOCK precheck_result (no "types" key): the
        // single-point fallback reads [type] and its DROP_TABLE still fires arm 1 — behavior
        // identical to pre-C12 (no backfill, read-time fallback)
        DmApprovalDO ticket = revisionTicketWithGeneratedTemplate();
        when(approvalMapper.queryById(900L)).thenReturn(ticket);
        DmTicketDbStmtDO g0 = revisionGroup(50L, "SUCCESS", "DROP TABLE old_t");
        g0.setPrecheckResult("{\"checkStatus\":\"PASS\",\"changeType\":\"DDL\","
            + "\"statements\":[{\"index\":0,\"type\":\"DROP_TABLE\",\"sql\":\"DROP TABLE old_t\"}]}");
        DmTicketDbStmtDO g1 = revisionGroup(51L, "FAILED", "UPDATE t SET a=0 WHERE id=1");
        when(stmtMapper.queryByTicketId(900L)).thenReturn(List.of(g0, g1));
        // the modified group's fresh precheck: a plain single-type UPDATE
        splitScripts = List.of(script(0, "UPDATE t SET a=1 WHERE id=1", SplitQueryType.UPDATE));

        service.resubmit(PUID, UID, resubmitFO(51L, "UPDATE t SET a=1 WHERE id=1"));

        ArgumentCaptor<DmApprovalDO> updCaptor = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).updateById(updCaptor.capture());
        assertEquals(RecoveryType.IRREVERSIBLE, updCaptor.getValue().getRecoveryType());
    }

    @Test
    public void submit_unparsableStatement_stockUnknownProjection_failClosedHighUnchanged() {
        // a statement the parser could not type keeps the pre-C12 shape exactly: type=UNKNOWN,
        // NO "types" key, and the risk stays fail-closed HIGH (UNKNOWN maps HIGH) — the fallback
        // rule ([type] when types absent) reproduces the old single-value behavior byte-for-byte
        splitScripts = List.of(script(0, "/* exotic */ CALL p()")); // empty type set → UNKNOWN

        service.submit(PUID, UID, submitFO("/* exotic */ CALL p()"));

        Map<?, ?> stmt0 = firstPersistedStmt();
        assertEquals("UNKNOWN", stmt0.get("type"));
        assertFalse(stmt0.containsKey("types"));
        DmApprovalDO ticket = captureTicket();
        assertEquals("HIGH", JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class).getRiskLevel());
    }

    // ==================== D-06 (A4): tables carry provable objects, never the dbName ====================

    @Test
    public void submit_sameDbDifferentTables_scopeCarriesEachRealTableObject() {
        splitScripts = List.of(script(0, "UPDATE t1 SET a=1 WHERE id=1", SplitQueryType.UPDATE),
                               script(1, "DELETE FROM t2 WHERE id=2", SplitQueryType.DELETE));
        behaviorRequests = List.of(requestWithTable("/pre_db/t1/", BehaviorAction.UPDATE),
                                   requestWithTable("/pre_db/t2/", BehaviorAction.DELETE));

        service.submit(PUID, UID, submitFO("UPDATE t1 SET a=1 WHERE id=1; DELETE FROM t2 WHERE id=2;"));

        ApprovalMO mo = JsonUtils.toObj(captureTicket().getTicketInfo(), ApprovalMO.class);
        ImpactScope scope = JsonUtils.toObj(mo.getImpactScope(), ImpactScope.class);
        assertEquals(List.of("pre_db.t1", "pre_db.t2"), scope.getTables());
        assertFalse("a dbName must never masquerade as a table object", scope.getTables().contains(DB));
        assertEquals(List.of(DB), scope.getDatabases());
        assertTrue(mo.getImpactScopeText().contains("涉及表 pre_db.t1, pre_db.t2"));
        assertFalse(mo.getImpactScopeText().contains("涉及库"));
    }

    @Test
    public void submit_oneStatementMultipleTables_allProvableObjectsListed() {
        splitScripts = List.of(script(0, "UPDATE a JOIN b SET a.x=b.y", SplitQueryType.UPDATE));
        QueryRequest req = new QueryRequest();
        req.setRelations(List.of(relation("/pre_db/a/", BehaviorAction.UPDATE),
                                 relation("/pre_db/b/", BehaviorAction.UPDATE)));
        behaviorRequests = List.of(req);

        service.submit(PUID, UID, submitFO("UPDATE a JOIN b SET a.x=b.y"));

        ImpactScope scope = JsonUtils.toObj(
            JsonUtils.toObj(captureTicket().getTicketInfo(), ApprovalMO.class).getImpactScope(),
            ImpactScope.class);
        assertEquals(List.of("pre_db.a", "pre_db.b"), scope.getTables());
    }

    @Test
    public void submit_readOnlySourceTable_excluded_changeTargetsOnly() {
        // INSERT INTO t1 SELECT FROM t2 — the change target is t1; the READ source t2 is not a
        // change-target table object (口径: 涉及表 = 可证明的变更目标表, design D3)
        splitScripts = List.of(script(0, "INSERT INTO t1 SELECT * FROM t2", SplitQueryType.INSERT));
        QueryRequest req = new QueryRequest();
        req.setRelations(List.of(relation("/pre_db/t1/", BehaviorAction.INSERT),
                                 relation("/pre_db/t2/", BehaviorAction.READ)));
        behaviorRequests = List.of(req);

        service.submit(PUID, UID, submitFO("INSERT INTO t1 SELECT * FROM t2"));

        ImpactScope scope = JsonUtils.toObj(
            JsonUtils.toObj(captureTicket().getTicketInfo(), ApprovalMO.class).getImpactScope(),
            ImpactScope.class);
        assertEquals(List.of("pre_db.t1"), scope.getTables());
    }

    @Test
    public void submit_tablesUnresolved_honestDatabaseFallbackCopy_neverDbNameAsTable() {
        // the behavior analysis yields nothing provable (degraded / unresolved): tables stay
        // EMPTY and the honest DB-level fallback copy renders — the pre-C12 defect (dbName in
        // 「涉及表」) is structurally impossible
        splitScripts = List.of(script(0, "UPDATE t SET a=1 WHERE id=1", SplitQueryType.UPDATE));
        behaviorRequests = List.of(); // analyzed, zero table objects resolved

        service.submit(PUID, UID, submitFO("UPDATE t SET a=1 WHERE id=1"));

        ApprovalMO mo = JsonUtils.toObj(captureTicket().getTicketInfo(), ApprovalMO.class);
        ImpactScope scope = JsonUtils.toObj(mo.getImpactScope(), ImpactScope.class);
        assertTrue(scope.getTables() == null || scope.getTables().isEmpty());
        assertEquals(List.of(DB), scope.getDatabases());
        assertTrue(mo.getImpactScopeText().contains("涉及库 pre_db(表对象未解析)"));
        assertFalse(mo.getImpactScopeText().contains("涉及表"));
    }

    @Test
    public void stockScopeJson_tablesAsDbNameHistory_readSideCompatibleNoSpecialCase() {
        // a historical scope row (tables=[库名] written by the pre-C12 placeholder, no databases
        // key) deserializes as-is — read-side compatible, never rewritten, no detail-layer
        // special case (历史数据历史口径)
        ImpactScope stock = JsonUtils.toObj(
            "{\"envName\":\"prod\",\"stmtCount\":2,\"tables\":[\"prod_db\"],\"stmtTypes\":[\"UPDATE\"]}",
            ImpactScope.class);
        assertEquals(List.of("prod_db"), stock.getTables());
        assertNull(stock.getDatabases());
        assertEquals(Integer.valueOf(2), stock.getStmtCount());
    }

    // ============ precheck FAIL statement location (failStmtIndex / failStmtSql) ============

    @Test
    public void check_blockingRule_attributesTheOffendingStatement() {
        SplitScript first = script(0, "UPDATE t_a SET c1 = 1", SplitQueryType.UPDATE);
        first.setBodyStartCodeLine(1);
        first.setBodyEndCodeLine(1);
        SplitScript second = script(1, "ALTER TABLE t_a ADD COLUMN c9 INT",
            SplitQueryType.ALTER_TABLE, SplitQueryType.ADD_COLUMN);
        second.setBodyStartCodeLine(2);
        second.setBodyEndCodeLine(2);
        splitScripts = List.of(first, second);

        SecRulesCheckResult rules = new SecRulesCheckResult();
        rules.addResult("RULE_NO_DDL", RuleLevel.FAILURE, null, "DDL is forbidden here", second);
        when(queryAnalysisService.analysisRulesStream(any(), any(), any(), anyInt(), anyInt(), any()))
            .thenAnswer(inv -> java.util.stream.Stream.of(rules));

        GovTicketV2CheckVO.GroupResult result = checkPreDdl(
            "UPDATE t_a SET c1 = 1;\nALTER TABLE t_a ADD COLUMN c9 INT");

        assertEquals("FAIL", result.getCheckStatus());
        assertEquals(Integer.valueOf(2), result.getFailStmtIndex());
        assertEquals("ALTER TABLE t_a ADD COLUMN c9 INT", result.getFailStmtSql());
        assertEquals(2, result.getStatements().size());
    }

    @Test
    public void check_databaseRejectsExplain_attributesTheOffendingStatement() {
        splitScripts = List.of(script(0, "UPDATE t_a SET c1 = 1", SplitQueryType.UPDATE),
            script(1, "UPDATE t_b SET c2 = 2", SplitQueryType.UPDATE));

        SqlRowEstimator estimator = (SqlRowEstimator) ReflectionTestUtils.getField(service, "sqlRowEstimator");
        when(estimator.estimateScripts(any(), any(), any(), any(), anyLong(), any(), anyInt(), anyLong(), any()))
            .thenReturn(new SqlRowEstimator.EstimationResult(4L, true, List.of(
                new SqlRowEstimator.StmtEstimation(1, 2L, null, false),
                new SqlRowEstimator.StmtEstimation(2, 2L, "Unknown column 'c2' in 'field list'", false))));

        GovTicketV2CheckVO.GroupResult result = checkPreDdl(
            "UPDATE t_a SET c1 = 1;\nUPDATE t_b SET c2 = 2");

        assertEquals("FAIL", result.getCheckStatus());
        assertEquals(Integer.valueOf(2), result.getFailStmtIndex());
        assertEquals("UPDATE t_b SET c2 = 2", result.getFailStmtSql());
        assertTrue(result.getErrorMessage().contains("Unknown column"));
    }

    @Test
    public void check_unsupportedType_stillShipsFullStatementListAndLocation() {
        splitScripts = List.of(script(0, "UPDATE t_a SET c1 = 1", SplitQueryType.UPDATE),
            script(1, "SET autocommit = 1", SplitQueryType.SESSION_SETTING_WRITE));

        GovTicketV2CheckVO.GroupResult result = checkPreDdl(
            "UPDATE t_a SET c1 = 1;\nSET autocommit = 1");

        assertEquals("FAIL", result.getCheckStatus());
        assertEquals(Integer.valueOf(2), result.getFailStmtIndex());
        assertEquals("SET autocommit = 1", result.getFailStmtSql());
        assertEquals(2, result.getStatements().size());
    }

    // ==================== helpers ====================

    private GovTicketV2CheckVO.GroupResult checkPreDdl(String sqlContent) {
        GovTicketV2CheckFO fo = new GovTicketV2CheckFO();
        fo.setTicketType("PRE_DDL");
        GovTicketV2CheckFO.GroupInput gi = new GovTicketV2CheckFO.GroupInput();
        gi.setPairId(PAIR_ID);
        gi.setSqlContent(sqlContent);
        fo.setGroups(List.of(gi));
        GovTicketV2CheckVO vo = service.check(PUID, UID, fo);
        return vo.getGroups().get(0);
    }

    private GovTicketV2SubmitFO submitFO(String sqlContent) {
        GovTicketV2SubmitFO fo = new GovTicketV2SubmitFO();
        fo.setProjectGroupId(11L);
        fo.setTicketType("PRE_DDL");
        fo.setTicketTitle("t");
        GovTicketV2SubmitFO.GroupInput gi = new GovTicketV2SubmitFO.GroupInput();
        gi.setPairId(PAIR_ID);
        gi.setSqlContent(sqlContent);
        fo.setGroups(List.of(gi));
        return fo;
    }

    private com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO resubmitFO(long groupId, String sql) {
        com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO fo
            = new com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO();
        fo.setTicketId(900L);
        com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO.GroupInput gi
            = new com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO.GroupInput();
        gi.setGroupId(groupId);
        gi.setSqlContent(sql);
        fo.setGroups(List.of(gi));
        fo.setReason("fix");
        return fo;
    }

    /** REVISION ticket whose material was system-generated → resubmit branch 2 re-grades. */
    private DmApprovalDO revisionTicketWithGeneratedTemplate() {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(900L);
        ticket.setPrimaryUid(PUID);
        ticket.setOwnerUid(UID);
        ticket.setTicketStatus(com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus.REVISION);
        ticket.setApproBiz(com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_CHANGE);
        ticket.setApproType(com.clougence.clouddm.platform.dal.model.approval.ApprovalType.Internal);
        ticket.setBindDsId(DS_ID);
        ticket.setEnvName("env-test");
        ticket.setBizId("biz-900");
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType("PRE_DDL");
        mo.setApprovalMode("DIRECT");
        mo.setRollBackSqlGenerated(true);
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        return ticket;
    }

    private static DmTicketDbStmtDO revisionGroup(long id, String execStatus, String sql) {
        DmTicketDbStmtDO group = new DmTicketDbStmtDO();
        group.setId(id);
        group.setTicketId(900L);
        group.setPairId(PAIR_ID);
        group.setDsId(DS_ID);
        group.setDbName(DB);
        group.setSqlContent(sql);
        group.setExecStatus(execStatus);
        return group;
    }

    private DmApprovalDO captureTicket() {
        ArgumentCaptor<DmApprovalDO> captor = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).insert(captor.capture());
        return captor.getValue();
    }

    private Map<?, ?> firstPersistedStmt() {
        ArgumentCaptor<DmTicketDbStmtDO> captor = ArgumentCaptor.forClass(DmTicketDbStmtDO.class);
        verify(stmtMapper).insert(captor.capture());
        Map<?, ?> precheckJson = JsonUtils.toObj(captor.getValue().getPrecheckResult(), Map.class);
        List<?> stmts = (List<?>) precheckJson.get("statements");
        return (Map<?, ?>) stmts.get(0);
    }

    /** parser-faithful fixture: the dialect SPIs collect into an ORDERED LinkedHashSet. */
    private static SplitScript script(long index, String sql, SplitQueryType... types) {
        SplitScript script = new SplitScript();
        script.setIndex(index);
        Set<SplitQueryType> set = new LinkedHashSet<>();
        Collections.addAll(set, types);
        script.setType(set);
        script.setScript(sql);
        return script;
    }

    private static QueryRequest requestWithTable(String objectPath, BehaviorAction action) {
        QueryRequest req = new QueryRequest();
        req.setRelations(List.of(relation(objectPath, action)));
        return req;
    }

    private static BehaviorRelation relation(String objectPath, BehaviorAction action) {
        BehaviorObject subject = new BehaviorObject();
        subject.setObjectPath(objectPath);
        subject.setObjectType(TargetType.Table);
        BehaviorRelation rel = new BehaviorRelation();
        rel.setSubject(subject);
        rel.setAction(action);
        return rel;
    }
}
