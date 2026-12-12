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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.stream.Stream;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseUnitMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseUnitTargetMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncBindingMapper;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitTargetDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

public class PocReleaseServiceTest {

    private PocReleaseService           service;
    private DmPocReleaseMapper          releaseMapper;
    private DmPocReleaseStmtMapper      releaseStmtMapper;
    private DmPocReleaseUnitMapper      unitMapper;
    private DmPocReleaseUnitTargetMapper targetMapper;
    private DmPocSyncBindingMapper      bindingMapper;
    private DmDsMapper                  dsMapper;
    private QueryAnalysisService        analysisService;
    private PocSyncSqlExecutor          sqlExecutor;
    private ExecutorService             executor;

    @Before
    public void setUp() {
        initTableInfo();
        service = new PocReleaseService();
        PocSyncDal dal = mock(PocSyncDal.class);
        releaseMapper = mock(DmPocReleaseMapper.class);
        releaseStmtMapper = mock(DmPocReleaseStmtMapper.class);
        unitMapper = mock(DmPocReleaseUnitMapper.class);
        targetMapper = mock(DmPocReleaseUnitTargetMapper.class);
        bindingMapper = mock(DmPocSyncBindingMapper.class);
        when(dal.releaseMapper()).thenReturn(releaseMapper);
        when(dal.releaseStmtMapper()).thenReturn(releaseStmtMapper);
        when(dal.releaseUnitMapper()).thenReturn(unitMapper);
        when(dal.unitTargetMapper()).thenReturn(targetMapper);
        when(dal.bindingMapper()).thenReturn(bindingMapper);

        DataSourceDal dsDal = mock(DataSourceDal.class);
        dsMapper = mock(DmDsMapper.class);
        when(dsDal.dsMapper()).thenReturn(dsMapper);

        DmDsConfigService dsConfigService = mock(DmDsConfigService.class);
        when(dsConfigService.fetchDsConfigFromExists(anyLong())).thenReturn(mock(DataSourceConfig.class));
        analysisService = mock(QueryAnalysisService.class);
        sqlExecutor = mock(PocSyncSqlExecutor.class);
        executor = mock(ExecutorService.class);

        ReflectionTestUtils.setField(service, "pocSyncDal", dal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
        ReflectionTestUtils.setField(service, "dsConfigService", dsConfigService);
        ReflectionTestUtils.setField(service, "analysisService", analysisService);
        ReflectionTestUtils.setField(service, "sqlExecutor", sqlExecutor);
        ReflectionTestUtils.setField(service, "executor", executor);
        ReflectionTestUtils.setField(service, "pocSyncAuth", mock(PocSyncAuth.class));
    }

    @Test
    public void runRelease_executesDdlOnBoundPocTarget_andMarksDone() {
        stubRelease("ALTER TABLE t ADD COLUMN a int", false);

        service.runRelease(30L);

        verify(sqlExecutor, times(1)).execute(eq("p1"), any(DmDsDO.class), eq("orders_poc"), eq("ALTER TABLE t ADD COLUMN a int"));
        ArgumentCaptor<DmPocReleaseStmtDO> stmtCaptor = ArgumentCaptor.forClass(DmPocReleaseStmtDO.class);
        verify(releaseStmtMapper, atLeastOnce()).updateById(stmtCaptor.capture());
        assertEquals(PocSyncDef.STMT_SUCCESS, stmtCaptor.getValue().getStatus());

        ArgumentCaptor<DmPocReleaseUnitDO> unitCaptor = ArgumentCaptor.forClass(DmPocReleaseUnitDO.class);
        verify(unitMapper, atLeastOnce()).updateById(unitCaptor.capture());
        assertEquals(PocSyncDef.UNIT_SUCCESS, unitCaptor.getValue().getStatus());

        ArgumentCaptor<DmPocReleaseUnitTargetDO> targetCaptor = ArgumentCaptor.forClass(DmPocReleaseUnitTargetDO.class);
        verify(targetMapper, atLeastOnce()).updateById(targetCaptor.capture());
        assertEquals(PocSyncDef.UNIT_SUCCESS, targetCaptor.getValue().getStatus());
    }

    @Test
    public void runRelease_stopsOnFailure_andKeepsFailedStatus() {
        stubRelease("ALTER TABLE t ADD COLUMN a int", true);

        service.runRelease(30L);

        verify(sqlExecutor, times(1)).execute(anyString(), any(DmDsDO.class), anyString(), anyString());
        ArgumentCaptor<DmPocReleaseStmtDO> stmtCaptor = ArgumentCaptor.forClass(DmPocReleaseStmtDO.class);
        verify(releaseStmtMapper, atLeastOnce()).updateById(stmtCaptor.capture());
        assertEquals(PocSyncDef.STMT_FAILED, stmtCaptor.getValue().getStatus());

        ArgumentCaptor<DmPocReleaseUnitDO> unitCaptor = ArgumentCaptor.forClass(DmPocReleaseUnitDO.class);
        verify(unitMapper, atLeastOnce()).updateById(unitCaptor.capture());
        assertEquals(PocSyncDef.UNIT_FAILED, unitCaptor.getValue().getStatus());

        ArgumentCaptor<DmPocReleaseUnitTargetDO> targetCaptor = ArgumentCaptor.forClass(DmPocReleaseUnitTargetDO.class);
        verify(targetMapper, atLeastOnce()).updateById(targetCaptor.capture());
        assertEquals(PocSyncDef.UNIT_FAILED, targetCaptor.getValue().getStatus());
    }

    @Test
    public void statementTimeout_defaultsAndClamps() {
        assertEquals(PocSyncDef.DEFAULT_STATEMENT_TIMEOUT_SECONDS, PocSyncDef.statementTimeoutSeconds(null));
        assertEquals(PocSyncDef.DEFAULT_STATEMENT_TIMEOUT_SECONDS, PocSyncDef.statementTimeoutSeconds(0));
        assertEquals(600, PocSyncDef.statementTimeoutSeconds(600));
        assertEquals(7200, PocSyncDef.statementTimeoutSeconds(99999));
    }

    @Test
    public void listReleases_filtersByReleaseId() {
        when(releaseMapper.selectList(any())).thenReturn(List.of());

        service.listReleases("p1", 121L, null, null, 10);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<DmPocReleaseDO>> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(releaseMapper).selectList(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("id"));
        assertTrue(captor.getValue().getParamNameValuePairs().containsValue(121L));
    }

    @Test
    public void pause_casExecutingToPaused() {
        when(releaseMapper.selectById(30L)).thenReturn(release(PocSyncDef.RELEASE_EXECUTING));
        when(releaseMapper.update(isNull(), any())).thenReturn(1);

        service.pause("p1", "u1", 30L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<DmPocReleaseDO>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(releaseMapper).update(isNull(), captor.capture());
        assertTrue(captor.getValue().getParamNameValuePairs().containsValue(PocSyncDef.RELEASE_PAUSED));
    }

    @Test(expected = ErrorMessageException.class)
    public void pause_rejectsTicketThatIsNotExecuting() {
        when(releaseMapper.selectById(30L)).thenReturn(release(PocSyncDef.RELEASE_PARTIAL));
        when(releaseMapper.update(isNull(), any())).thenReturn(0);

        service.pause("p1", "u1", 30L);
    }

    @Test
    public void updateUnit_rejectsNonDdlReplacement() {
        stubUnitChange(PocSyncDef.RELEASE_PARTIAL, PocSyncDef.UNIT_FAILED);
        when(analysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> Stream.of(script(SplitQueryType.INSERT, "INSERT INTO t VALUES (1)")));

        try {
            service.updateUnit("p1", "u1", 50L, "INSERT INTO t VALUES (1)");
            fail("non-DDL replacement must be rejected");
        } catch (ErrorMessageException e) {
            assertTrue(e.getMessage().contains("DDL"));
        }
        verify(unitMapper, never()).update(isNull(), any());
    }

    @Test
    public void updateUnit_resetsUnit_andContinuesStoppedTicket() {
        stubUnitChange(PocSyncDef.RELEASE_PARTIAL, PocSyncDef.UNIT_FAILED);
        when(analysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> Stream.of(script(SplitQueryType.ALTER_TABLE, "ALTER TABLE t ADD COLUMN a int")));
        when(releaseMapper.update(isNull(), any())).thenReturn(1);

        service.updateUnit("p1", "u1", 50L, "ALTER TABLE t ADD COLUMN a int");

        verify(unitMapper).update(isNull(), any());
        verify(executor).submit(any(Runnable.class));
    }

    @Test
    public void deleteUnit_tombstonesUnit_andContinuesPausedTicket() {
        stubUnitChange(PocSyncDef.RELEASE_PAUSED, PocSyncDef.UNIT_FAILED);
        when(releaseMapper.update(isNull(), any())).thenReturn(1);

        service.deleteUnit("p1", "u1", 50L);

        verify(targetMapper).delete(any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<DmPocReleaseUnitDO>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(unitMapper).update(isNull(), captor.capture());
        assertTrue(captor.getValue().getParamNameValuePairs().containsValue(PocSyncDef.UNIT_DELETED));
        verify(executor).submit(any(Runnable.class));
    }

    @Test
    public void runRelease_doesNotReviveDeletedUnit() {
        when(releaseMapper.selectById(30L)).thenReturn(release(PocSyncDef.RELEASE_EXECUTING));
        DmPocReleaseStmtDO stmt = stmt("ALTER TABLE t ADD COLUMN a int; ALTER TABLE t ADD COLUMN b int");
        when(releaseStmtMapper.selectList(any())).thenReturn(List.of(stmt));

        DmPocReleaseUnitDO deleted = new DmPocReleaseUnitDO();
        deleted.setId(41L);
        deleted.setPocReleaseStmtId(100L);
        deleted.setStmtIndex(1);
        deleted.setStatus(PocSyncDef.UNIT_DELETED);
        List<DmPocReleaseUnitDO> stored = new ArrayList<>(List.of(deleted));
        when(unitMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(stored));
        when(unitMapper.insert(any(DmPocReleaseUnitDO.class))).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return 1;
        });
        when(analysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> Stream.of(script(0, SplitQueryType.ALTER_TABLE, "ALTER TABLE t ADD COLUMN a int"),
                script(1, SplitQueryType.ALTER_TABLE, "ALTER TABLE t ADD COLUMN b int")));
        stubBinding();

        service.runRelease(30L);

        verify(sqlExecutor, times(1)).execute(eq("p1"), any(DmDsDO.class), eq("orders_poc"),
            eq("ALTER TABLE t ADD COLUMN b int"));
        ArgumentCaptor<DmPocReleaseUnitDO> inserted = ArgumentCaptor.forClass(DmPocReleaseUnitDO.class);
        verify(unitMapper, times(1)).insert(inserted.capture());
        assertEquals(Integer.valueOf(2), inserted.getValue().getStmtIndex());
    }

    @Test
    public void runRelease_marksDmlUnitSkipped() {
        when(releaseMapper.selectById(30L)).thenReturn(release(PocSyncDef.RELEASE_EXECUTING));
        DmPocReleaseStmtDO stmt = stmt("INSERT INTO t VALUES (1)");
        when(releaseStmtMapper.selectList(any())).thenReturn(List.of(stmt));
        when(unitMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(analysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(inv -> Stream.of(script(SplitQueryType.INSERT, "INSERT INTO t VALUES (1)")));
        stubBinding();

        service.runRelease(30L);

        verify(sqlExecutor, never()).execute(anyString(), any(DmDsDO.class), anyString(), anyString());
        ArgumentCaptor<DmPocReleaseUnitDO> inserted = ArgumentCaptor.forClass(DmPocReleaseUnitDO.class);
        verify(unitMapper, atLeastOnce()).insert(inserted.capture());
        assertEquals(PocSyncDef.SKIP_DML, inserted.getValue().getSkipReason());
        assertEquals(Boolean.FALSE, inserted.getValue().getDdl());
    }

    private void stubUnitChange(String releaseStatus, String unitStatus) {
        when(releaseMapper.selectById(30L)).thenReturn(release(releaseStatus));

        DmPocReleaseStmtDO stmt = new DmPocReleaseStmtDO();
        stmt.setId(100L);
        stmt.setPocReleaseId(30L);
        stmt.setPrimaryUid("p1");
        stmt.setProdDsId(11L);
        when(releaseStmtMapper.selectById(100L)).thenReturn(stmt);

        DmPocReleaseUnitDO unit = new DmPocReleaseUnitDO();
        unit.setId(50L);
        unit.setPocReleaseStmtId(100L);
        unit.setStmtIndex(1);
        unit.setStatus(unitStatus);
        when(unitMapper.selectById(50L)).thenReturn(unit);
    }

    private void stubBinding() {
        DmPocSyncBindingDO binding = new DmPocSyncBindingDO();
        binding.setId(3L);
        binding.setSourceDsId(11L);
        binding.setSourceDbName("orders");
        binding.setTargetDsId(22L);
        binding.setTargetDbName("orders_poc");
        when(bindingMapper.selectList(any())).thenReturn(List.of(binding));
        DmDsDO targetDs = new DmDsDO();
        targetDs.setId(22L);
        when(dsMapper.queryByOwnerAndId("p1", 22L)).thenReturn(targetDs);
        when(targetMapper.selectOne(any())).thenReturn(null);
    }

    private static DmPocReleaseDO release(String status) {
        DmPocReleaseDO release = new DmPocReleaseDO();
        release.setId(30L);
        release.setPrimaryUid("p1");
        release.setStatus(status);
        return release;
    }

    private static DmPocReleaseStmtDO stmt(String sql) {
        DmPocReleaseStmtDO stmt = new DmPocReleaseStmtDO();
        stmt.setId(100L);
        stmt.setPocReleaseId(30L);
        stmt.setPrimaryUid("p1");
        stmt.setProdDsId(11L);
        stmt.setProdDbName("orders");
        stmt.setSqlContent(sql);
        stmt.setStatus(PocSyncDef.STMT_PENDING);
        return stmt;
    }

    private void stubRelease(String sql, boolean failExecution) {
        DmPocReleaseDO release = new DmPocReleaseDO();
        release.setId(30L);
        release.setPrimaryUid("p1");
        release.setStatus(PocSyncDef.RELEASE_EXECUTING);
        when(releaseMapper.selectById(30L)).thenReturn(release);

        DmPocReleaseStmtDO stmt = new DmPocReleaseStmtDO();
        stmt.setId(100L);
        stmt.setPocReleaseId(30L);
        stmt.setPrimaryUid("p1");
        stmt.setProdDsId(11L);
        stmt.setProdDbName("orders");
        stmt.setSqlContent(sql);
        stmt.setStatus(PocSyncDef.STMT_PENDING);
        when(releaseStmtMapper.selectList(any())).thenReturn(List.of(stmt));

        when(unitMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(unitMapper.selectOne(any())).thenReturn(null);
        // A Stream can be consumed once; the run splits the statement during plan build and again
        // when the statement is reached, so every call must get a fresh stream.
        when(analysisService.analysisSplitStream(any(), any(), any(), anyInt(), anyInt()))
            .thenAnswer(invocation -> Stream.of(script(SplitQueryType.ALTER_TABLE, sql)));

        DmPocSyncBindingDO binding = new DmPocSyncBindingDO();
        binding.setId(3L);
        binding.setSourceDsId(11L);
        binding.setSourceDbName("orders");
        binding.setTargetDsId(22L);
        binding.setTargetDbName("orders_poc");
        when(bindingMapper.selectList(any())).thenReturn(List.of(binding));
        DmDsDO targetDs = new DmDsDO();
        targetDs.setId(22L);
        when(dsMapper.queryByOwnerAndId("p1", 22L)).thenReturn(targetDs);

        when(targetMapper.selectOne(any())).thenReturn(null);
        if (failExecution) {
            doThrow(new IllegalStateException("boom")).when(sqlExecutor)
                .execute(anyString(), any(DmDsDO.class), anyString(), anyString());
        }
    }

    private static void initTableInfo() {
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(
            new MybatisConfiguration(), "poc");
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseDO.class);
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseStmtDO.class);
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseUnitDO.class);
        TableInfoHelper.initTableInfo(assistant, DmPocReleaseUnitTargetDO.class);
    }

    private static SplitScript script(SplitQueryType type, String text) {
        return script(0, type, text);
    }

    private static SplitScript script(int index, SplitQueryType type, String text) {
        SplitScript script = new SplitScript();
        script.setIndex(index);
        script.setType(Set.of(type));
        script.setScript(text);
        return script;
    }
}