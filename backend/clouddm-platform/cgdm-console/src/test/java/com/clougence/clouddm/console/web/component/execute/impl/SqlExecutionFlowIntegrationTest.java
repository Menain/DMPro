package com.clougence.clouddm.console.web.component.execute.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.EnumSet;
import java.util.List;
import java.util.stream.Stream;

import org.mockito.ArgumentCaptor;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionUnitViewVO;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2CheckVO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionStatement;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;
import com.clougence.clouddm.console.web.component.governance.RiskAssessmentService;
import com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService;
import com.clougence.clouddm.console.web.component.governance.SqlRowEstimator;
import com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2ResubmitFO;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.console.web.service.govticket.impl.GovTicketV2ServiceImpl;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.utils.JsonUtils;

/** Exercises the real resubmit orchestration with real precheck/risk projection and mocked I/O. */
public class SqlExecutionFlowIntegrationTest {
    private GovTicketV2ServiceImpl tickets;
    private SqlExecutionStateService states;
    private SqlUnitJobAdapter adapter;
    private ApprovalStateService approvalStates;
    private TicketDbStmtDal groups;
    private ApprovalDal approvals;
    private QueryAnalysisService analysis;
    private String analyzedSql;
    private DmApprovalDO ticket;
    private DmTicketDbStmtDO group;
    private DmSqlExecutionPlanDO original;
    private DmSqlExecutionPlanDO revised;
    private GovTicketV2ResubmitFO request;
    private SqlExecutionUnitPlan replacement;
    private DbChangeEventDal events;

