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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitTargetDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Capture hook: after a production release statement reaches SUCCESS, append it to the open POC
 * ticket of that project group, creating the ticket when the group has none.
 * <p>
 * Deliberately side-effect-only and never throws: the hook runs inside the production release
 * completion transaction, so any POC failure must not affect the production release. Duplicates
 * are rejected by the unique key on {@code (release_stmt_id, revision)}, which makes repeated
 * completion callbacks / sweeps idempotent.
 */
@Slf4j
@Service
public class PocReleaseCaptureService {

    @Resource
    private PocSyncDal  pocSyncDal;
    @Resource
    private ApprovalDal approvalDal;

    /** Kill switch, refreshed by the scheduler from system config. */
    private volatile boolean enabled = true;

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Never throws. Called from the release chain-advance tail on statement success.
     */
    public void captureQuietly(DmProdReleaseDO release, DmProdReleaseStmtDO stmt) {
        try {
            doCapture(release, stmt);
        } catch (Throwable e) {
            log.warn("[PocSync] capture failed for release stmt {}: {}",
                stmt == null ? null : stmt.getId(), e.getMessage());
        }
    }

    private void doCapture(DmProdReleaseDO release, DmProdReleaseStmtDO stmt) {
        if (!enabled || release == null || stmt == null || stmt.getSourceTicketId() == null
            || StringUtils.isBlank(stmt.getSqlContent())) {
            return;
        }
        DmApprovalDO ticket = this.approvalDal.approvalMapper().queryById(stmt.getSourceTicketId());
        if (ticket == null) {
            return;
        }
        ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        if (mo == null || !PocSyncDef.TICKET_TYPE_PRE_DDL.equals(mo.getTicketType())) {
            return;
        }

        List<DmPocSyncBindingDO> bindings = this.pocSyncDal.bindingMapper().selectList(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getPrimaryUid, release.getPrimaryUid())
                .eq(DmPocSyncBindingDO::getSourceDsId, stmt.getProdDsId())
                .eq(DmPocSyncBindingDO::getSourceDbName, stmt.getProdDbName())
                .eq(DmPocSyncBindingDO::getStatus, PocSyncDef.STATUS_ENABLED));
        if (bindings.isEmpty()) {
            return;
        }

        Long projectGroupId = release.getProjectGroupId() != null ? release.getProjectGroupId() : release.getProjectId();
        String projectGroupName = StringUtils.isNotBlank(release.getProjectGroupName())
            ? release.getProjectGroupName() : release.getProjectName();
        if (projectGroupId == null) {
            log.warn("[PocSync] release {} has no project group; POC capture skipped", release.getId());
            return;
        }

