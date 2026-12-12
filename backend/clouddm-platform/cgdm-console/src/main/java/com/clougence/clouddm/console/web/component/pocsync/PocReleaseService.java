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

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.component.governance.impl.GovStmtSplitServiceImpl;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitTargetDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.utils.StringUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Project-group POC release execution.
 * <p>
 * The ticket is a capture container; execution walks its statements in capture order and, for
 * each split statement unit, applies it to every enabled POC target bound to the statement's
 * production datasource + database. SUCCESS is recorded per (unit, target), so a stopped run
 * resumes exactly where it failed instead of replaying applied DDL.
 */
@Slf4j
@Service
public class PocReleaseService {

    @Resource
    private PocSyncDal          pocSyncDal;
    @Resource
    private DataSourceDal       dsDal;
    @Resource
    private DmDsConfigService   dsConfigService;
    @Resource
    private QueryAnalysisService analysisService;
    @Resource
    private PocSyncSqlExecutor  sqlExecutor;
    @Resource
    private PocSyncAuth         pocSyncAuth;
    @Resource
    private PocNotifyService    notifyService;

    private ExecutorService                       executor     = Executors.newFixedThreadPool(2,
        ThreadUtils.daemonThreadFactory(PocReleaseService.class.getClassLoader(), "PocRelease-%s"));
    /** Serializes the running walk and the single-statement retry of one ticket in this process. */
    private final ConcurrentHashMap<Long, Object> releaseLocks = new ConcurrentHashMap<>();

    /** Run outcome of one captured statement; {@code STOPPED} means a pause / external stop. */
    private enum StmtRun {
        SUCCESS, FAILED, STOPPED
    }

    @PreDestroy
    public void stop() {
        this.executor.shutdownNow();
    }

    // ==================== queries ====================

