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

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilder;
import com.clougence.clouddm.console.web.component.governance.SchemaAlignSqlBuilderPg;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveBatch;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveService;
import com.clougence.clouddm.console.web.component.governance.SchemaFingerprintUtils;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchivePairVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveTableDetailVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveTableVO;
import com.clougence.clouddm.platform.dal.access.GovSchemaArchiveDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.govarchive.DmGovSchemaArchiveItemMapper;
import com.clougence.clouddm.platform.dal.mapper.govarchive.DmGovSchemaArchiveRunMapper;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveItemDO;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveRunDO;
import com.clougence.schema.umi.special.rdb.RdbTable;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Production schema archive (data audit record).
 * <p>
 * One archive batch per patrol run; one row per production table the patrol saw,
 * carrying the canonical structure JSON, the generated CREATE TABLE text and the
 * structure fingerprint. Tables that could not be read are kept as FAILED rows so
 * the audit record states the gap explicitly.
 * <p>
 * The archive is written only from structures the patrol already fetched — no
 * additional metadata RPC is issued. Rows are never deleted automatically; they are
 * the long-term answer to "what did this production table look like in week N".
 */
@Slf4j(topic = "patrol-logger")
@Service
public class SchemaArchiveServiceImpl implements SchemaArchiveService, UnifiedPostConstruct {

    private static final String CFG_ENABLED     = "govSchemaArchiveEnabled";

    private static final String STATUS_RUNNING  = "RUNNING";
    private static final String STATUS_DONE     = "DONE";
    private static final String STATUS_PARTIAL  = "PARTIAL";
    private static final String STATUS_FAILED   = "FAILED";
    private static final String STATUS_CANCELLED = "CANCELLED";

    private static final String CAPTURE_CAPTURED = "CAPTURED";
    private static final String CAPTURE_FAILED   = "FAILED";

    /** Rows per INSERT: structure JSON can be large, keep the packet well below max_allowed_packet. */
    private static final int    INSERT_CHUNK     = 100;

    @Resource
    private GovSchemaArchiveDal archiveDal;
    @Resource
    private SystemDal           systemDal;

    @Override
    public void init() {
        DmGovSchemaArchiveRunMapper runMapper = archiveDal.runMapper();
        try {
            DmGovSchemaArchiveRunDO orphan;
            while ((orphan = runMapper.queryRunning()) != null) {
                runMapper.updateStatus(orphan.getId(), STATUS_FAILED, orphan.getPairsDone(),
                    orphan.getTablesArchived(), "Interrupted by server restart");
                log.info("[SchemaArchive] Orphaned RUNNING batch {} marked FAILED on startup", orphan.getId());
            }
        } catch (Exception e) {
            log.warn("[SchemaArchive] Startup orphan cleanup failed", e);
        }
    }

    @Override
    public void stop() {
        // No background thread of its own — the patrol executor drives archiving.
    }

    // ==================== archive ====================

    @Override
    public void archivePatrolRun(SchemaArchiveBatch batch) {
        if (batch == null || batch.getPairs().isEmpty()) {
            return;
        }
        if (!fetchConfig(CFG_ENABLED, Boolean.class, true)) {
            log.info("[SchemaArchive] archive disabled ({}), patrol run {} not archived", CFG_ENABLED, batch.getPatrolRunId());
            return;
        }

        DmGovSchemaArchiveRunMapper runMapper = archiveDal.runMapper();
        DmGovSchemaArchiveItemMapper itemMapper = archiveDal.itemMapper();

        DmGovSchemaArchiveRunDO run = new DmGovSchemaArchiveRunDO();
        run.setPatrolRunId(batch.getPatrolRunId());
        run.setSnapshotDate(new Date());
        run.setTriggerType(batch.getTriggerType() == null ? "MANUAL" : batch.getTriggerType());
        run.setStatus(STATUS_RUNNING);
        run.setPairsTotal(batch.getPairsTotal());
        run.setPairsDone(0);
        run.setTablesArchived(0);
        try {
            runMapper.insertRun(run);
        } catch (DuplicateKeyException e) {
            // uk_archive_run_patrol: this patrol run already has an archive batch.
            log.info("[SchemaArchive] patrol run {} already archived, skipping", batch.getPatrolRunId());
            return;
        }

        int archived = 0;
        int failed = 0;
        List<String> notes = new ArrayList<>(batch.getNotes());
        try {
            for (SchemaArchiveBatch.PairTables pair : batch.getPairs()) {
                List<DmGovSchemaArchiveItemDO> rows = new ArrayList<>(pair.getTables().size());
                for (SchemaArchiveBatch.TableStructure table : pair.getTables()) {
                    DmGovSchemaArchiveItemDO row = buildItem(run.getId(), pair, table);
                    if (CAPTURE_CAPTURED.equals(row.getCaptureStatus())) {
                        archived++;
                    } else {
                        failed++;
                    }
                    rows.add(row);
                }
                insertChunks(itemMapper, rows);
            }
            if (failed > 0) {
                notes.add(failed + " table structure(s) could not be read");
            }
            String status = resolveStatus(batch.getPatrolStatus(), archived, failed);
            runMapper.updateStatus(run.getId(), status, batch.getPairs().size(), archived, joinNotes(notes));
            log.info("[SchemaArchive] patrol run {} archived as batch {}: status={}, pairs={}, tables={}, failed={}",
                batch.getPatrolRunId(), run.getId(), status, batch.getPairs().size(), archived, failed);
        } catch (Exception e) {
            log.error("[SchemaArchive] Failed to archive patrol run {}", batch.getPatrolRunId(), e);
            try {
                runMapper.updateStatus(run.getId(), STATUS_FAILED, batch.getPairs().size(), archived, truncate(e.getMessage(), 1000));
            } catch (Exception ex) {
                log.error("[SchemaArchive] Failed to mark batch {} as FAILED", run.getId(), ex);
            }
        }
    }