        // Idempotence is per (release stmt, revision) content: a repeated completion callback with
        // the same SQL adds nothing; a revised SQL either refreshes the not-yet-applied row or
        // becomes the next revision collected into the group's open ticket.
        String sqlHash = StringUtils.isNotBlank(stmt.getHash())
            ? stmt.getHash() : GovSqlHashUtils.hash(stmt.getSqlContent());
        try {
            DmPocReleaseStmtDO latest = latestCaptured(stmt.getId());
            if (latest == null) {
                insertCaptured(release, stmt, 1, sqlHash, projectGroupId, projectGroupName);
            } else if (!StringUtils.equals(latest.getSqlHash(), sqlHash)) {
                if (isFrozen(latest)) {
                    int next = latest.getRevision() == null ? 2 : latest.getRevision() + 1;
                    insertCaptured(release, stmt, next, sqlHash, projectGroupId, projectGroupName);
                    log.info("[PocSync] release stmt {} revised while frozen (applied/executing); captured revision {}",
                        stmt.getId(), next);
                } else {
                    refreshCaptured(latest, stmt, sqlHash);
                    log.info("[PocSync] release stmt {} revised before POC execution; refreshed in place",
                        stmt.getId());
                }
            }
        } catch (Exception e) {
            // Duplicate key = a concurrent / repeated callback already captured it.
            log.debug("[PocSync] capture skipped for release stmt {}: {}", stmt.getId(), e.getMessage());
        }
    }

    /**
     * A captured row whose SQL must not be rewritten in place: it already succeeded on POC, or
     * its ticket is executing / paused right now (the executor or the admin holds the old split
     * units, possibly with manual unit corrections).
     */
    private boolean isFrozen(DmPocReleaseStmtDO latest) {
        if (PocSyncDef.STMT_SUCCESS.equals(latest.getStatus())) {
            return true;
        }
        DmPocReleaseDO owner = this.pocSyncDal.releaseMapper().selectById(latest.getPocReleaseId());
        return owner != null && (PocSyncDef.RELEASE_EXECUTING.equals(owner.getStatus())
            || PocSyncDef.RELEASE_PAUSED.equals(owner.getStatus()));
    }

    private DmPocReleaseStmtDO latestCaptured(long releaseStmtId) {
        return this.pocSyncDal.releaseStmtMapper().selectOne(
            Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                .eq(DmPocReleaseStmtDO::getReleaseStmtId, releaseStmtId)
                .orderByDesc(DmPocReleaseStmtDO::getRevision)
                .last("LIMIT 1"));
    }

    private void insertCaptured(DmProdReleaseDO release, DmProdReleaseStmtDO stmt, int revision,
                                String sqlHash, Long projectGroupId, String projectGroupName) {
        DmPocReleaseDO pocRelease = resolveOpenTicket(release, projectGroupId, projectGroupName);
        DmPocReleaseStmtDO row = new DmPocReleaseStmtDO();
        row.setPocReleaseId(pocRelease.getId());
        row.setPrimaryUid(release.getPrimaryUid());
        row.setReleaseId(stmt.getReleaseId());
        row.setReleaseStmtId(stmt.getId());
        row.setSourceTicketId(stmt.getSourceTicketId());
        row.setProdDsId(stmt.getProdDsId());
        row.setProdDbName(stmt.getProdDbName());
        row.setSeq(stmt.getSeq());
        row.setSqlContent(stmt.getSqlContent());
        row.setSqlHash(sqlHash);
        row.setRevision(revision);
        row.setStatus(PocSyncDef.STMT_PENDING);
        this.pocSyncDal.releaseStmtMapper().insert(row);
        log.info("[PocSync] captured release stmt {} into POC ticket {} (revision {})",
            stmt.getId(), pocRelease.getReleaseNo(), revision);
    }

    /**
     * The revised statement has not been applied to POC yet: update the captured row and drop its
     * frozen split units / target ledger, so the next execution splits and runs the new SQL.
     */
    private void refreshCaptured(DmPocReleaseStmtDO latest, DmProdReleaseStmtDO stmt, String sqlHash) {
        this.pocSyncDal.releaseStmtMapper().update(null,
            Wrappers.<DmPocReleaseStmtDO>lambdaUpdate()
                .set(DmPocReleaseStmtDO::getSqlContent, stmt.getSqlContent())
                .set(DmPocReleaseStmtDO::getSqlHash, sqlHash)
                .set(DmPocReleaseStmtDO::getStatus, PocSyncDef.STMT_PENDING)
                .set(DmPocReleaseStmtDO::getError, null)
                .set(DmPocReleaseStmtDO::getRemark, null)
                .set(DmPocReleaseStmtDO::getOperatedBy, null)
                .set(DmPocReleaseStmtDO::getExecutedAt, null)
                .eq(DmPocReleaseStmtDO::getId, latest.getId()));

        List<DmPocReleaseUnitDO> units = this.pocSyncDal.releaseUnitMapper().selectList(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, latest.getId()));
        for (DmPocReleaseUnitDO unit : units) {
            this.pocSyncDal.unitTargetMapper().delete(
                Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class)
                    .eq(DmPocReleaseUnitTargetDO::getUnitId, unit.getId()));
        }
        this.pocSyncDal.releaseUnitMapper().delete(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .eq(DmPocReleaseUnitDO::getPocReleaseStmtId, latest.getId()));
    }

    /**
     * One open ticket per project group. Creation is triggered by the first production statement
     * of the group that maps to a POC binding; subsequent statements append until the ticket is
     * executed (execution clears {@code active_key}). The unique index on active_key settles a
     * concurrent creation race: the loser re-reads the winner's ticket.
     */
    private DmPocReleaseDO resolveOpenTicket(DmProdReleaseDO release, Long projectGroupId, String projectGroupName) {
        String primaryUid = release.getPrimaryUid();
        String activeKey = PocSyncDef.activeKey(primaryUid, projectGroupId);
        DmPocReleaseDO open = findByActiveKey(activeKey);
        if (open != null) {
            return open;
        }
        DmPocReleaseDO row = new DmPocReleaseDO();
        row.setPrimaryUid(primaryUid);
        row.setProjectId(release.getProjectId());
        row.setProjectName(release.getProjectName());
        row.setProjectGroupId(projectGroupId);
        row.setProjectGroupName(projectGroupName);
        row.setReleaseNo(PocSyncDef.releaseNo(projectGroupId, LocalDateTime.now(ZoneId.systemDefault())));
        row.setActiveKey(activeKey);
        row.setStatus(PocSyncDef.RELEASE_COLLECTING);
        row.setCreatedBy("SYSTEM");
        try {
            this.pocSyncDal.releaseMapper().insert(row);
            log.info("[PocSync] opened POC ticket {} for project group {}", row.getReleaseNo(), projectGroupId);
            return row;
        } catch (Exception e) {
            log.debug("[PocSync] ticket for project group {} already exists: {}", projectGroupId, e.getMessage());
            open = findByActiveKey(activeKey);
            if (open == null) {
                throw new IllegalStateException("cannot open a POC release ticket for project group " + projectGroupId);
            }
            return open;
        }
    }

    private DmPocReleaseDO findByActiveKey(String activeKey) {
        return this.pocSyncDal.releaseMapper().selectOne(
            Wrappers.lambdaQuery(DmPocReleaseDO.class)
                .eq(DmPocReleaseDO::getActiveKey, activeKey)
                .last("LIMIT 1"));
    }
}