    /**
     * @param releaseId   only this release when set (single-release status polling); null returns
     *                    all releases matching the other filters.
     * @param statusScope OPEN (in-flight: collecting / ready / executing / paused / partial) or
     *                    CLOSED (done / cancelled); null returns both.
     */
    public List<DmPocReleaseDO> listReleases(String puid, Long releaseId, Long projectGroupId, String statusScope, int limit) {
        LambdaQueryWrapper<DmPocReleaseDO> q = Wrappers.lambdaQuery(DmPocReleaseDO.class)
            .eq(DmPocReleaseDO::getPrimaryUid, puid)
            .eq(releaseId != null, DmPocReleaseDO::getId, releaseId)
            .eq(projectGroupId != null, DmPocReleaseDO::getProjectGroupId, projectGroupId);
        if (PocSyncDef.RELEASE_SCOPE_OPEN.equalsIgnoreCase(statusScope)) {
            q.in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_COLLECTING, PocSyncDef.RELEASE_READY,
                PocSyncDef.RELEASE_EXECUTING, PocSyncDef.RELEASE_PAUSED, PocSyncDef.RELEASE_PARTIAL));
        } else if (PocSyncDef.RELEASE_SCOPE_CLOSED.equalsIgnoreCase(statusScope)) {
            q.in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_DONE, PocSyncDef.RELEASE_CANCELLED));
        }
        q.orderByDesc(DmPocReleaseDO::getId).last("LIMIT " + safeLimit(limit));
        return this.pocSyncDal.releaseMapper().selectList(q);
    }

    public DmPocReleaseDO getRelease(String puid, long releaseId) {
        DmPocReleaseDO row = this.pocSyncDal.releaseMapper().selectById(releaseId);
        if (row == null || !StringUtils.equals(row.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC release not found: " + releaseId);
        }
        return row;
    }

    public List<DmPocReleaseStmtDO> listStmts(String puid, long releaseId, int limit) {
        getRelease(puid, releaseId);
        return this.pocSyncDal.releaseStmtMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                .eq(DmPocReleaseStmtDO::getPocReleaseId, releaseId)
                .orderByAsc(DmPocReleaseStmtDO::getId)
                .last("LIMIT " + safeLimit(limit)));
    }

    public List<DmPocReleaseUnitDO> listUnits(String puid, long releaseStmtId, int limit) {
        DmPocReleaseStmtDO stmt = this.pocSyncDal.releaseStmtMapper().selectById(releaseStmtId);
        if (stmt == null || !StringUtils.equals(stmt.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC release statement not found: " + releaseStmtId);
        }
        return this.pocSyncDal.releaseUnitMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, releaseStmtId)
                .ne(DmPocReleaseUnitDO::getStatus, PocSyncDef.UNIT_DELETED)
                .orderByAsc(DmPocReleaseUnitDO::getStmtIndex)
                .last("LIMIT " + safeLimit(limit)));
    }

    public List<DmPocReleaseUnitTargetDO> listTargets(String puid, long unitId, int limit) {
        DmPocReleaseUnitDO unit = this.pocSyncDal.releaseUnitMapper().selectById(unitId);
        if (unit == null) {
            throw new ErrorMessageException("POC release unit not found: " + unitId);
        }
        DmPocReleaseStmtDO stmt = this.pocSyncDal.releaseStmtMapper().selectById(unit.getPocReleaseStmtId());
        if (stmt == null || !StringUtils.equals(stmt.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC release unit not found: " + unitId);
        }
        return this.pocSyncDal.unitTargetMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class)
                .eq(DmPocReleaseUnitTargetDO::getUnitId, unitId)
                .orderByAsc(DmPocReleaseUnitTargetDO::getId)
                .last("LIMIT " + safeLimit(limit)));
    }

    // ==================== execution ====================

    /**
     * Admin-only trigger. Either an explicit ticket id or the open ticket of a project group.
     * The run is asynchronous; the returned id can be polled through {@link #getRelease}.
     */
    public long execute(String puid, String uid, Long releaseId, Long projectGroupId) {
        this.pocSyncAuth.requireAdmin(uid);
        if (releaseId != null) {
            DmPocReleaseDO release = getRelease(puid, releaseId);
            if (PocSyncDef.RELEASE_DONE.equals(release.getStatus())) {
                throw new ErrorMessageException("POC release is already DONE: " + release.getReleaseNo());
            }
            if (PocSyncDef.RELEASE_CANCELLED.equals(release.getStatus())) {
                throw new ErrorMessageException("POC release is cancelled: " + release.getReleaseNo());
            }
            if (!claimForExecution(release)) {
                throw new ErrorMessageException("POC release is already executing: " + release.getReleaseNo());
            }
            this.executor.submit(() -> runRelease(release.getId()));
            return release.getId();
        }
        if (projectGroupId == null) {
            throw new ErrorMessageException("releaseId or projectGroupId is required");
        }
        // A service release covers every unfinished ticket of the group, oldest first: pending
        // collection, a resumed partial run and a revision refreshed into an older ticket all ship
        // together instead of leaving the older ticket stuck.
        List<DmPocReleaseDO> tickets = findUnfinishedByGroup(puid, projectGroupId);
        if (tickets.isEmpty()) {
            throw new ErrorMessageException("No unfinished POC release for project group " + projectGroupId);
        }
        List<Long> claimed = new ArrayList<>();
        for (DmPocReleaseDO ticket : tickets) {
            if (claimForExecution(ticket)) {
                claimed.add(ticket.getId());
            }
        }
        if (claimed.isEmpty()) {
            throw new ErrorMessageException("POC release is already executing: " + tickets.get(0).getReleaseNo());
        }
        this.executor.submit(() -> claimed.forEach(this::runRelease));
        return claimed.get(0);
    }

    /** CAS the ticket into EXECUTING and release the group's open-ticket marker. */
    private boolean claimForExecution(DmPocReleaseDO release) {
        int updated = this.pocSyncDal.releaseMapper().update(null,
            Wrappers.<DmPocReleaseDO>lambdaUpdate()
                .set(DmPocReleaseDO::getStatus, PocSyncDef.RELEASE_EXECUTING)
                .set(DmPocReleaseDO::getActiveKey, null)
                .set(DmPocReleaseDO::getStartedAt, new Date())
                .set(DmPocReleaseDO::getError, null)
                .eq(DmPocReleaseDO::getId, release.getId())
                .in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_COLLECTING,
                    PocSyncDef.RELEASE_READY, PocSyncDef.RELEASE_PAUSED, PocSyncDef.RELEASE_PARTIAL)));
        return updated == 1;
    }

    /**
     * Unfinished tickets of the group, oldest first. COLLECTING is the normal case; READY /
     * PARTIAL are also resumable (e.g. a failed run, or a revision refreshed in place). A PAUSED
     * ticket is intentionally held: only an explicit releaseId start (or a unit correction)
     * resumes it.
     */
    private List<DmPocReleaseDO> findUnfinishedByGroup(String puid, Long projectGroupId) {
        return this.pocSyncDal.releaseMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseDO.class)
                .eq(DmPocReleaseDO::getPrimaryUid, puid)
                .eq(DmPocReleaseDO::getProjectGroupId, projectGroupId)
                .in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_COLLECTING,
                    PocSyncDef.RELEASE_READY, PocSyncDef.RELEASE_PARTIAL))
                .orderByAsc(DmPocReleaseDO::getId)
                .last("LIMIT 20"));
    }

    /**
     * Retries one captured statement. The ticket is locked (EXECUTING) for the duration so a
     * ticket run and a statement retry can never write the same ledger rows concurrently.
     */
    public long executeStmt(String puid, String uid, long releaseStmtId) {
        this.pocSyncAuth.requireAdmin(uid);
        DmPocReleaseStmtDO stmt = getStmt(puid, releaseStmtId);
        if (PocSyncDef.STMT_SUCCESS.equals(stmt.getStatus())) {
            throw new ErrorMessageException("POC statement already succeeded: " + releaseStmtId);
        }
        DmPocReleaseDO release = getRelease(puid, stmt.getPocReleaseId());
        if (PocSyncDef.RELEASE_EXECUTING.equals(release.getStatus())) {
            throw new ErrorMessageException("POC release is already executing: " + release.getReleaseNo());
        }
        if (PocSyncDef.RELEASE_CANCELLED.equals(release.getStatus())) {
            throw new ErrorMessageException("POC release is cancelled: " + release.getReleaseNo());
        }
        int updated = this.pocSyncDal.releaseMapper().update(null,
            Wrappers.<DmPocReleaseDO>lambdaUpdate()
                .set(DmPocReleaseDO::getStatus, PocSyncDef.RELEASE_EXECUTING)
                .set(DmPocReleaseDO::getActiveKey, null)
                .set(DmPocReleaseDO::getStartedAt, new Date())
                .set(DmPocReleaseDO::getError, null)
                .eq(DmPocReleaseDO::getId, release.getId())
                .in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_COLLECTING, PocSyncDef.RELEASE_READY,
                    PocSyncDef.RELEASE_PAUSED, PocSyncDef.RELEASE_PARTIAL, PocSyncDef.RELEASE_DONE)));
        if (updated != 1) {
            throw new ErrorMessageException("POC release is already executing: " + release.getReleaseNo());
        }
        resetStmt(stmt);
        this.executor.submit(() -> runSingleStmt(release.getId(), stmt.getId()));
        return stmt.getId();
    }

    /**
     * Marks a statement as manually applied / ignored. The operator takes responsibility for the
     * POC state; the statement is never executed again and stops blocking the ticket.
     */
    public void skipStmt(String puid, String uid, long releaseStmtId, String status, String remark) {
        this.pocSyncAuth.requireAdmin(uid);
        if (!PocSyncDef.STMT_APPLIED.equals(status) && !PocSyncDef.STMT_IGNORED.equals(status)) {
            throw new ErrorMessageException("Unsupported POC statement status: " + status);
        }
        DmPocReleaseStmtDO stmt = getStmt(puid, releaseStmtId);
        if (PocSyncDef.STMT_SUCCESS.equals(stmt.getStatus())) {
            throw new ErrorMessageException("POC statement already succeeded: " + releaseStmtId);
        }
        DmPocReleaseDO release = getRelease(puid, stmt.getPocReleaseId());
        if (PocSyncDef.RELEASE_EXECUTING.equals(release.getStatus())) {
            throw new ErrorMessageException("POC release is already executing: " + release.getReleaseNo());
        }
        if (PocSyncDef.RELEASE_CANCELLED.equals(release.getStatus())) {
            throw new ErrorMessageException("POC release is cancelled: " + release.getReleaseNo());
        }
        this.pocSyncDal.releaseStmtMapper().update(null,
            Wrappers.<DmPocReleaseStmtDO>lambdaUpdate()
                .set(DmPocReleaseStmtDO::getStatus, status)
                .set(DmPocReleaseStmtDO::getError, null)
                .set(DmPocReleaseStmtDO::getRemark, truncate(remark, 500))
                .set(DmPocReleaseStmtDO::getOperatedBy, uid)
                .eq(DmPocReleaseStmtDO::getId, stmt.getId()));
        log.info("[PocSync] POC statement {} marked {} by {}", stmt.getId(), status, uid);
        if (PocSyncDef.RELEASE_PARTIAL.equals(release.getStatus()) || PocSyncDef.RELEASE_DONE.equals(release.getStatus())) {
            finishFromStmts(release);
        }
    }

    private DmPocReleaseStmtDO getStmt(String puid, long releaseStmtId) {
        DmPocReleaseStmtDO stmt = this.pocSyncDal.releaseStmtMapper().selectById(releaseStmtId);
        if (stmt == null || !StringUtils.equals(stmt.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC release statement not found: " + releaseStmtId);
        }
        return stmt;
    }

    /**
     * Admin pause: the running walk stops at the next statement / unit boundary and keeps its
     * ledgers, so starting the ticket again resumes exactly where it stopped.
     */
    public void pause(String puid, String uid, long releaseId) {
        this.pocSyncAuth.requireAdmin(uid);
        DmPocReleaseDO release = getRelease(puid, releaseId);
        int updated = this.pocSyncDal.releaseMapper().update(null,
            Wrappers.<DmPocReleaseDO>lambdaUpdate()
                .set(DmPocReleaseDO::getStatus, PocSyncDef.RELEASE_PAUSED)
                .eq(DmPocReleaseDO::getId, release.getId())
                .eq(DmPocReleaseDO::getStatus, PocSyncDef.RELEASE_EXECUTING));
        if (updated != 1) {
            throw new ErrorMessageException("POC release is not executing: " + release.getReleaseNo());
        }
        log.info("[PocSync] POC release {} paused by {}", release.getReleaseNo(), uid);
    }

    /**
     * Admin correction of one split unit. Only a pending / failed unit may be rewritten and the
     * replacement must be a single DDL statement. A correction on a stopped ticket continues it.
     */
    public void updateUnit(String puid, String uid, long unitId, String sqlText) {
        this.pocSyncAuth.requireAdmin(uid);
        if (StringUtils.isBlank(sqlText)) {
            throw new ErrorMessageException("Replacement SQL is required");
        }
        DmPocReleaseUnitDO unit = this.pocSyncDal.releaseUnitMapper().selectById(unitId);
        if (unit == null) {
            throw new ErrorMessageException("POC release unit not found: " + unitId);
        }
        DmPocReleaseStmtDO stmt = getStmt(puid, unit.getPocReleaseStmtId());
        DmPocReleaseDO release = getRelease(puid, stmt.getPocReleaseId());
        guardUnitChange(release, unit, "modified");

        String sql = sqlText.trim();
        List<SplitScript> scripts = splitStatements(stmt.getProdDsId(), sql);
        if (scripts.size() != 1) {
            throw new ErrorMessageException("A POC execution unit must be a single statement");
        }
        Set<SplitQueryType> types = scripts.get(0).getType();
        boolean ddl = types != null && types.stream().anyMatch(GovStmtSplitServiceImpl::isDdlType);
        boolean dml = types != null && types.stream().anyMatch(GovStmtSplitServiceImpl::isDmlType);
        if (!ddl || dml) {
            throw new ErrorMessageException("A POC execution unit must be a DDL statement");
        }

        this.pocSyncDal.releaseUnitMapper().update(null,
            Wrappers.<DmPocReleaseUnitDO>lambdaUpdate()
                .set(DmPocReleaseUnitDO::getSqlText, sql)
                .set(DmPocReleaseUnitDO::getSqlHash, GovSqlHashUtils.hash(sql))
                .set(DmPocReleaseUnitDO::getDdl, true)
                .set(DmPocReleaseUnitDO::getSkipReason, null)
                .set(DmPocReleaseUnitDO::getStatus, PocSyncDef.UNIT_PENDING)
                .set(DmPocReleaseUnitDO::getError, null)
                .set(DmPocReleaseUnitDO::getExecutedAt, null)
                .eq(DmPocReleaseUnitDO::getId, unit.getId()));
        log.info("[PocSync] POC unit {} (stmt {}, index {}) modified by {}",
            unit.getId(), stmt.getId(), unit.getStmtIndex(), uid);
        continueAfterUnitChange(release);
    }

    /**
     * Admin deletion of one split unit. The row stays as a {@code DELETED} tombstone so the next
     * split by statement index never revives it; its target ledger is dropped.
     */
    public void deleteUnit(String puid, String uid, long unitId) {
        this.pocSyncAuth.requireAdmin(uid);
        DmPocReleaseUnitDO unit = this.pocSyncDal.releaseUnitMapper().selectById(unitId);
        if (unit == null) {
            throw new ErrorMessageException("POC release unit not found: " + unitId);
        }
        DmPocReleaseStmtDO stmt = getStmt(puid, unit.getPocReleaseStmtId());
        DmPocReleaseDO release = getRelease(puid, stmt.getPocReleaseId());
        guardUnitChange(release, unit, "deleted");

        this.pocSyncDal.unitTargetMapper().delete(
            Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class).eq(DmPocReleaseUnitTargetDO::getUnitId, unit.getId()));
        this.pocSyncDal.releaseUnitMapper().update(null,
            Wrappers.<DmPocReleaseUnitDO>lambdaUpdate()
                .set(DmPocReleaseUnitDO::getStatus, PocSyncDef.UNIT_DELETED)
                .set(DmPocReleaseUnitDO::getError, null)
                .set(DmPocReleaseUnitDO::getExecutedAt, null)
                .eq(DmPocReleaseUnitDO::getId, unit.getId()));
        log.info("[PocSync] POC unit {} (stmt {}, index {}) deleted by {}",
            unit.getId(), stmt.getId(), unit.getStmtIndex(), uid);
        continueAfterUnitChange(release);
    }

    private void guardUnitChange(DmPocReleaseDO release, DmPocReleaseUnitDO unit, String action) {
        if (PocSyncDef.RELEASE_EXECUTING.equals(release.getStatus())) {
            throw new ErrorMessageException(
                "Pause the POC release before " + action + " an execution unit: " + release.getReleaseNo());
        }
        if (PocSyncDef.RELEASE_DONE.equals(release.getStatus()) || PocSyncDef.RELEASE_CANCELLED.equals(release.getStatus())) {
            throw new ErrorMessageException("POC release is already finished: " + release.getReleaseNo());
        }
        if (!PocSyncDef.UNIT_PENDING.equals(unit.getStatus()) && !PocSyncDef.UNIT_FAILED.equals(unit.getStatus())) {
            throw new ErrorMessageException("Only pending or failed execution units can be " + action);
        }
    }

    /** A correction on a stopped ticket continues it from the failed statement. */
    private void continueAfterUnitChange(DmPocReleaseDO release) {
        if (!PocSyncDef.RELEASE_PARTIAL.equals(release.getStatus())
            && !PocSyncDef.RELEASE_PAUSED.equals(release.getStatus())) {
            return;
        }
        if (!claimForExecution(release)) {
            return;
        }
        this.executor.submit(() -> runRelease(release.getId()));
    }

    /** Resets the statement and its failed units / targets so the retry re-executes them. */
    private void resetStmt(DmPocReleaseStmtDO stmt) {
        this.pocSyncDal.releaseStmtMapper().update(null,
            Wrappers.<DmPocReleaseStmtDO>lambdaUpdate()
                .set(DmPocReleaseStmtDO::getStatus, PocSyncDef.STMT_PENDING)
                .set(DmPocReleaseStmtDO::getError, null)
                .set(DmPocReleaseStmtDO::getRemark, null)
                .set(DmPocReleaseStmtDO::getOperatedBy, null)
                .set(DmPocReleaseStmtDO::getExecutedAt, null)
                .eq(DmPocReleaseStmtDO::getId, stmt.getId()));
        this.pocSyncDal.releaseUnitMapper().update(null,
            Wrappers.<DmPocReleaseUnitDO>lambdaUpdate()
                .set(DmPocReleaseUnitDO::getStatus, PocSyncDef.UNIT_PENDING)
                .set(DmPocReleaseUnitDO::getError, null)
                .set(DmPocReleaseUnitDO::getExecutedAt, null)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, stmt.getId())
                .eq(DmPocReleaseUnitDO::getStatus, PocSyncDef.UNIT_FAILED));
        List<DmPocReleaseUnitDO> units = this.pocSyncDal.releaseUnitMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, stmt.getId()));
        for (DmPocReleaseUnitDO unit : units) {
            this.pocSyncDal.unitTargetMapper().update(null,
                Wrappers.<DmPocReleaseUnitTargetDO>lambdaUpdate()
                    .set(DmPocReleaseUnitTargetDO::getStatus, PocSyncDef.UNIT_PENDING)
                    .set(DmPocReleaseUnitTargetDO::getError, null)
                    .set(DmPocReleaseUnitTargetDO::getExecutedAt, null)
                    .eq(DmPocReleaseUnitTargetDO::getUnitId, unit.getId())
                    .eq(DmPocReleaseUnitTargetDO::getStatus, PocSyncDef.UNIT_FAILED));
        }
    }

    void runSingleStmt(long releaseId, long stmtId) {
        withReleaseLock(releaseId, () -> doRunSingleStmt(releaseId, stmtId));
    }

    private void doRunSingleStmt(long releaseId, long stmtId) {
        DmPocReleaseDO release = this.pocSyncDal.releaseMapper().selectById(releaseId);
        if (release == null) {
            return;
        }
        try {
            DmPocReleaseStmtDO stmt = this.pocSyncDal.releaseStmtMapper().selectById(stmtId);
            if (stmt != null) {
                StmtRun result = runStmt(release, stmt);
                if (result == StmtRun.STOPPED) {
                    return;
                }
                if (result == StmtRun.SUCCESS) {
                    markStmt(stmt, PocSyncDef.STMT_SUCCESS, null);
                }
            }
            finishFromStmts(release);
        } catch (Throwable e) {
            log.error("[PocSync] POC statement {} retry failed", stmtId, e);
            finish(release, PocSyncDef.RELEASE_PARTIAL, truncate(e.getMessage(), 1000));
        }
    }

    /** DONE when every statement is terminal (success / manually applied / ignored). */
    private void finishFromStmts(DmPocReleaseDO release) {
        List<DmPocReleaseStmtDO> stmts = this.pocSyncDal.releaseStmtMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                .eq(DmPocReleaseStmtDO::getPocReleaseId, release.getId()));
        for (DmPocReleaseStmtDO stmt : stmts) {
            if (!PocSyncDef.isStmtTerminal(stmt.getStatus())) {
                finish(release, PocSyncDef.RELEASE_PARTIAL, stmt.getError());
                return;
            }
        }
        finish(release, PocSyncDef.RELEASE_DONE, null);
    }

    void runRelease(long releaseId) {
        withReleaseLock(releaseId, () -> doRunRelease(releaseId));
    }

    private void doRunRelease(long releaseId) {
        DmPocReleaseDO release = this.pocSyncDal.releaseMapper().selectById(releaseId);
        if (release == null || !PocSyncDef.RELEASE_EXECUTING.equals(release.getStatus())) {
            return;
        }
        try {
            List<DmPocReleaseStmtDO> stmts = this.pocSyncDal.releaseStmtMapper().selectList(
                Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                    .eq(DmPocReleaseStmtDO::getPocReleaseId, releaseId)
                    .orderByAsc(DmPocReleaseStmtDO::getId));
            // Split the whole ticket up front: the unit plan is what the admin inspects and
            // corrects, and it must exist before the first statement executes. A split failure is
            // recorded now and stops the walk when its statement is reached.
            for (DmPocReleaseStmtDO stmt : stmts) {
                if (!isOperatorTerminal(stmt)) {
                    ensureUnits(stmt);
                }
            }
            for (DmPocReleaseStmtDO stmt : stmts) {
                if (!isExecuting(releaseId)) {
                    return; // paused / stopped by an admin between statements
                }
                // Manually applied / ignored statements are terminal by operator decision.
                if (isOperatorTerminal(stmt)) {
                    continue;
                }
                // A SUCCESS statement is walked again as well: target-level ledgers make this
                // idempotent and let a newly bound POC target catch up on the next run.
                StmtRun result = runStmt(release, stmt);
                if (result == StmtRun.STOPPED) {
                    return;
                }
                if (result == StmtRun.FAILED) {
                    finish(release, PocSyncDef.RELEASE_PARTIAL, stmt.getError());
                    return;
                }
                markStmt(stmt, PocSyncDef.STMT_SUCCESS, null);
            }
            if (!isExecuting(releaseId)) {
                return;
            }
            finish(release, PocSyncDef.RELEASE_DONE, null);
        } catch (Throwable e) {
            log.error("[PocSync] POC release {} failed", releaseId, e);
            finish(release, PocSyncDef.RELEASE_PARTIAL, truncate(e.getMessage(), 1000));
        }
    }

    private static boolean isOperatorTerminal(DmPocReleaseStmtDO stmt) {
        return PocSyncDef.STMT_APPLIED.equals(stmt.getStatus()) || PocSyncDef.STMT_IGNORED.equals(stmt.getStatus());
    }

    private boolean isExecuting(long releaseId) {
        DmPocReleaseDO current = this.pocSyncDal.releaseMapper().selectById(releaseId);
        return current != null && PocSyncDef.RELEASE_EXECUTING.equals(current.getStatus());
    }

    /**
     * One executor per ticket inside this process: a stage that was paused and immediately resumed
     * (admin unit correction) waits for the old walk to unwind instead of overlapping its writes.
     */
    private void withReleaseLock(long releaseId, Runnable task) {
        Object lock = this.releaseLocks.computeIfAbsent(releaseId, key -> new Object());
        synchronized (lock) {
            task.run();
        }
    }

    private StmtRun runStmt(DmPocReleaseDO release, DmPocReleaseStmtDO stmt) {
        List<DmPocReleaseUnitDO> units = ensureUnits(stmt);
        if (units == null) {
            return StmtRun.FAILED; // split failed; stmt already marked FAILED
        }
        for (DmPocReleaseUnitDO unit : units) {
            if (!isExecuting(release.getId())) {
                return StmtRun.STOPPED;
            }
            if (PocSyncDef.UNIT_DELETED.equals(unit.getStatus())) {
                continue;
            }
            if (Boolean.FALSE.equals(unit.getDdl())) {
                if (!PocSyncDef.UNIT_SKIPPED.equals(unit.getStatus())) {
                    markUnit(unit, PocSyncDef.UNIT_SKIPPED, null);
                }
                continue;
            }
            // Even a SUCCESS unit is walked again: a newly bound POC target has no target row
            // yet, while already-SUCCESS targets are skipped inside runUnit.
            if (!runUnit(release, stmt, unit)) {
                return StmtRun.FAILED;
            }
            markUnit(unit, PocSyncDef.UNIT_SUCCESS, null);
            stmt.setExecutedAt(new Date());
        }
        return StmtRun.SUCCESS;
    }

    private List<DmPocReleaseUnitDO> ensureUnits(DmPocReleaseStmtDO stmt) {
        List<DmPocReleaseUnitDO> existing = this.pocSyncDal.releaseUnitMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, stmt.getId())
                .orderByAsc(DmPocReleaseUnitDO::getStmtIndex));
        // A deleted unit is kept as a tombstone: only when the plan holds one does the statement
        // need to be split again, and the split must not revive the deleted index.
        boolean hasDeleted = existing.stream().anyMatch(unit -> PocSyncDef.UNIT_DELETED.equals(unit.getStatus()));
        if (!existing.isEmpty() && !hasDeleted) {
            return existing;
        }
        List<SplitScript> scripts;
        try {
            scripts = splitStatements(stmt.getProdDsId(), stmt.getSqlContent());
        } catch (Exception e) {
            markStmt(stmt, PocSyncDef.STMT_FAILED, e.getMessage());
            return null;
        }
        List<DmPocReleaseUnitDO> known = new ArrayList<>(existing);
        List<DmPocReleaseUnitDO> units = new ArrayList<>(scripts.size());
        for (SplitScript script : scripts) {
            int stmtIndex = (int) script.getIndex() + 1;
            DmPocReleaseUnitDO unit = null;
            for (DmPocReleaseUnitDO row : known) {
                if (Integer.valueOf(stmtIndex).equals(row.getStmtIndex())) {
                    unit = row;
                    break;
                }
            }
            if (unit == null) {
                unit = new DmPocReleaseUnitDO();
                unit.setPocReleaseStmtId(stmt.getId());
                unit.setStmtIndex(stmtIndex);
                unit.setSqlText(script.getScript());
                unit.setSqlHash(GovSqlHashUtils.hash(script.getScript()));
                classifyUnit(unit, script);
                this.pocSyncDal.releaseUnitMapper().insert(unit);
                known.add(unit);
            }
            if (!PocSyncDef.UNIT_DELETED.equals(unit.getStatus())) {
                units.add(unit);
            }
        }
        return units;
    }

    private List<SplitScript> splitStatements(long prodDsId, String sql) {
        try (StringReader reader = new StringReader(sql);
                Stream<SplitScript> stream = this.analysisService.analysisSplitStream(
                    this.dsConfigService.fetchDsConfigFromExists(prodDsId), reader, Collections.emptyList(), 1, 0)) {
            return stream.toList();
        } catch (Exception e) {
            throw new ErrorMessageException("Split failed: " + e.getMessage());
        }
    }

    /**
     * POC only replays pure DDL: DML is never replayed (data is maintained by developers) and a
     * mixed DDL/DML segment cannot be split apart safely, so both are recorded as skipped.
     */
    private static void classifyUnit(DmPocReleaseUnitDO unit, SplitScript script) {
        Set<SplitQueryType> types = script.getType();
        boolean hasDdl = types != null && types.stream().anyMatch(GovStmtSplitServiceImpl::isDdlType);
        boolean hasDml = types != null && types.stream().anyMatch(GovStmtSplitServiceImpl::isDmlType);
        if (hasDdl && !hasDml) {
            unit.setDdl(true);
            unit.setSkipReason(null);
            unit.setStatus(PocSyncDef.UNIT_PENDING);
            return;
        }
        unit.setDdl(false);
        unit.setStatus(PocSyncDef.UNIT_SKIPPED);
        if (hasDdl) {
            unit.setSkipReason(PocSyncDef.SKIP_MIXED);
        } else if (hasDml) {
            unit.setSkipReason(PocSyncDef.SKIP_DML);
        } else {
            unit.setSkipReason(PocSyncDef.SKIP_NOT_DDL);
        }
    }

    private boolean runUnit(DmPocReleaseDO release, DmPocReleaseStmtDO stmt, DmPocReleaseUnitDO unit) {
        List<DmPocSyncBindingDO> bindings = this.pocSyncDal.bindingMapper().selectList(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getPrimaryUid, stmt.getPrimaryUid())
                .eq(DmPocSyncBindingDO::getSourceDsId, stmt.getProdDsId())
                .eq(DmPocSyncBindingDO::getSourceDbName, stmt.getProdDbName())
                .eq(DmPocSyncBindingDO::getStatus, PocSyncDef.STATUS_ENABLED));
        if (bindings.isEmpty()) {
            return failUnit(release, stmt, unit,
                "No enabled POC target is bound to " + stmt.getProdDsId() + "/" + stmt.getProdDbName());
        }
        for (DmPocSyncBindingDO binding : bindings) {
            DmPocReleaseUnitTargetDO target = this.pocSyncDal.unitTargetMapper().selectOne(
                Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class)
                    .eq(DmPocReleaseUnitTargetDO::getUnitId, unit.getId())
                    .eq(DmPocReleaseUnitTargetDO::getBindingId, binding.getId()));
            if (target != null && PocSyncDef.UNIT_SUCCESS.equals(target.getStatus())) {
                continue;
            }
            DmDsDO targetDs = this.dsDal.dsMapper().queryByOwnerAndId(stmt.getPrimaryUid(), binding.getTargetDsId());
            if (targetDs == null) {
                return failUnit(release, stmt, unit, "POC target datasource not found: " + binding.getTargetDsId());
            }
            if (target == null) {
                target = new DmPocReleaseUnitTargetDO();
                target.setUnitId(unit.getId());
                target.setBindingId(binding.getId());
                target.setTargetDsId(binding.getTargetDsId());
                target.setTargetDbName(binding.getTargetDbName());
                target.setStatus(PocSyncDef.UNIT_PENDING);
                try {
                    this.pocSyncDal.unitTargetMapper().insert(target);
                } catch (Exception e) {
                    target = this.pocSyncDal.unitTargetMapper().selectOne(
                        Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class)
                            .eq(DmPocReleaseUnitTargetDO::getUnitId, unit.getId())
                            .eq(DmPocReleaseUnitTargetDO::getBindingId, binding.getId()));
                }
            }
            try {
                this.sqlExecutor.execute(stmt.getPrimaryUid(), targetDs, binding.getTargetDbName(), unit.getSqlText());
                target.setStatus(PocSyncDef.UNIT_SUCCESS);
                target.setError(null);
                target.setExecutedAt(new Date());
                this.pocSyncDal.unitTargetMapper().updateById(target);
            } catch (Exception e) {
                target.setStatus(PocSyncDef.UNIT_FAILED);
                target.setError(truncate(e.getMessage(), 2000));
                this.pocSyncDal.unitTargetMapper().updateById(target);
                return failUnit(release, stmt, unit, "Target " + binding.getTargetDbName() + " failed: " + e.getMessage());
            }
        }
        return true;
    }

    private boolean failUnit(DmPocReleaseDO release, DmPocReleaseStmtDO stmt, DmPocReleaseUnitDO unit, String error) {
        String msg = truncate(error, 2000);
        markUnit(unit, PocSyncDef.UNIT_FAILED, msg);
        markStmt(stmt, PocSyncDef.STMT_FAILED, msg);
        markReleaseError(release, msg);
        return false;
    }

    private void markReleaseError(DmPocReleaseDO release, String error) {
        this.pocSyncDal.releaseMapper().update(null,
            Wrappers.<DmPocReleaseDO>lambdaUpdate()
                .set(DmPocReleaseDO::getError, error)
                .eq(DmPocReleaseDO::getId, release.getId()));
    }

    private void markStmt(DmPocReleaseStmtDO stmt, String status, String error) {
        stmt.setStatus(status);
        stmt.setError(error);
        if (PocSyncDef.STMT_SUCCESS.equals(status)) {
            stmt.setExecutedAt(new Date());
        }
        this.pocSyncDal.releaseStmtMapper().updateById(stmt);
    }

    private void markUnit(DmPocReleaseUnitDO unit, String status, String error) {
        unit.setStatus(status);
        unit.setError(error);
        if (PocSyncDef.UNIT_SUCCESS.equals(status) || PocSyncDef.UNIT_SKIPPED.equals(status)) {
            unit.setExecutedAt(new Date());
        }
        this.pocSyncDal.releaseUnitMapper().updateById(unit);
    }

    private void finish(DmPocReleaseDO release, String status, String error) {
        DmPocReleaseDO current = this.pocSyncDal.releaseMapper().selectById(release.getId());
        if (current != null && PocSyncDef.RELEASE_PAUSED.equals(current.getStatus())) {
            // The admin paused the ticket while it was running; keep the pause for a later start.
            return;
        }
        this.pocSyncDal.releaseMapper().update(null,
            Wrappers.<DmPocReleaseDO>lambdaUpdate()
                .set(DmPocReleaseDO::getStatus, status)
                .set(DmPocReleaseDO::getFinishedAt, new Date())
                .set(error != null, DmPocReleaseDO::getError, truncate(error, 1000))
                .eq(DmPocReleaseDO::getId, release.getId()));
        if (PocSyncDef.RELEASE_PARTIAL.equals(status) && this.notifyService != null) {
            this.notifyService.releaseFailed(release.getPrimaryUid(), release, error);
        }
    }

    // ==================== helpers ====================

    private static int safeLimit(int limit) {
        if (limit <= 0) {
            return 50;
        }
        return Math.min(limit, 500);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}