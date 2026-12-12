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
package com.clougence.clouddm.console.web.component.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.adapter.mysql.MyUmiAttributeNames;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveBatch;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveTableDetailVO;
import com.clougence.clouddm.platform.dal.access.GovSchemaArchiveDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.govarchive.DmGovSchemaArchiveItemMapper;
import com.clougence.clouddm.platform.dal.mapper.govarchive.DmGovSchemaArchiveRunMapper;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveItemDO;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveRunDO;
import com.clougence.schema.umi.special.rdb.RdbColumn;
import com.clougence.schema.umi.special.rdb.RdbTable;

/**
 * Unit tests for SchemaArchiveServiceImpl: batch persistence, status mapping,
 * idempotency and the audit read path.
 */
public class SchemaArchiveServiceImplTest {

    private SchemaArchiveServiceImpl service;

    private GovSchemaArchiveDal        archiveDal;
    private DmGovSchemaArchiveRunMapper runMapper;
    private DmGovSchemaArchiveItemMapper itemMapper;
    private SystemDal                  systemDal;

    private static final long PATROL_RUN_ID = 100L;
    private static final long ARCHIVE_RUN_ID = 500L;
    private static final long PAIR_ID        = 1L;
    private static final long PROD_DS_ID     = 10L;
    private static final String PROD_DB      = "prod_db";

    @Before
    public void setUp() {
        service = new SchemaArchiveServiceImpl();

        archiveDal = mock(GovSchemaArchiveDal.class);
        runMapper = mock(DmGovSchemaArchiveRunMapper.class);
        itemMapper = mock(DmGovSchemaArchiveItemMapper.class);
        systemDal = mock(SystemDal.class);

        when(archiveDal.runMapper()).thenReturn(runMapper);
        when(archiveDal.itemMapper()).thenReturn(itemMapper);
        when(systemDal.fetchSystemConf(eq("govSchemaArchiveEnabled"), eq(Boolean.class), anyBoolean())).thenReturn(true);
        when(runMapper.insertRun(any())).thenAnswer(inv -> {
            DmGovSchemaArchiveRunDO row = inv.getArgument(0);
            if (row != null) {
                row.setId(ARCHIVE_RUN_ID);
            }
            return 1;
        });

        ReflectionTestUtils.setField(service, "archiveDal", archiveDal);
        ReflectionTestUtils.setField(service, "systemDal", systemDal);
    }

    // ==================== helpers ====================

    private RdbTable buildTable(String name) {
        RdbTable table = new RdbTable();
        table.setName(name);
        table.setAttribute(MyUmiAttributeNames.CHARACTER_SET, "utf8mb4");
        table.setAttribute(MyUmiAttributeNames.COLLATION, "utf8mb4_general_ci");
        table.setAttribute(MyUmiAttributeNames.ENGINE, "InnoDB");

        Map<String, RdbColumn> cols = new HashMap<>();
        RdbColumn id = new RdbColumn();
        id.setName("id");
        id.setIndex(1);
        id.setAttribute(MyUmiAttributeNames.DATA_TYPE, "int");
        id.setAttribute(MyUmiAttributeNames.COLUMN_TYPE, "int");
        cols.put("id", id);
        table.setColumns(cols);
        return table;
    }

    private SchemaArchiveBatch.TableStructure captured(String tableName) {
        SchemaArchiveBatch.TableStructure entry = new SchemaArchiveBatch.TableStructure();
        entry.setTableName(tableName);
        entry.setTable(buildTable(tableName));
        return entry;
    }

    private SchemaArchiveBatch.TableStructure failed(String tableName) {
        SchemaArchiveBatch.TableStructure entry = new SchemaArchiveBatch.TableStructure();
        entry.setTableName(tableName);
        entry.setError("metadata RPC failed");
        return entry;
    }

    private SchemaArchiveBatch buildBatch(String patrolStatus, SchemaArchiveBatch.TableStructure... tables) {
        SchemaArchiveBatch batch = new SchemaArchiveBatch();
        batch.setPatrolRunId(PATROL_RUN_ID);
        batch.setTriggerType("AUTO");
        batch.setPatrolStatus(patrolStatus);
        batch.setPairsTotal(1);

        SchemaArchiveBatch.PairTables pair = new SchemaArchiveBatch.PairTables();
        pair.setPairId(PAIR_ID);
        pair.setProdDsId(PROD_DS_ID);
        pair.setProdDbName(PROD_DB);
        for (SchemaArchiveBatch.TableStructure table : tables) {
            pair.getTables().add(table);
        }
        batch.getPairs().add(pair);
        return batch;
    }

    @SuppressWarnings("unchecked")
    private List<DmGovSchemaArchiveItemDO> captureItems() {
        ArgumentCaptor<List<DmGovSchemaArchiveItemDO>> captor = ArgumentCaptor.forClass(List.class);
        verify(itemMapper).batchInsert(captor.capture());
        return captor.getValue();
    }

    // ==================== archive ====================

