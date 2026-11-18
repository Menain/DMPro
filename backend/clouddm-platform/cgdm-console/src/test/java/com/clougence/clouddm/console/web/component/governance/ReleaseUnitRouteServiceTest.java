package com.clougence.clouddm.console.web.component.governance;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;
import com.clougence.clouddm.console.web.model.vo.ghost.GhostRouteProbe;
import com.clougence.clouddm.console.web.service.ghost.GhostService;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionStatement;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

public class ReleaseUnitRouteServiceTest {

    private static final String ALTER = "ALTER TABLE orders ADD COLUMN memo varchar(32)";

    private ReleaseUnitRouteService service;
    private ProdReleaseDal          releases;
    private ExecutionDal            execution;
    private GhostService            ghost;
    private SqlExecutionStateService states;
    private SqlUnitJobAdapter       adapter;
    private AutoExecService         autoExec;
    private DataSourceConfig        config;
    private DmProdReleaseStmtDO     stmt;
    private DmProdReleaseDO         release;
    private DmSqlExecutionPlanDO    plan;
    private DmExecAutoJobDO         job;

    @Before
    public void setUp() {
        service = new ReleaseUnitRouteService();
        releases = mock(ProdReleaseDal.class, RETURNS_DEEP_STUBS);
        execution = mock(ExecutionDal.class, RETURNS_DEEP_STUBS);
        ghost = mock(GhostService.class);
        states = mock(SqlExecutionStateService.class);
        adapter = mock(SqlUnitJobAdapter.class);
        autoExec = mock(AutoExecService.class);
        config = mock(DataSourceConfig.class);
        var dsDal = mock(DataSourceDal.class, RETURNS_DEEP_STUBS);
        var configService = mock(DmDsConfigService.class);
        var analysis = mock(QueryAnalysisService.class);
        DmDsDO ds = new DmDsDO();
        ds.setId(1L);
        when(dsDal.dsMapper().queryDsIdentityById(1L)).thenReturn(ds);
        when(configService.fetchDsConfigFromExists(1L)).thenReturn(config);
        when(analysis.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> Stream.of(new SplitScript(Set.of(SplitQueryType.ALTER_TABLE), ALTER, List.of())));
        ReflectionTestUtils.setField(service, "releaseDal", releases);
        ReflectionTestUtils.setField(service, "executionDal", execution);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "systemDal", mock(SystemDal.class));
        ReflectionTestUtils.setField(service, "configService", configService);
        ReflectionTestUtils.setField(service, "analysisService", analysis);
        ReflectionTestUtils.setField(service, "ghostService", ghost);
        ReflectionTestUtils.setField(service, "states", states);
        ReflectionTestUtils.setField(service, "sqlUnitJobAdapter", adapter);
        ReflectionTestUtils.setField(service, "autoExecService", autoExec);

