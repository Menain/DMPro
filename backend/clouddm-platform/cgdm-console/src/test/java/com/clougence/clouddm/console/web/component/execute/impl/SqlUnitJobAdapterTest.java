package com.clougence.clouddm.console.web.component.execute.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.sidecar.autoexec.*;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.unit.*;
import com.clougence.clouddm.console.web.util.DmDsUtils;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.executionunit.*;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.*;
import com.clougence.clouddm.platform.dal.model.executionunit.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.execute.session.*;
import com.clougence.clouddm.sdk.execute.unit.*;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.sql.analysis.behavior.*;
import com.clougence.clouddm.sdk.sql.SqlEngineSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.utils.JsonUtils;

public class SqlUnitJobAdapterTest {
    private SqlUnitJobAdapter adapter;
    private SqlExecutionStateService states;
    private DmSqlExecutionPlanMapper plans;
    private DmSqlExecutionAttemptMapper attempts;
    private QueryAnalysisService analysis;
    private DmDsConfigService configs;
    private DmExecAutoJobDO job;
    private DmSqlExecutionPlanDO plan;
    private SqlExecutionViewVO view;
    private DataSourceConfig config;
    private DmDsDO datasource;

    @Before
    public void setUp() {
        adapter = new SqlUnitJobAdapter();
        states = mock(SqlExecutionStateService.class);
        plans = mock(DmSqlExecutionPlanMapper.class);
        attempts = mock(DmSqlExecutionAttemptMapper.class);
        analysis = mock(QueryAnalysisService.class);
        configs = mock(DmDsConfigService.class);
        DataSourceDal datasources = mock(DataSourceDal.class, RETURNS_DEEP_STUBS);
        ReflectionTestUtils.setField(adapter, "stateService", states);
        ReflectionTestUtils.setField(adapter, "planMapper", plans);
        ReflectionTestUtils.setField(adapter, "attemptMapper", attempts);
        ReflectionTestUtils.setField(adapter, "analysisService", analysis);
        ReflectionTestUtils.setField(adapter, "configService", configs);
        ReflectionTestUtils.setField(adapter, "dsDal", datasources);
        ReflectionTestUtils.setField(adapter, "auditService", mock(com.clougence.clouddm.console.web.service.security.AuditService.class));
        job = new DmExecAutoJobDO();
        job.setId(10L); job.setDataSourceId(20L); job.setUid("owner"); job.setLevels(List.of("target_db"));
        job.setConfig(new RsExecAutoJobConfigObj());
        DmDsDO ds = new DmDsDO(); ds.setId(20L); ds.setDsEnvId(30L);
        datasource = ds;
        when(datasources.dsMapper().queryDsIdentityById(20L)).thenReturn(ds);
        config = new DataSourceConfig();
        when(configs.fetchDsConfigFromExists(20L)).thenReturn(config);
        when(configs.parseLevels(anyList())).thenReturn(new DsLevels("30", ds, List.of(), List.of("target_db"), List.of(), Map.of()));
        plan = new DmSqlExecutionPlanDO();
        plan.setId(40L); plan.setRevision(3); plan.setDbName("target_db");
        DmSqlExecutionAttemptDO attempt = new DmSqlExecutionAttemptDO();
        attempt.setAttemptId("attempt"); attempt.setPlanId(40L);
        when(attempts.queryByJobId(10L)).thenReturn(attempt);
        when(plans.selectById(40L)).thenReturn(plan);
        view = new SqlExecutionViewVO(); view.setUnits(List.of());
        when(states.view(plan)).thenReturn(view);
    }

    @Test
    public void rowReplacementPreservesWholeTransactionsAndTrailingLineComments() {
        SqlUnitJobAdapter parser = spy(adapter);
        SqlExecutionUnitPlan single = new SqlExecutionUnitPlan();
        single.setUnits(List.of(new SqlExecutionUnit()));
        SqlExecutionUnitPlan combined = new SqlExecutionUnitPlan();
        combined.setUnits(List.of(new SqlExecutionUnit(), new SqlExecutionUnit()));
        String transaction = "BEGIN; UPDATE a SET x=1; COMMIT;";
        String sql = transaction + "\nUPDATE b SET x=2 -- keep delimiter safe\n;";
        doReturn(single).when(parser).parse(eq(20L), anyString());
        doReturn(combined).when(parser).parse(20L, sql);
        assertSame(combined, parser.parseReplacement(20L, sql, List.of(transaction, "UPDATE b SET x=2 -- keep delimiter safe")));
    }

    @Test(expected = ErrorMessageException.class)
    public void replacementRejectsTwoStatementsInOneTableRow() {
        SqlUnitJobAdapter parser = spy(adapter);
        SqlExecutionUnitPlan combined = new SqlExecutionUnitPlan();
        combined.setUnits(List.of(new SqlExecutionUnit(), new SqlExecutionUnit()));
        doReturn(combined).when(parser).parse(eq(20L), anyString());
        parser.parseReplacement(20L, "UPDATE a SET x=1; DELETE FROM b;", List.of("UPDATE a SET x=1; DELETE FROM b;"));
    }