    private DmGovSchemaArchiveItemDO buildItem(long archiveRunId, SchemaArchiveBatch.PairTables pair,
                                               SchemaArchiveBatch.TableStructure table) {
        DmGovSchemaArchiveItemDO row = new DmGovSchemaArchiveItemDO();
        row.setArchiveRunId(archiveRunId);
        row.setSnapshotDate(new Date());
        row.setPairId(pair.getPairId());
        row.setProdDsId(pair.getProdDsId());
        row.setProdDbName(pair.getProdDbName());
        row.setTableName(table.getTableName());
        if (table.getTable() == null) {
            row.setCaptureStatus(CAPTURE_FAILED);
            row.setCaptureError(truncate(table.getError() == null ? "structure not fetched" : table.getError(), 500));
            return row;
        }
        // One unreadable structure must never abort the whole batch: the row turns
        // into an explicit FAILED entry and the remaining tables still archive.
        try {
            row.setStructureJson(SchemaFingerprintUtils.canonicalJson(table.getTable(), pair.isMysqlFamily()));
            row.setFingerprint(SchemaFingerprintUtils.fingerprint(table.getTable(), pair.isMysqlFamily()));
            row.setDdlSql(buildDdl(table.getTable(), pair.isMysqlFamily(), pair.getProdSchemaName()));
            row.setCaptureStatus(CAPTURE_CAPTURED);
        } catch (Exception e) {
            row.setCaptureStatus(CAPTURE_FAILED);
            row.setCaptureError(truncate("structure serialization failed: " + e.getMessage(), 500));
        }
        return row;
    }

    /**
     * DDL is best-effort: MySQL-family renders through the MySQL builder, PostgreSQL-family
     * through the PG builder; anything else archives the JSON without a CREATE text. A
     * builder failure never fails the row.
     */
    private static String buildDdl(RdbTable table, boolean mysqlFamily, String prodSchemaName) {
        try {
            return mysqlFamily ? SchemaAlignSqlBuilder.buildOnlyProd(table)
                : SchemaAlignSqlBuilderPg.buildOnlyProd(prodSchemaName, table, null);
        } catch (Exception e) {
            log.warn("[SchemaArchive] Failed to build DDL for table {}: {}", table.getName(), e.getMessage());
            return null;
        }
    }

    private static void insertChunks(DmGovSchemaArchiveItemMapper itemMapper, List<DmGovSchemaArchiveItemDO> rows) {
        for (int from = 0; from < rows.size(); from += INSERT_CHUNK) {
            int to = Math.min(from + INSERT_CHUNK, rows.size());
            itemMapper.batchInsert(rows.subList(from, to));
        }
    }

    private static String resolveStatus(String patrolStatus, int archived, int failed) {
        if (STATUS_CANCELLED.equals(patrolStatus)) {
            return STATUS_CANCELLED;
        }
        if (STATUS_FAILED.equals(patrolStatus)) {
            return STATUS_FAILED;
        }
        if (STATUS_PARTIAL.equals(patrolStatus) || failed > 0) {
            return STATUS_PARTIAL;
        }
        return STATUS_DONE;
    }