        stmt = new DmProdReleaseStmtDO();
        stmt.setId(90L);
        stmt.setReleaseId(9L);
        stmt.setProdDsId(1L);
        stmt.setProdDbName("shop");
        stmt.setExecStatus("EXECUTING");
        release = new DmProdReleaseDO();
        release.setId(9L);
        release.setStatus("EXECUTING");
        plan = new DmSqlExecutionPlanDO();
        plan.setId(10L);
        job = new DmExecAutoJobDO();
        job.setId(5L);
        job.setUid("owner");
        job.setDependOnReleaseStmtId(90L);
        when(releases.stmtMapper().queryById(90L)).thenReturn(stmt);
        when(releases.stmtMapper().queryByIdForUpdate(90L)).thenReturn(stmt);
        when(releases.releaseMapper().selectByIdForUpdate(9L)).thenReturn(release);
        when(releases.releaseMapper().queryById(9L)).thenReturn(release);
        when(adapter.forRelease(stmt)).thenReturn(plan);
        when(execution.autoJobMapper().queryByDependOnReleaseStmtId(90L)).thenReturn(job);
    }

    private static SqlExecutionUnit unit(String sql) {
        SqlExecutionStatement statement = new SqlExecutionStatement();
        statement.setSql(sql);
        SqlExecutionUnit unit = new SqlExecutionUnit();
        unit.setUnitId("u1");
        unit.setKind("STATEMENT");
        unit.setStatements(List.of(statement));
        return unit;
    }

    private void probe(boolean exceeded, boolean uniqueKey) {
        GhostRouteProbe probe = new GhostRouteProbe();
        probe.setProbed(true);
        probe.setTableFound(true);
        probe.setExceeded(exceeded);
        probe.setUniqueKeyPresent(uniqueKey);
        probe.setTableRows(5_000_000L);
        probe.setRowThreshold(1_000_000L);
        when(ghost.probeForRoute(eq("owner"), any(), eq(config), eq("shop"), eq("orders"))).thenReturn(probe);
    }

    @Test
    public void largeProductionTableAlterIsRoutedToGhost() {
        probe(true, true);
        var decision = service.decide(stmt, unit(ALTER), "owner");
        assertEquals(SqlUnitRouteDTO.TYPE_GHOST, decision.route().getType());
        assertEquals("orders", decision.route().getTableName());
        assertEquals(Long.valueOf(5_000_000L), decision.route().getRows());
    }

    @Test
    public void smallTableKeylessTableOrTunnelRunsOnWorker() {
        probe(false, true);
        assertNull(service.decide(stmt, unit(ALTER), "owner").route());
        probe(true, false);
        assertNull(service.decide(stmt, unit(ALTER), "owner").route());
        probe(true, true);
        when(config.getSshProxyEnabled()).thenReturn(true);
        assertNull(service.decide(stmt, unit(ALTER), "owner").route());
    }

    @Test
    public void unavailableProbeDegradesToDirect() {
        when(ghost.probeForRoute(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("down"));
        var decision = service.decide(stmt, unit(ALTER), "owner");
        assertNull(decision.route());
        assertNull(decision.rejection());
    }

    @Test
    public void successfulRoutedUnitDispatchesTheRemainingUnits() {
        DmSqlExecutionPlanDO pending = new DmSqlExecutionPlanDO();
        pending.setStatus("PENDING");
        when(states.completeRoutedUnit(10L, "u1", 77L, "SUCCESS", null)).thenReturn(pending);
        service.onTerminal(90L, "u1", 77L, "SUCCESS", null);
        verify(autoExec).continueReleaseStmtUnderLock(release, stmt, "owner");
        verify(autoExec, never()).handleReleaseJobCompletion(anyLong(), anyBoolean(), any());
    }

    @Test
    public void lastOrFailedRoutedUnitFinishesTheStatement() {
        DmSqlExecutionPlanDO failed = new DmSqlExecutionPlanDO();
        failed.setStatus("FAILED");
        when(states.completeRoutedUnit(10L, "u1", 77L, "FAILED", "gh-ost failed")).thenReturn(failed);
        service.onTerminal(90L, "u1", 77L, "FAILED", "gh-ost failed");
        verify(autoExec).handleReleaseJobCompletion(5L, false, "gh-ost failed");

        DmSqlExecutionPlanDO done = new DmSqlExecutionPlanDO();
        done.setStatus("SUCCESS");
        when(states.completeRoutedUnit(10L, "u1", 77L, "SUCCESS", null)).thenReturn(done);
        service.onTerminal(90L, "u1", 77L, "SUCCESS", null);
        verify(autoExec).handleReleaseJobCompletion(5L, true, null);
    }

    @Test
    public void staleTerminalCallbackChangesNothing() {
        when(states.completeRoutedUnit(anyLong(), anyString(), any(), anyString(), any())).thenReturn(null);
        service.onTerminal(90L, "u1", 77L, "SUCCESS", null);
        verifyNoInteractions(autoExec);
    }

    @Test
    public void routedUnitOfStoppedReleaseIsWithdrawnUnlaunched() {
        release.setStatus("PAUSING");
        SqlUnitResultDTO routed = new SqlUnitResultDTO();
        routed.setUnitId("u1");
        routed.setRoute(new SqlUnitRouteDTO());
        when(states.routedUnit(plan)).thenReturn(routed);
        service.launchUnderLock(job, plan);
        verify(states).withdrawRoutedUnit(10L, "u1", "PAUSED");
        verify(autoExec).handleReleaseJobPaused(5L);
        verifyNoInteractions(ghost);
    }
}