    @Test
    public void archivePatrolRun_persistsStructuresAndMapsStatus() {
        service.archivePatrolRun(buildBatch("DONE", captured("t1"), failed("t2")));

        ArgumentCaptor<DmGovSchemaArchiveRunDO> runCaptor = ArgumentCaptor.forClass(DmGovSchemaArchiveRunDO.class);
        verify(runMapper).insertRun(runCaptor.capture());
        assertEquals(PATROL_RUN_ID, (long) runCaptor.getValue().getPatrolRunId());
        assertEquals("AUTO", runCaptor.getValue().getTriggerType());
        assertEquals("RUNNING", runCaptor.getValue().getStatus());
        assertNotNull(runCaptor.getValue().getSnapshotDate());

        List<DmGovSchemaArchiveItemDO> rows = captureItems();
        assertEquals(2, rows.size());
        assertEquals("CAPTURED", rows.get(0).getCaptureStatus());
        assertNotNull(rows.get(0).getStructureJson());
        assertNotNull(rows.get(0).getFingerprint());
        assertNotNull(rows.get(0).getDdlSql());
        assertEquals("FAILED", rows.get(1).getCaptureStatus());
        assertEquals("metadata RPC failed", rows.get(1).getCaptureError());
        assertNull(rows.get(1).getStructureJson());

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(runMapper).updateStatus(eq(ARCHIVE_RUN_ID), eq("PARTIAL"), eq(1), eq(1), errorCaptor.capture());
        assertTrue(errorCaptor.getValue().contains("1 table structure(s) could not be read"));
    }

    @Test
    public void archivePatrolRun_allCaptured_isDone() {
        service.archivePatrolRun(buildBatch("DONE", captured("t1")));

        verify(runMapper).updateStatus(ARCHIVE_RUN_ID, "DONE", 1, 1, null);
    }

    @Test
    public void archivePatrolRun_patrolPartial_isPartial() {
        service.archivePatrolRun(buildBatch("PARTIAL", captured("t1")));

        verify(runMapper).updateStatus(eq(ARCHIVE_RUN_ID), eq("PARTIAL"), eq(1), eq(1), any());
    }

    @Test
    public void archivePatrolRun_patrolCancelled_isCancelled() {
        service.archivePatrolRun(buildBatch("CANCELLED", captured("t1")));

        verify(runMapper).updateStatus(eq(ARCHIVE_RUN_ID), eq("CANCELLED"), eq(1), eq(1), any());
    }

    @Test
    public void archivePatrolRun_disabledDoesNothing() {
        when(systemDal.fetchSystemConf(eq("govSchemaArchiveEnabled"), eq(Boolean.class), anyBoolean())).thenReturn(false);

        service.archivePatrolRun(buildBatch("DONE", captured("t1")));

        verify(runMapper, never()).insertRun(any());
        verify(itemMapper, never()).batchInsert(any());
    }

    @Test
    public void archivePatrolRun_alreadyArchivedSkips() {
        doThrow(new DuplicateKeyException("uk_archive_run_patrol")).when(runMapper).insertRun(any());

        service.archivePatrolRun(buildBatch("DONE", captured("t1")));

        verify(itemMapper, never()).batchInsert(any());
        verify(runMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), anyInt(), any());
    }

    @Test
    public void archivePatrolRun_emptyPairsDoesNothing() {
        SchemaArchiveBatch batch = new SchemaArchiveBatch();
        batch.setPatrolRunId(PATROL_RUN_ID);

        service.archivePatrolRun(batch);

        verify(runMapper, never()).insertRun(any());
    }

    // ==================== read path ====================

    @Test
    public void runDetail_mapsBatchPairsAndPage() {
        DmGovSchemaArchiveRunDO run = new DmGovSchemaArchiveRunDO();
        run.setId(ARCHIVE_RUN_ID);
        run.setPatrolRunId(PATROL_RUN_ID);
        run.setStatus("DONE");
        run.setTablesArchived(1);
        when(runMapper.queryById(ARCHIVE_RUN_ID)).thenReturn(run);

        DmGovSchemaArchiveItemDO pairRow = new DmGovSchemaArchiveItemDO();
        pairRow.setPairId(PAIR_ID);
        pairRow.setProdDbName(PROD_DB);
        when(itemMapper.queryPairsByRunId(ARCHIVE_RUN_ID)).thenReturn(List.of(pairRow));

        DmGovSchemaArchiveItemDO tableRow = new DmGovSchemaArchiveItemDO();
        tableRow.setId(7L);
        tableRow.setPairId(PAIR_ID);
        tableRow.setProdDbName(PROD_DB);
        tableRow.setTableName("t1");
        tableRow.setCaptureStatus("CAPTURED");
        when(itemMapper.queryByRunIdPage(ARCHIVE_RUN_ID, null, 0, 50)).thenReturn(List.of(tableRow));
        when(itemMapper.countByRunId(ARCHIVE_RUN_ID, null)).thenReturn(1L);

        GovArchiveRunDetailVO detail = service.runDetail(ARCHIVE_RUN_ID, 1, 50, null);

        assertNotNull(detail);
        assertEquals(ARCHIVE_RUN_ID, (long) detail.getRun().getId());
        assertEquals(1, detail.getPairs().size());
        assertEquals("t1", detail.getItems().get(0).getTableName());
        assertEquals(1L, detail.getTotal());
    }

    @Test
    public void tableDetail_returnsDdlAndStructure() {
        DmGovSchemaArchiveItemDO row = new DmGovSchemaArchiveItemDO();
        row.setId(7L);
        row.setArchiveRunId(ARCHIVE_RUN_ID);
        row.setTableName("t1");
        row.setCaptureStatus("CAPTURED");
        row.setDdlSql("CREATE TABLE `t1` (`id` int);");
        row.setStructureJson("{\"name\":\"t1\"}");
        when(itemMapper.queryDetailById(7L)).thenReturn(row);

        GovArchiveTableDetailVO detail = service.tableDetail(7L);

        assertEquals("CREATE TABLE `t1` (`id` int);", detail.getDdlSql());
        assertEquals("{\"name\":\"t1\"}", detail.getStructureJson());
    }

    @Test
    public void tableDetail_missingReturnsNull() {
        when(itemMapper.queryDetailById(9L)).thenReturn(null);

        assertNull(service.tableDetail(9L));
    }
}