    @Test
    public void mysqlWithExecutionUnitCapabilityIsSupported() {
        datasource.setDataSourceType(DataSourceType.MySQL);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi split = mock(SplitAnalysisSpi.class);
        when(configs.fetchSqlEngineSpi(config)).thenReturn(engine);
        when(engine.splitAnalysisSpi(any())).thenReturn(split);
        when(split.supportsExecutionUnits()).thenReturn(true);
        assertTrue(adapter.supports(20L));
    }

    @Test
    public void mysqlWithOldParserFailsClosedInsteadOfFallingBackToLegacy() {
        datasource.setDataSourceType(DataSourceType.MySQL);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi split = mock(SplitAnalysisSpi.class);
        when(configs.fetchSqlEngineSpi(config)).thenReturn(engine);
        when(engine.splitAnalysisSpi(any())).thenReturn(split);
        when(split.supportsExecutionUnits()).thenReturn(false);
        try {
            adapter.supports(20L);
            fail("Expected an explicit plugin upgrade error");
        } catch (ErrorMessageException error) {
            assertEquals(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_PLUGIN_UPGRADE_REQUIRED.name()),
                error.getMessage());
        }
    }

    @Test
    public void postgresWithExecutionUnitCapabilityIsSupported() {
        datasource.setDataSourceType(DataSourceType.PostgreSQL);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi split = mock(SplitAnalysisSpi.class);
        when(configs.fetchSqlEngineSpi(config)).thenReturn(engine);
        when(engine.splitAnalysisSpi(any())).thenReturn(split);
        when(split.supportsExecutionUnits()).thenReturn(true);
        assertTrue(adapter.supports(20L));
    }

    @Test
    public void postgresWithOldParserFailsClosedInsteadOfFallingBackToLegacy() {
        datasource.setDataSourceType(DataSourceType.PostgreSQL);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi split = mock(SplitAnalysisSpi.class);
        when(configs.fetchSqlEngineSpi(config)).thenReturn(engine);
        when(engine.splitAnalysisSpi(any())).thenReturn(split);
        when(split.supportsExecutionUnits()).thenReturn(false);
        try {
            adapter.supports(20L);
            fail("Expected an explicit plugin upgrade error");
        } catch (ErrorMessageException error) {
            assertEquals(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_PLUGIN_UPGRADE_REQUIRED.name()),
                error.getMessage());
        }
    }

    @Test
    public void dialectsWithoutUnitPlannerStillUseTheirExistingExecutionPath() {
        datasource.setDataSourceType(DataSourceType.Oracle);
        assertFalse(adapter.supports(20L));
        verify(configs, never()).fetchSqlEngineSpi(any(DataSourceConfig.class));
    }

    @Test
    public void executionRequestHasResultConfigurationAndTicketContext() {
        definition(unit("u1", "UPDATE a SET x=1"));
        QueryRequest analyzed = request(new ObjectName(null, null, "a"));
        when(analysis.analysisRequestsStream(any(), any(), anyList(), anyInt(), anyInt(), any())).thenReturn(Stream.of(analyzed));
        try (MockedStatic<DmDsUtils> utils = utilityContext()) {
            SqlUnitJobDTO prepared = adapter.prepare(job, new SessionContextDTO());
            QueryRequest query = prepared.getUnits().get(0).getStatements().get(0).getRequest();
            assertNotNull(query.getResultConf());
            assertEquals(Requester.TICKET, query.getRequester());
            assertNotNull(query.getQueryId());
            assertEquals(Long.valueOf(20), query.getDsId());
            assertEquals("UPDATE a SET x=1", query.getQueryBody());
            assertNotNull(prepared.getContextDTO());
        }
    }

    @Test
    public void writeTargetUsesExplicitSchemaAndUnqualifiedFallback() {
        definition(unit("u1", "UPDATE source_db.a SET x=1"), unit("u2", "UPDATE b SET x=2"));
        when(analysis.analysisRequestsStream(any(), any(), anyList(), anyInt(), anyInt(), any()))
            .thenAnswer(call -> {
                java.io.Reader reader = call.getArgument(1);
                char[] text = new char[200]; int length = reader.read(text);
                if (new String(text, 0, length).contains("source_db")) return Stream.of(request(new ObjectName(null, "source_db", "a")));
                return Stream.of(request(new ObjectName(null, null, "b")));
            });
        try (MockedStatic<DmDsUtils> utils = utilityContext()) {
            SqlUnitJobDTO prepared = adapter.prepare(job, new SessionContextDTO());
            assertEquals("source_db", prepared.getUnits().get(0).getTransactionalTables().get(0).getSchemaName());
            assertEquals("a", prepared.getUnits().get(0).getTransactionalTables().get(0).getTableName());
            assertEquals("target_db", prepared.getUnits().get(1).getTransactionalTables().get(0).getSchemaName());
            assertEquals("b", prepared.getUnits().get(1).getTransactionalTables().get(0).getTableName());
        }
    }

    @Test
    public void successfulAndVerifiedUnitsNeverReachWorker() {
        SqlExecutionUnit success = unit("success", "UPDATE a SET x=1");
        SqlExecutionUnit verified = unit("verified", "UPDATE b SET x=1");
        definition(success, verified, unit("remaining", "UPDATE c SET x=1"));
        SqlExecutionUnitViewVO first = new SqlExecutionUnitViewVO(); first.setUnit(success); first.setStatus("SUCCESS");
        SqlExecutionUnitViewVO second = new SqlExecutionUnitViewVO(); second.setUnit(verified); second.setStatus("SKIPPED_VERIFIED");
        view.setUnits(List.of(first, second));
        when(analysis.analysisRequestsStream(any(), any(), anyList(), anyInt(), anyInt(), any())).thenAnswer(call -> Stream.of(request(new ObjectName(null, null, "c"))));
        try (MockedStatic<DmDsUtils> utils = utilityContext()) {
            SqlUnitJobDTO prepared = adapter.prepare(job, new SessionContextDTO());
            assertEquals(1, prepared.getUnits().size());
            assertEquals("remaining", prepared.getUnits().get(0).getUnitId());
            assertEquals(Integer.valueOf(3), prepared.getUnits().get(0).getUnitVersion());
            assertEquals("attempt", prepared.getUnits().get(0).getAttemptId());
        }
        verify(analysis, times(1)).analysisRequestsStream(any(), any(), anyList(), anyInt(), anyInt(), any());
    }

    @Test
    public void productionScopeCannotUsePreSuccessAndStableAcrossReleaseIds() {
        DmTicketDbStmtDO group = new DmTicketDbStmtDO(); group.setId(55L);
        DmSqlExecutionPlanDO pre = new DmSqlExecutionPlanDO(); pre.setId(1L); pre.setExecutionScope("PRE");
        DmSqlExecutionPlanDO prod = new DmSqlExecutionPlanDO(); prod.setId(2L); prod.setExecutionScope("PROD");
        when(plans.queryBySourceGroupId(55L)).thenReturn(List.of(prod, pre));
        assertSame(pre, adapter.forGroup(group));
        DmProdReleaseStmtDO first = new DmProdReleaseStmtDO();
        first.setId(70L); first.setSourceStmtId(55L); first.setProdDsId(20L); first.setProdDbName("target_db");
        DmProdReleaseStmtDO second = new DmProdReleaseStmtDO();
        second.setId(71L); second.setSourceStmtId(55L); second.setProdDsId(20L); second.setProdDbName("target_db");
        adapter.forRelease(first); adapter.forRelease(second);
        org.mockito.ArgumentCaptor<String> keys = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(plans, times(2)).queryByScopeKey(keys.capture());
        assertTrue(keys.getAllValues().get(0).startsWith("PROD:55:20:"));
        assertEquals(keys.getAllValues().get(0), keys.getAllValues().get(1));
    }

    private MockedStatic<DmDsUtils> utilityContext() {
        MockedStatic<DmDsUtils> utils = mockStatic(DmDsUtils.class);
        utils.when(() -> DmDsUtils.createRequestCtx(config)).thenAnswer(call -> {
            QueryRequest request = new QueryRequest(); request.setResultConf(new QueryResultConf()); return request;
        });
        utils.when(() -> DmDsUtils.fillRequestConfig(anyList(), eq(20L))).thenAnswer(call -> {
            List<QueryRequest> requests = call.getArgument(0);
            for (QueryRequest request : requests) {
                assertNotNull("Production fillRequestConfig dereferences resultConf", request.getResultConf());
                request.setDsId(20L);
            }
            return null;
        });
        return utils;
    }

    private QueryRequest request(ObjectName name) {
        QueryRequest request = new QueryRequest(); request.setQueryBody("UPDATE a SET x=1");
        BehaviorObject object = new BehaviorObject(); object.setObjectType(TargetType.Table); object.setObjectName(name);
        BehaviorRelation write = new BehaviorRelation(); write.setSubject(object); write.setAction(BehaviorAction.UPDATE);
        BehaviorRelation read = new BehaviorRelation(); read.setSubject(object); read.setAction(BehaviorAction.READ);
        request.setRelations(List.of(write, read)); return request;
    }

    private SqlExecutionUnit unit(String id, String sql) {
        SqlExecutionUnit unit = new SqlExecutionUnit(); unit.setUnitId(id); unit.setKind("STATEMENT");
        SqlExecutionStatement statement = new SqlExecutionStatement(); statement.setSql(sql); statement.setStatementOrder(1);
        unit.setStatements(List.of(statement)); return unit;
    }

    private void definition(SqlExecutionUnit... units) {
        SqlExecutionUnitPlan definition = new SqlExecutionUnitPlan(); definition.setUnits(List.of(units));
        plan.setPlanJson(JsonUtils.toJson(definition));
    }
}