    private static String joinNotes(List<String> notes) {
        if (notes.isEmpty()) {
            return null;
        }
        return truncate(String.join("\n", notes), 1000);
    }

    // ==================== queries ====================

    @Override
    public List<GovArchiveRunVO> listRuns(int page, int size) {
        IPage<DmGovSchemaArchiveRunDO> pageResult = archiveDal.runMapper().listRuns(new Page<>(page, size));
        List<GovArchiveRunVO> result = new ArrayList<>();
        for (DmGovSchemaArchiveRunDO run : pageResult.getRecords()) {
            result.add(toRunVO(run));
        }
        return result;
    }

    @Override
    public GovArchiveRunDetailVO runDetail(long archiveRunId, int page, int size, Long pairId) {
        DmGovSchemaArchiveRunDO run = archiveDal.runMapper().queryById(archiveRunId);
        if (run == null) {
            return null;
        }
        GovArchiveRunDetailVO detail = new GovArchiveRunDetailVO();
        detail.setRun(toRunVO(run));
        detail.setPairs(toPairVOs(archiveDal.itemMapper().queryPairsByRunId(archiveRunId)));

        List<DmGovSchemaArchiveItemDO> rows = archiveDal.itemMapper()
            .queryByRunIdPage(archiveRunId, pairId, (page - 1) * size, size);
        List<GovArchiveTableVO> items = new ArrayList<>(rows.size());
        for (DmGovSchemaArchiveItemDO row : rows) {
            items.add(toTableVO(row));
        }
        detail.setItems(items);
        detail.setTotal(archiveDal.itemMapper().countByRunId(archiveRunId, pairId));
        return detail;
    }

    @Override
    public GovArchiveTableDetailVO tableDetail(long itemId) {
        DmGovSchemaArchiveItemDO row = archiveDal.itemMapper().queryDetailById(itemId);
        if (row == null) {
            return null;
        }
        GovArchiveTableDetailVO vo = new GovArchiveTableDetailVO();
        vo.setId(row.getId());
        vo.setArchiveRunId(row.getArchiveRunId());
        vo.setPairId(row.getPairId());
        vo.setProdDsId(row.getProdDsId());
        vo.setProdDbName(row.getProdDbName());
        vo.setTableName(row.getTableName());
        vo.setCaptureStatus(row.getCaptureStatus());
        vo.setCaptureError(row.getCaptureError());
        vo.setFingerprint(row.getFingerprint());
        vo.setDdlSql(row.getDdlSql());
        vo.setStructureJson(row.getStructureJson());
        return vo;
    }

    private static GovArchiveRunVO toRunVO(DmGovSchemaArchiveRunDO run) {
        GovArchiveRunVO vo = new GovArchiveRunVO();
        vo.setId(run.getId());
        vo.setGmtCreate(run.getGmtCreate());
        vo.setPatrolRunId(run.getPatrolRunId());
        vo.setSnapshotDate(run.getSnapshotDate());
        vo.setTriggerType(run.getTriggerType());
        vo.setStatus(run.getStatus());
        vo.setPairsTotal(run.getPairsTotal());
        vo.setPairsDone(run.getPairsDone());
        vo.setTablesArchived(run.getTablesArchived());
        vo.setError(run.getError());
        return vo;
    }

    private static GovArchiveTableVO toTableVO(DmGovSchemaArchiveItemDO row) {
        GovArchiveTableVO vo = new GovArchiveTableVO();
        vo.setId(row.getId());
        vo.setPairId(row.getPairId());
        vo.setProdDbName(row.getProdDbName());
        vo.setTableName(row.getTableName());
        vo.setCaptureStatus(row.getCaptureStatus());
        vo.setCaptureError(row.getCaptureError());
        vo.setFingerprint(row.getFingerprint());
        return vo;
    }

    private static List<GovArchivePairVO> toPairVOs(List<DmGovSchemaArchiveItemDO> rows) {
        List<GovArchivePairVO> result = new ArrayList<>();
        for (DmGovSchemaArchiveItemDO row : rows) {
            GovArchivePairVO vo = new GovArchivePairVO();
            vo.setPairId(row.getPairId());
            vo.setProdDbName(row.getProdDbName());
            result.add(vo);
        }
        return result;
    }

    private <T> T fetchConfig(String key, Class<T> type, T defaultValue) {
        try {
            return systemDal.fetchSystemConf(key, type, defaultValue);
        } catch (Exception e) {
            log.warn("[SchemaArchive] Failed to read config {}: {}", key, e.getMessage());
            return defaultValue;
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
