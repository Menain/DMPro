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

import java.util.Date;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolItemDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitTargetDO;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Retention cleanup for POC sync history. Runs at most once per day.
 * <p>
 * Only closed POC tickets ({@code DONE / CANCELLED}) and finished patrol runs are removed, after
 * {@code pocReleaseRetentionDays} / {@code pocPatrolRetentionDays} of inactivity. Open tickets and
 * running patrols are never touched, and each ticket is deleted children-first so no orphan
 * ledger rows remain.
 */
@Slf4j
@Service
public class PocRetentionService implements UnifiedPostConstruct {

    private static final String CFG_ENABLED         = "pocRetentionEnabled";
    private static final String CFG_RELEASE_DAYS    = "pocReleaseRetentionDays";
    private static final String CFG_PATROL_DAYS     = "pocPatrolRetentionDays";

    private static final int    BATCH_SIZE          = 200;
    private static final long   DAY_MS              = 24L * 60 * 60 * 1000;
    private static final long   TICK_MINUTES        = 60;

    @Resource
    private PocSyncDal              pocSyncDal;
    @Resource
    private SystemDal               systemDal;

    private ScheduledThreadPoolExecutor tickExecutor;
    private volatile long                lastRunAt = 0;

    @Override
    public void init() {
        tickExecutor = new ScheduledThreadPoolExecutor(1,
            ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "PocRetention-%s"));
        tickExecutor.scheduleWithFixedDelay(this::tick, 10, TICK_MINUTES, TimeUnit.MINUTES);
    }

    @PreDestroy
    @Override
    public void stop() {
        if (tickExecutor != null) {
            tickExecutor.shutdownNow();
        }
    }

    void tick() {
        try {
            long now = System.currentTimeMillis();
            if (now - this.lastRunAt < DAY_MS) {
                return;
            }
            this.lastRunAt = now;
            if (!fetchConfig(CFG_ENABLED, Boolean.class, true)) {
                return;
            }
            int releaseDays = Math.max(1, fetchConfig(CFG_RELEASE_DAYS, Integer.class, 180));
            int patrolDays = Math.max(1, fetchConfig(CFG_PATROL_DAYS, Integer.class, 90));
            int releases = purgeReleases(releaseDays);
            int patrols = purgePatrolRuns(patrolDays);
            if (releases > 0 || patrols > 0) {
                log.info("[PocSync] retention cleanup removed {} POC tickets and {} patrol runs", releases, patrols);
            }
        } catch (Throwable e) {
            log.warn("[PocSync] retention cleanup failed: {}", e.getMessage());
        }
    }

    private int purgeReleases(int days) {
        Date cutoff = new Date(System.currentTimeMillis() - days * DAY_MS);
        int purged = 0;
        while (true) {
            List<DmPocReleaseDO> batch = this.pocSyncDal.releaseMapper().selectList(
                Wrappers.lambdaQuery(DmPocReleaseDO.class)
                    .in(DmPocReleaseDO::getStatus, List.of(PocSyncDef.RELEASE_DONE, PocSyncDef.RELEASE_CANCELLED))
                    .lt(DmPocReleaseDO::getGmtModified, cutoff)
                    .orderByAsc(DmPocReleaseDO::getId)
                    .last("LIMIT " + BATCH_SIZE));
            for (DmPocReleaseDO release : batch) {
                deleteRelease(release.getId());
                purged++;
            }
            if (batch.size() < BATCH_SIZE) {
                return purged;
            }
        }
    }

    private void deleteRelease(long releaseId) {
        this.pocSyncDal.unitTargetMapper().delete(
            Wrappers.lambdaQuery(DmPocReleaseUnitTargetDO.class)
                .inSql(DmPocReleaseUnitTargetDO::getUnitId,
                    "SELECT id FROM dm_poc_release_unit WHERE poc_release_stmt_id IN "
                        + "(SELECT id FROM dm_poc_release_stmt WHERE poc_release_id = " + releaseId + ")"));
        this.pocSyncDal.releaseUnitMapper().delete(
            Wrappers.lambdaQuery(DmPocReleaseUnitDO.class)
                .inSql(DmPocReleaseUnitDO::getPocReleaseStmtId,
                    "SELECT id FROM dm_poc_release_stmt WHERE poc_release_id = " + releaseId));
        this.pocSyncDal.releaseStmtMapper().delete(
            Wrappers.lambdaQuery(DmPocReleaseStmtDO.class)
                .eq(DmPocReleaseStmtDO::getPocReleaseId, releaseId));
        this.pocSyncDal.releaseMapper().deleteById(releaseId);
    }

    private int purgePatrolRuns(int days) {
        Date cutoff = new Date(System.currentTimeMillis() - days * DAY_MS);
        int purged = 0;
        while (true) {
            List<DmPocPatrolRunDO> batch = this.pocSyncDal.patrolRunMapper().selectList(
                Wrappers.lambdaQuery(DmPocPatrolRunDO.class)
                    .ne(DmPocPatrolRunDO::getStatus, PocSyncDef.PATROL_RUNNING)
                    .lt(DmPocPatrolRunDO::getGmtModified, cutoff)
                    .orderByAsc(DmPocPatrolRunDO::getId)
                    .last("LIMIT " + BATCH_SIZE));
            for (DmPocPatrolRunDO run : batch) {
                this.pocSyncDal.patrolItemMapper().delete(
                    Wrappers.lambdaQuery(DmPocPatrolItemDO.class)
                        .eq(DmPocPatrolItemDO::getRunId, run.getId()));
                this.pocSyncDal.patrolRunMapper().deleteById(run.getId());
                purged++;
            }
            if (batch.size() < BATCH_SIZE) {
                return purged;
            }
        }
    }

    private <T> T fetchConfig(String key, Class<T> type, T defaultValue) {
        try {
            return this.systemDal.fetchSystemConf(key, type, defaultValue);
        } catch (Exception e) {
            return defaultValue;
        }
    }
}