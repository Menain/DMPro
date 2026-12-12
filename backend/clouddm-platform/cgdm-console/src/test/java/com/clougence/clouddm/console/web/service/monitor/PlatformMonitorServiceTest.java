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
package com.clougence.clouddm.console.web.service.monitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.console.sqlaudit.SqlStatus;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.MonitorDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecSessionMapper;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecSqlAuditMapper;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmTicketDbStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.monitor.DmMonOpAuditMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper;
import com.clougence.clouddm.platform.dal.model.datasource.DataSourceStatus;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecSessionDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecSqlAuditDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAction;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;

public class PlatformMonitorServiceTest {

    private PlatformMonitorService service;

    private DmDsMapper               dsMapper;
    private DmExecSessionMapper      sessionMapper;
    private DmExecSqlAuditMapper     sqlAuditMapper;
    private DmApprovalMapper         approvalMapper;
    private DmProdReleaseMapper      releaseMapper;
    private DmProdReleaseStmtMapper  releaseStmtMapper;
    private DmTicketDbStmtMapper     ticketStmtMapper;
    private DmMonOpAuditMapper       opAuditMapper;
    private DmSysEnvMapper           envMapper;

    @Before
    public void setUp() {
        this.dsMapper = mock(DmDsMapper.class);
        this.sessionMapper = mock(DmExecSessionMapper.class);
        this.sqlAuditMapper = mock(DmExecSqlAuditMapper.class);
        this.approvalMapper = mock(DmApprovalMapper.class);
        this.releaseMapper = mock(DmProdReleaseMapper.class);
        this.releaseStmtMapper = mock(DmProdReleaseStmtMapper.class);
        this.ticketStmtMapper = mock(DmTicketDbStmtMapper.class);
        this.opAuditMapper = mock(DmMonOpAuditMapper.class);
        this.envMapper = mock(DmSysEnvMapper.class);

        DataSourceDal dsDal = mock(DataSourceDal.class);
        when(dsDal.dsMapper()).thenReturn(this.dsMapper);
        ExecutionDal executionDal = mock(ExecutionDal.class);
        when(executionDal.sessionMapper()).thenReturn(this.sessionMapper);
        when(executionDal.sqlAuditMapper()).thenReturn(this.sqlAuditMapper);
        ApprovalDal approvalDal = mock(ApprovalDal.class);
        when(approvalDal.approvalMapper()).thenReturn(this.approvalMapper);
        ProdReleaseDal releaseDal = mock(ProdReleaseDal.class);
        when(releaseDal.releaseMapper()).thenReturn(this.releaseMapper);
        when(releaseDal.stmtMapper()).thenReturn(this.releaseStmtMapper);
        TicketDbStmtDal ticketDbStmtDal = mock(TicketDbStmtDal.class);
        when(ticketDbStmtDal.stmtMapper()).thenReturn(this.ticketStmtMapper);
        MonitorDal monitorDal = mock(MonitorDal.class);
        when(monitorDal.opAuditMapper()).thenReturn(this.opAuditMapper);
        SystemDal systemDal = mock(SystemDal.class);
        when(systemDal.envMapper()).thenReturn(this.envMapper);

        this.service = new PlatformMonitorService();
        ReflectionTestUtils.setField(this.service, "dsDal", dsDal);
        ReflectionTestUtils.setField(this.service, "executionDal", executionDal);
        ReflectionTestUtils.setField(this.service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(this.service, "releaseDal", releaseDal);
        ReflectionTestUtils.setField(this.service, "ticketDbStmtDal", ticketDbStmtDal);
        ReflectionTestUtils.setField(this.service, "monitorDal", monitorDal);
        ReflectionTestUtils.setField(this.service, "systemDal", systemDal);
    }

    @Test
    public void emptyTenantReturnsZeroCounters() {
        when(this.dsMapper.listByOwner("puid")).thenReturn(new ArrayList<>());
        when(this.opAuditMapper.selectMaps(any())).thenReturn(new ArrayList<>());

        Map<String, Object> result = this.service.overview("puid");

        assertEquals(0L, ((Number) child(result, "dataSources").get("total")).longValue());
        assertEquals(0L, ((Number) child(result, "connections").get("total")).longValue());
        assertEquals(0L, ((Number) child(result, "logins").get("usersToday")).longValue());
        assertEquals(0L, ((Number) child(result, "execution").get("runningStmtsTotal")).longValue());
        assertEquals(0L, ((Number) child(result, "todaySql").get("total")).longValue());
        assertTrue(((List<?>) child(result, "todaySql").get("byEnv")).isEmpty());
    }

    @Test
    public void classifiesTodaySqlByTypeAndEnvironment() {
        DmDsDO prod = dataSource(1L, 10L, DataSourceStatus.Normal);
        DmDsDO test = dataSource(2L, 20L, DataSourceStatus.ConnectionFailed);
        when(this.dsMapper.listByOwner("puid")).thenReturn(Arrays.asList(prod, test));
        when(this.envMapper.selectList(any())).thenReturn(Arrays.asList(env(10L, "生产"), env(20L, "测试")));
        when(this.sessionMapper.selectList(any())).thenReturn(Arrays.asList(session(1L, "MySQL")));
        when(this.approvalMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(this.releaseMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(this.opAuditMapper.selectMaps(any())).thenReturn(new ArrayList<>());

        List<DmExecSqlAuditDO> audits = new ArrayList<>();
        audits.add(audit(1L, BehaviorAction.CREATE, SqlStatus.SUCCESS, "create table t"));
        audits.add(audit(1L, BehaviorAction.UPDATE, SqlStatus.FAILURE, "update t set c = 1"));
        audits.add(audit(2L, null, SqlStatus.SUCCESS, "select 1"));
        when(this.sqlAuditMapper.selectList(any())).thenReturn(audits);

        Map<String, Object> result = this.service.overview("puid");

        Map<String, Object> sources = child(result, "dataSources");
        assertEquals(2L, ((Number) sources.get("total")).longValue());
        assertEquals(1L, ((Number) sources.get("normal")).longValue());
        assertEquals(1L, ((Number) sources.get("abnormal")).longValue());
        assertEquals(1L, ((Number) child(result, "connections").get("total")).longValue());

        Map<String, Object> today = child(result, "todaySql");
        assertEquals(3L, ((Number) today.get("total")).longValue());
        assertEquals(2L, ((Number) today.get("success")).longValue());
        assertEquals(1L, ((Number) today.get("failed")).longValue());
        assertEquals(1, countOf(today.get("byType"), "DDL"));
        assertEquals(1, countOf(today.get("byType"), "DML"));
        assertEquals(1, countOf(today.get("byType"), "QUERY"));

        List<?> byEnv = (List<?>) today.get("byEnv");
        assertEquals(2, byEnv.size());
        Map<?, ?> prodRow = (Map<?, ?>) byEnv.get(0);
        assertEquals("生产", prodRow.get("env"));
        assertEquals(2L, ((Number) prodRow.get("total")).longValue());
        assertEquals(1L, ((Number) prodRow.get("ddl")).longValue());
        assertEquals(1L, ((Number) prodRow.get("dml")).longValue());
        assertEquals(1L, ((Number) prodRow.get("failed")).longValue());
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        return (Map<String, Object>) parent.get(key);
    }

    private static int countOf(Object rows, String type) {
        for (Object item : (List<?>) rows) {
            Map<?, ?> row = (Map<?, ?>) item;
            if (type.equals(row.get("type"))) {
                return ((Number) row.get("count")).intValue();
            }
        }
        return -1;
    }

    private static DmDsDO dataSource(Long id, Long envId, DataSourceStatus status) {
        DmDsDO ds = new DmDsDO();
        ds.setId(id);
        ds.setDsEnvId(envId);
        ds.setDataSourceType(DataSourceType.MySQL);
        ds.setStatus(status);
        return ds;
    }

    private static DmSysEnvDO env(Long id, String name) {
        DmSysEnvDO env = new DmSysEnvDO();
        env.setId(id);
        env.setEnvName(name);
        return env;
    }

    private static DmExecSessionDO session(Long dsId, String type) {
        DmExecSessionDO session = new DmExecSessionDO();
        session.setDatasourceId(dsId);
        session.setDatasourceType(type);
        return session;
    }

    private static DmExecSqlAuditDO audit(Long dsId, BehaviorAction action, SqlStatus status, String sql) {
        DmExecSqlAuditDO row = new DmExecSqlAuditDO();
        row.setDsId(dsId);
        row.setStatus(status);
        row.setExecSql(sql);
        if (action != null) {
            BehaviorRelation relation = new BehaviorRelation();
            relation.setAction(action);
            row.setBehaviors(Arrays.asList(relation));
        }
        return row;
    }
}