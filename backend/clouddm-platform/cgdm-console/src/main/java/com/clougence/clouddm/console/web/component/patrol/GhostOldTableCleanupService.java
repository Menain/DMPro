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
package com.clougence.clouddm.console.web.component.patrol;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import com.clougence.clouddm.api.sidecar.session.execute.ResultList;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.opsdiag.DiagOpts;
import com.clougence.clouddm.console.web.component.opsdiag.DiagResultUtils;
import com.clougence.clouddm.console.web.component.opsdiag.OpsDiagnosticExecutor;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Drops old tables left by gh-ost cut-over or business deprecation
 * ({@code _<table>_<yyyyMMddHHmmss>_del} / {@code <table>_<yyyyMMddHHmmss>_del}) once they are
 * older than the retention window. Invoked by the weekly AUTO schema patrol only.
 *
 * <p>Every attempt writes a structured line to {@code patrol-logger}: start, dropped,
 * already-absent or drop-failed. Failures are isolated per table and never abort the patrol.</p>
 */
@Slf4j(topic = "patrol-logger")
@Component
public class GhostOldTableCleanupService {

    /** Keep old tables for at least this many days after cut-over before dropping. */
    public static final int RETENTION_DAYS = 30;

    private static final int DROP_TIMEOUT_SECONDS = 60;

    @Resource
    private OpsDiagnosticExecutor diagnosticExecutor;
    @Resource
    private DmDsConfigService     dmDsConfigService;

    /**
     * Drops every expired gh-ost old table in {@code tableNames}. Only MySQL data sources are
     * considered — gh-ost only produces this naming on MySQL.
     */
    public void cleanupExpired(long runId, long pairId, String side, DmDsDO dsDO, String dbName,
                               List<String> tableNames, LocalDateTime now) {
        if (dsDO == null || dsDO.getDataSourceType() != DataSourceType.MySQL || tableNames == null) {
            return;
        }
        for (String table : tableNames) {
            if (!GhostOldTableNames.isExpired(table, now, RETENTION_DAYS)) {
                continue;
            }
            drop(runId, pairId, side, dsDO, dbName, table);
        }
    }

    private void drop(long runId, long pairId, String side, DmDsDO dsDO, String dbName, String table) {
        String sql = "DROP TABLE " + quote(dbName) + "." + quote(table);
        log.info("[SchemaPatrol] ghost-old-table cleanup: run={}, pair={}, side={}, dsId={}, db={}, table={}, "
                 + "cutOverAt={}, retentionDays={}, action=start",
            runId, pairId, side, dsDO.getId(), dbName, table, GhostOldTableNames.cutOverAt(table), RETENTION_DAYS);
        try {
            DataSourceConfig dsConfig = this.dmDsConfigService.fetchDsConfigFromExists(dsDO.getId());
            String failure = this.diagnosticExecutor.runInSession(dsDO.getUid(), dsDO, dsConfig,
                DiagOpts.builder().timeoutSeconds(DROP_TIMEOUT_SECONDS).operationLevelTimeout(true).build(), session -> {
                    ResultList result = session.execute(sql);
                    return DiagResultUtils.firstFailureMessage(result);
                });
            if (failure != null) {
                if (isTableAbsent(failure)) {
                    log.info("[SchemaPatrol] ghost-old-table cleanup: run={}, pair={}, side={}, dsId={}, db={}, table={}, action=already-absent",
                        runId, pairId, side, dsDO.getId(), dbName, table);
                } else {
                    log.warn("[SchemaPatrol] ghost-old-table cleanup: run={}, pair={}, side={}, dsId={}, db={}, table={}, action=drop-failed, error={}",
                        runId, pairId, side, dsDO.getId(), dbName, table, failure);
                }
                return;
            }
            log.info("[SchemaPatrol] ghost-old-table cleanup: run={}, pair={}, side={}, dsId={}, db={}, table={}, action=dropped",
                runId, pairId, side, dsDO.getId(), dbName, table);
        } catch (Exception e) {
            log.warn("[SchemaPatrol] ghost-old-table cleanup: run={}, pair={}, side={}, dsId={}, db={}, table={}, action=drop-failed, error={}",
                runId, pairId, side, dsDO.getId(), dbName, table, e.getMessage(), e);
        }
    }

    private static boolean isTableAbsent(String failure) {
        String lower = failure.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("doesn't exist") || lower.contains("unknown table");
    }

    static String quote(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }
}