    @Before
    public void setup() {
        tickets = new GovTicketV2ServiceImpl();
        states = mock(SqlExecutionStateService.class);
        adapter = mock(SqlUnitJobAdapter.class);
        approvalStates = mock(ApprovalStateService.class);
        groups = mock(TicketDbStmtDal.class, RETURNS_DEEP_STUBS);
        approvals = mock(ApprovalDal.class, RETURNS_DEEP_STUBS);
        analysis = mock(QueryAnalysisService.class);
        ticket = new DmApprovalDO();
        ticket.setId(100L);
        ticket.setBizId("ticket-100");
        ticket.setPrimaryUid("tenant");
        ticket.setOwnerUid("owner");
        ticket.setTicketStatus(ApprovalStatus.REVISION);
        ticket.setApproBiz(ApprovalBiz.DM_CHANGE);
        ticket.setBindDsId(20L);
        ticket.setTicketInfo(info("PRE_DDL", "DIRECT"));
        group = new DmTicketDbStmtDO();
        group.setId(200L);
        group.setTicketId(100L);
        group.setPairId(300L);
        group.setDsId(20L);
        group.setDbName("pre_db");
        group.setExecStatus("FAILED");
        group.setExecutionModelVersion(2);
        group.setSqlContent("CREATE TABLE a(id int); ALTER TABLE b ADD COLUMN x int;");
        when(approvals.approvalMapper().selectByIdForUpdate(100L)).thenReturn(ticket);
        when(groups.stmtMapper().queryByTicketId(100L)).thenReturn(List.of(group));
        DbPairDal pairs = mock(DbPairDal.class, RETURNS_DEEP_STUBS);
        DmDbPairDO pair = new DmDbPairDO();
        pair.setId(300L); pair.setPreDsId(20L); pair.setPreDbName("pre_db");
        pair.setProdDsId(10L); pair.setProdDbName("prod_db"); pair.setStatus("ENABLED");
        when(pairs.pairMapper().selectById(300L)).thenReturn(pair);
        DataSourceDal sources = mock(DataSourceDal.class, RETURNS_DEEP_STUBS);
        when(sources.dsMapper().queryDsIdentityById(anyLong()).getDsEnvId()).thenReturn(1L);
        DmDsConfigService config = mock(DmDsConfigService.class);
        when(config.parseLevels(anyList())).thenReturn(mock(DsLevels.class));
        when(analysis.analysisSplitStream(any(), any(), any(), anyInt(), anyInt())).thenAnswer(call -> {
            java.io.StringWriter sql = new java.io.StringWriter();
            ((java.io.Reader) call.getArgument(1)).transferTo(sql);
            analyzedSql = sql.toString();
            SplitScript script = new SplitScript();
            script.setIndex(1);
            script.setScript("ALTER TABLE b ADD COLUMN y int;");
            script.setType(EnumSet.of(SplitQueryType.ALTER_TABLE));
            return Stream.of(script);
        });
        when(analysis.analysisRulesStream(any(), any(), any(), anyInt(), anyInt(), any())).thenAnswer(call -> Stream.empty());
        DmEnvParamService env = mock(DmEnvParamService.class);
        RiskAssessmentService risk = new RiskAssessmentService();
        ReflectionTestUtils.setField(risk, "dmEnvParamService", env);
        SystemDal system = mock(SystemDal.class);
        when(system.fetchSystemConf(anyString(), eq(Boolean.class))).thenReturn(false);
        SqlRowEstimator estimator = mock(SqlRowEstimator.class);
        when(estimator.estimateScripts(any(), any(), any(), any(), anyLong(), any(), anyInt(), anyLong(), any())).thenReturn(SqlRowEstimator.EstimationResult.unknown());
        put("sqlExecutionStates", states); put("sqlUnitJobAdapter", adapter);
        put("ticketDbStmtDal", groups); put("approvalDal", approvals); put("approvalStateService", approvalStates);
        put("dbPairDal", pairs); put("dsDal", sources); put("dmDsConfigService", config);
        put("queryAnalysisService", analysis); put("dmEnvParamService", env); put("riskAssessmentService", risk);
        put("systemDal", system); put("sqlRowEstimator", estimator);
        put("schemaSnapshotService", mock(SchemaSnapshotService.class));
        put("approvalFlowService", mock(ApprovalFlowService.class));
        events = mock(DbChangeEventDal.class, RETURNS_DEEP_STUBS);
        put("dbChangeEventDal", events);
        original = plan(500L, "PROD", 2);
        revised = plan(500L, "PROD", 3);
        revised.setFullSql("CREATE TABLE a(id int);\nALTER TABLE b ADD COLUMN y int;");
        when(states.findRevisionPlanForGroup(200L)).thenReturn(original);
        SqlExecutionStatement committed = new SqlExecutionStatement();
        committed.setSql("CREATE TABLE a(id int);");
        SqlExecutionUnit unit = new SqlExecutionUnit(); unit.setStatements(List.of(committed));
        SqlExecutionUnitViewVO successful = new SqlExecutionUnitViewVO();
        successful.setUnit(unit); successful.setStatus("SUCCESS");
        SqlExecutionViewVO view = new SqlExecutionViewVO(); view.setUnits(List.of(successful));
        when(states.view(revised)).thenReturn(view);
        GovTicketV2CheckVO.GroupResult stored = new GovTicketV2CheckVO.GroupResult();
        GovTicketV2CheckVO.StmtPreview prefix = new GovTicketV2CheckVO.StmtPreview();
        prefix.setSql("CREATE TABLE a(id int);"); prefix.setType("CREATE_TABLE");
        stored.setStatements(List.of(prefix)); stored.setTables(List.of("a"));
        group.setPrecheckResult(JsonUtils.toJson(stored));
        replacement = new SqlExecutionUnitPlan();
        when(adapter.parse(anyLong(), anyString())).thenReturn(replacement);
        // the revision path parses the replacement text through parseReplacement(dsId, sql, units)
        // (a blank replacement is legitimate and skips parsing), not through parse(...)
        when(adapter.parseReplacement(anyLong(), anyString(), anyList())).thenReturn(replacement);
        when(states.revise(500L, 2, "failed-unit", replacement, "fixed", "owner")).thenReturn(revised);
        request = new GovTicketV2ResubmitFO();
        request.setTicketId(100L); request.setReason("fixed");
        GovTicketV2ResubmitFO.GroupInput input = new GovTicketV2ResubmitFO.GroupInput();
        input.setGroupId(200L); input.setExpectedRevision(2); input.setResumeFromUnitId("failed-unit");
        input.setReplacementSql("ALTER TABLE b ADD COLUMN y int;");
        input.setReplacementUnits(List.of("ALTER TABLE b ADD COLUMN y int;"));
        request.setGroups(List.of(input));
    }

    @Test
    public void acceptedRevisionUsesPreparedChecksWithoutRepeatingRemoteAnalysis() {
        var check = new GovTicketV2CheckVO.GroupResult();
        check.setPairId(300L); check.setDbName("pre_db"); check.setCheckStatus("PASS");
        check.setChangeType("DDL"); check.setStatements(List.of());
        tickets.completeAcceptedRevision("tenant", "owner", request, false, List.of(check));
        verifyNoInteractions(analysis);
        verify(states).revise(eq(500L), eq(2), anyString(), any(), eq("fixed"), eq("owner"));
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), anyString());
    }

    @Test
    public void executionFailureRevisionWithoutReplacementUnitsIsRejectedBeforeRevise() {
        request.getGroups().get(0).setReplacementUnits(null);
        try {
            tickets.resubmit("tenant", "owner", request);
            fail("A revision that omits replacementUnits must be rejected");
        } catch (ErrorMessageException expected) {
            verify(states, never()).revise(anyLong(), anyInt(), anyString(), any(), anyString(), anyString());
            verify(states, never()).forkPreValidation(any(), any(), anyString(), anyString());
        }
    }

    @Test
    public void productionDdlRevisionKeepsFullSnapshotAndRequiresNewPreValidation() {
        DmSqlExecutionPlanDO priorPre = plan(400L, "PRE", 1);
        priorPre.setStatus("SUCCESS");
        when(adapter.forGroup(group)).thenReturn(priorPre);
        tickets.resubmit("tenant", "owner", request);
        verify(states).forkPreValidation(revised, priorPre, "owner", "fixed");
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), anyString());
        verify(approvalStates).updateApprovalStatus(100L, ApprovalStatus.WAIT_APPROVAL, "Resubmitted after revision");
        verify(approvalStates, never()).updateApprovalStatus(eq(100L), eq(ApprovalStatus.FINISHED), anyString());
        verify(states, never()).syncPendingProduction(any(), anyString(), anyString());
        assertEquals("PENDING", group.getExecStatus());
        assertTrue(group.getSqlContent().contains("CREATE TABLE a"));
        ArgumentCaptor<String> saved = ArgumentCaptor.forClass(String.class);
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), saved.capture());
        GovTicketV2CheckVO.GroupResult full = JsonUtils.toObj(saved.getValue(), GovTicketV2CheckVO.GroupResult.class);
        assertEquals(2, full.getStatements().size());
        assertEquals("CREATE_TABLE", full.getStatements().get(0).getType());
        assertEquals("ALTER_TABLE", full.getStatements().get(1).getType());
        assertTrue(full.getTables().contains("a"));
        assertEquals(Boolean.FALSE, full.getRowsEstimated());
        assertNull(full.getEstimatedRows());
        assertEquals("ALTER TABLE b ADD COLUMN y int;", analyzedSql);
    }

    @Test
    public void productionOnlyDmlRevisionReturnsToReleasePoolWithoutPreExecution() {
        ticket.setTicketInfo(info("PROD_DML", "VIA_RELEASE"));
        doAnswer(call -> {
            SplitScript script = new SplitScript(); script.setIndex(1); script.setScript("UPDATE b SET x=2 WHERE id=1;");
            script.setType(EnumSet.of(SplitQueryType.UPDATE)); return Stream.of(script);
        }).when(analysis).analysisSplitStream(any(), any(), any(), anyInt(), anyInt());
        request.getGroups().get(0).setReplacementSql("UPDATE b SET x=2 WHERE id=1;");
        tickets.resubmit("tenant", "owner", request);
        verify(approvalStates).updateApprovalStatus(100L, ApprovalStatus.WAIT_RELEASE, "Resubmitted after revision");
        verify(states, never()).forkPreValidation(any(), any(), anyString(), anyString());
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), anyString());
    }

    @Test
    public void preRetryUpdatesOnlyRemainingProductionDefinition() {
        original.setExecutionScope("PRE"); revised.setExecutionScope("PRE");
        tickets.resubmit("tenant", "owner", request);
        verify(states).syncPendingProduction(revised, "owner", "fixed");
        verify(states, never()).forkPreValidation(any(), any(), anyString(), anyString());
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), anyString());
    }

    @Test
    public void model2RejectsLegacyFullTextRevisionBeforeAnySqlMutation() {
        request.getGroups().get(0).setExpectedRevision(null);
        request.getGroups().get(0).setSqlContent("overwrite successful prefix");
        try {
            tickets.resubmit("tenant", "owner", request);
            fail("model2 must require revision and suffix boundary");
        } catch (ErrorMessageException expected) {
            verify(states, never()).revise(anyLong(), anyInt(), anyString(), any(), anyString(), anyString());
            verify(groups.stmtMapper(), never()).updateSqlForRevision(anyLong(), anyString(), anyString());
        }
    }

    @Test
    public void partialDatabaseRevisionPersistsOnlySelectedAndDoesNotAdvanceOrDispatch() {
        DmTicketDbStmtDO remaining = remainingFailedGroup();
        ticket.setApproType(com.clougence.clouddm.platform.dal.model.approval.ApprovalType.External);
        when(groups.stmtMapper().queryByTicketId(100L)).thenReturn(List.of(group, remaining));
        tickets.resubmit("tenant", "owner", request);
        assertEquals("PENDING", group.getExecStatus());
        assertEquals("FAILED", remaining.getExecStatus());
        verify(groups.stmtMapper()).updateSqlForRevision(eq(200L), eq(revised.getFullSql()), anyString());
        verify(groups.stmtMapper(), never()).updateSqlForRevision(eq(201L), anyString(), anyString());
        verify(states, never()).revise(eq(501L), anyInt(), anyString(), any(), anyString(), anyString());
        verifyNoInteractions(approvalStates);
        ArgumentCaptor<com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO> audit =
            ArgumentCaptor.forClass(com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO.class);
        verify(events.eventMapper()).insert(audit.capture());
        assertEquals("REVISION", audit.getValue().getToStatus());
        assertTrue(audit.getValue().getEventData().contains("GROUP_REVISION_STAGED"));
    }

    @Test
    public void finalDatabaseRevisionHonorsPreviouslyStagedProductionIntentAndAllGroupRisk() {
        DmTicketDbStmtDO remaining = remainingFailedGroup();
        group.setExecStatus("PENDING");
        group.setPrecheckResult("{\"productionRevision\":true,\"executionModelVersion\":2,\"changeType\":\"DDL\","
            + "\"estimatedRows\":50,\"statements\":[{\"type\":\"DROP_COLUMN\",\"sql\":\"ALTER TABLE a DROP COLUMN secret\"}],"
            + "\"tables\":[\"a\"]}");
        ticket.setTicketInfo(info("PRE_DDL", "VIA_RELEASE"));
        when(groups.stmtMapper().queryByTicketId(100L)).thenReturn(List.of(group, remaining));
        DmSqlExecutionPlanDO second = plan(501L, "PRE", 1);
        DmSqlExecutionPlanDO secondRevised = plan(501L, "PRE", 2);
        secondRevised.setFullSql("ALTER TABLE c ADD COLUMN x int;");
        when(states.findRevisionPlanForGroup(201L)).thenReturn(second);
        when(states.revise(501L, 1, "second-failed", replacement, "fixed", "owner")).thenReturn(secondRevised);
        SqlExecutionViewVO emptyPrefix = new SqlExecutionViewVO(); emptyPrefix.setUnits(List.of());
        when(states.view(secondRevised)).thenReturn(emptyPrefix);
        GovTicketV2ResubmitFO.GroupInput input = new GovTicketV2ResubmitFO.GroupInput();
        input.setGroupId(201L); input.setExpectedRevision(1); input.setResumeFromUnitId("second-failed");
        input.setReplacementSql("ALTER TABLE c ADD COLUMN x int;");
        input.setReplacementUnits(List.of("ALTER TABLE c ADD COLUMN x int;"));
        request.setGroups(List.of(input));
        tickets.resubmit("tenant", "owner", request);
        verify(approvalStates).updateApprovalStatus(100L, ApprovalStatus.WAIT_APPROVAL, "Resubmitted after revision");
        verify(approvalStates, never()).updateApprovalStatus(eq(100L), eq(ApprovalStatus.WAIT_RELEASE), anyString());
        verify(groups.stmtMapper(), never()).updateSqlForRevision(eq(200L), anyString(), anyString());
        ArgumentCaptor<DmApprovalDO> saved = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvals.approvalMapper()).updateById(saved.capture());
        ApprovalMO risk = JsonUtils.toObj(saved.getValue().getTicketInfo(), ApprovalMO.class);
        assertEquals("HIGH", risk.getRiskLevel());
        assertTrue(risk.getImpactScope().contains("a"));
        assertEquals(Long.valueOf(50L), saved.getValue().getExpectedAffectedRows());
    }

    @Test
    public void stagedProductionDmlDoesNotUseExternalDirectDispatchOnFinalDatabase() {
        DmTicketDbStmtDO remaining = remainingFailedGroup();
        group.setExecStatus("PENDING");
        group.setPrecheckResult("{\"productionRevision\":true,\"changeType\":\"DML\",\"statements\":[{\"type\":\"UPDATE\"}]}");
        ticket.setApproType(com.clougence.clouddm.platform.dal.model.approval.ApprovalType.External);
        ticket.setTicketInfo(info("PROD_DML", "DIRECT"));
        when(groups.stmtMapper().queryByTicketId(100L)).thenReturn(List.of(group, remaining));
        DmSqlExecutionPlanDO second = plan(501L, "PRE", 1);
        DmSqlExecutionPlanDO secondRevised = plan(501L, "PRE", 2);
        secondRevised.setFullSql("UPDATE c SET x=1 WHERE id=1;");
        when(states.findRevisionPlanForGroup(201L)).thenReturn(second);
        when(states.revise(501L, 1, "second-failed", replacement, "fixed", "owner")).thenReturn(secondRevised);
        SqlExecutionViewVO empty = new SqlExecutionViewVO(); empty.setUnits(List.of());
        when(states.view(secondRevised)).thenReturn(empty);
        doAnswer(call -> {
            SplitScript script = new SplitScript(); script.setIndex(1); script.setScript("UPDATE c SET x=1 WHERE id=1;");
            script.setType(EnumSet.of(SplitQueryType.UPDATE)); return Stream.of(script);
        }).when(analysis).analysisSplitStream(any(), any(), any(), anyInt(), anyInt());
        GovTicketV2ResubmitFO.GroupInput input = new GovTicketV2ResubmitFO.GroupInput();
        input.setGroupId(201L); input.setExpectedRevision(1); input.setResumeFromUnitId("second-failed");
        input.setReplacementSql("UPDATE c SET x=1 WHERE id=1;");
        input.setReplacementUnits(List.of("UPDATE c SET x=1 WHERE id=1;"));
        request.setGroups(List.of(input));
        tickets.resubmit("tenant", "owner", request);
        verify(approvalStates).updateApprovalStatus(100L, ApprovalStatus.WAIT_RELEASE, "Resubmitted after revision");
        verify(approvalStates, never()).updateProcessStatus(anyLong(), any(), any(), anyString());
        verify(approvalStates, never()).markExecutionDispatched(anyString());
    }

    private DmTicketDbStmtDO remainingFailedGroup() {
        DmTicketDbStmtDO remaining = new DmTicketDbStmtDO();
        remaining.setId(201L); remaining.setTicketId(100L); remaining.setPairId(300L);
        remaining.setDsId(20L); remaining.setDbName("another_db"); remaining.setExecutionModelVersion(2);
        remaining.setExecStatus("FAILED"); remaining.setSqlContent("ALTER TABLE c ADD COLUMN broken int;");
        remaining.setPrecheckResult("{\"changeType\":\"DDL\",\"statements\":[{\"type\":\"ALTER_TABLE\"}]}");
        return remaining;
    }

    private DmSqlExecutionPlanDO plan(long id, String scope, int revision) {
        DmSqlExecutionPlanDO row = new DmSqlExecutionPlanDO();
        row.setId(id); row.setRevision(revision); row.setExecutionScope(scope); row.setDsId(20L);
        return row;
    }

    private String info(String type, String mode) {
        ApprovalMO info = new ApprovalMO(); info.setTicketType(type); info.setApprovalMode(mode);
        info.setPairIds(List.of(300L)); return JsonUtils.toJson(info);
    }

    private void put(String field, Object value) {
        ReflectionTestUtils.setField(tickets, field, value);
    }
}
