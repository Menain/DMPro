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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.MonitorDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.datasource.DataSourceStatus;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecSessionDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecSqlAuditDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.monitor.DmMonOpAuditDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorRelation;

import jakarta.annotation.Resource;

/**
 * Platform-wide operational counters for the administrator monitor page.
 *
 * <p>All queries are scoped by the caller's primary-account uid ({@code puid}) so that a
 * multi-tenant deployment never exposes another tenant's numbers. In the single-tenant
 * internal deployment this equals the whole platform.</p>
 */
@Service
public class PlatformMonitorService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> DDL_ACTIONS = Set.of("CREATE", "ALTER", "DROP", "RENAME");
    private static final Set<String> DML_ACTIONS = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE", "IMPORT");
    private static final Set<String> FINISHED_STATUS = Set.of("SUCCESS", "FAILURE", "ERROR", "ROLLBACK");

    @Resource private DataSourceDal    dsDal;
    @Resource private ExecutionDal     executionDal;
    @Resource private ApprovalDal      approvalDal;
    @Resource private ProdReleaseDal   releaseDal;
    @Resource private TicketDbStmtDal  ticketDbStmtDal;
    @Resource private MonitorDal       monitorDal;
    @Resource private SystemDal        systemDal;

    public Map<String, Object> overview(String puid) {
        Date dayStart = Date.from(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant());
        Date now = new Date();
        List<DmDsDO> dataSources = this.dsDal.dsMapper().listByOwner(puid);
        List<Long> dsIds = dataSources.stream().map(DmDsDO::getId).toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", LocalDateTime.now().format(TIME));
        result.put("dataSources", dataSourceStats(dataSources));
        result.put("connections", connectionStats(dsIds));
        result.put("logins", loginStats(puid, dayStart));
        result.put("execution", executionStats(puid, dsIds));
        result.put("todaySql", todaySqlStats(dayStart, now, dataSources));
        result.put("todayCreated", todayCreated(puid, dayStart));
        return result;
    }

    // ------------------------------ data sources ------------------------------

    private Map<String, Object> dataSourceStats(List<DmDsDO> dataSources) {
        Map<String, Integer> types = new LinkedHashMap<>();
        int normal = 0;
        for (DmDsDO ds : dataSources) {
            if (ds.getStatus() == DataSourceStatus.Normal) {
                normal++;
            }
            if (ds.getDataSourceType() != null) {
                types.merge(ds.getDataSourceType().name(), 1, Integer::sum);
            }
        }
        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("total", dataSources.size());
        stat.put("normal", normal);
        stat.put("abnormal", dataSources.size() - normal);
        stat.put("types", typeRows(types));
        return stat;
    }

    /** Live connections currently held by the workbench / executor on this tenant's data sources. */
    private Map<String, Object> connectionStats(List<Long> dsIds) {
        Map<String, Integer> types = new LinkedHashMap<>();
        int total = 0;
        if (!dsIds.isEmpty()) {
            QueryWrapper<DmExecSessionDO> query = new QueryWrapper<>();
            query.in("datasource_id", dsIds);
            for (DmExecSessionDO session : this.executionDal.sessionMapper().selectList(query)) {
                total++;
                if (session.getDatasourceType() != null) {
                    types.merge(session.getDatasourceType(), 1, Integer::sum);
                }
            }
        }
        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("total", total);
        stat.put("types", typeRows(types));
        return stat;
    }

    // ------------------------------ logins ------------------------------

    private Map<String, Object> loginStats(String puid, Date dayStart) {
        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("usersToday", countDistinctLoginUsers(puid, dayStart));
        stat.put("countToday", countLoginAudits(puid, dayStart, "LOGIN_SUCCESS"));
        stat.put("failToday", countLoginAudits(puid, dayStart, "LOGIN_FAIL"));
        return stat;
    }

    private long countDistinctLoginUsers(String puid, Date dayStart) {
        QueryWrapper<DmMonOpAuditDO> query = new QueryWrapper<>();
        query.select("COUNT(DISTINCT uid) AS cnt").eq("owner_uid", puid).eq("audit_type", "LOGIN_SUCCESS")
            .ge("operate_date", dayStart);
        List<Map<String, Object>> rows = this.monitorDal.opAuditMapper().selectMaps(query);
        return rows.isEmpty() || rows.get(0).get("cnt") == null ? 0 : ((Number) rows.get(0).get("cnt")).longValue();
    }

    private long countLoginAudits(String puid, Date dayStart, String auditType) {
        QueryWrapper<DmMonOpAuditDO> query = new QueryWrapper<>();
        query.eq("owner_uid", puid).eq("audit_type", auditType).ge("operate_date", dayStart);
        return this.monitorDal.opAuditMapper().selectCount(query);
    }

    // ------------------------------ execution ------------------------------

    private Map<String, Object> executionStats(String puid, List<Long> dsIds) {
        List<DmProdReleaseDO> executingReleases = this.releaseDal.releaseMapper().selectList(
            new QueryWrapper<DmProdReleaseDO>().eq("primary_uid", puid).eq("status", "EXECUTING"));
        List<Long> releaseIds = executingReleases.stream().map(DmProdReleaseDO::getId).toList();
        List<Long> runningTicketIds = this.approvalDal.approvalMapper().selectList(
            new QueryWrapper<DmApprovalDO>().select("id").eq("primary_uid", puid).eq("deleted", false)
                .eq("ticket_status", "RUNNING"))
            .stream().map(DmApprovalDO::getId).toList();

        long releaseStmts = releaseIds.isEmpty() ? 0
            : this.releaseDal.stmtMapper().selectCount(
                new QueryWrapper<DmProdReleaseStmtDO>().in("release_id", releaseIds).eq("exec_status", "EXECUTING"));
        long ticketStmts = runningTicketIds.isEmpty() ? 0
            : this.ticketDbStmtDal.stmtMapper().selectCount(
                new QueryWrapper<DmTicketDbStmtDO>().in("ticket_id", runningTicketIds).eq("exec_status", "EXECUTING"));
        long workbench = dsIds.isEmpty() ? 0
            : this.executionDal.sqlAuditMapper().selectCount(
                new QueryWrapper<DmExecSqlAuditDO>().in("ds_id", dsIds).eq("status", "RUNNING"));

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("runningTickets", runningTicketIds.size());
        stat.put("waitingExecTickets", this.approvalDal.approvalMapper().selectCount(
            new QueryWrapper<DmApprovalDO>().eq("primary_uid", puid).eq("deleted", false).eq("ticket_status", "WAIT_EXEC")));
        stat.put("executingReleases", executingReleases.size());
        stat.put("runningReleaseStmts", releaseStmts);
        stat.put("runningTicketStmts", ticketStmts);
        stat.put("runningWorkbenchSql", workbench);
        stat.put("runningStmtsTotal", releaseStmts + ticketStmts + workbench);
        List<Map<String, Object>> releases = new ArrayList<>();
        for (DmProdReleaseDO release : executingReleases) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("releaseNo", release.getReleaseNo());
            row.put("title", release.getTitle());
            row.put("status", release.getStatus());
            releases.add(row);
        }
        stat.put("executingReleaseList", releases);
        return stat;
    }

    // ------------------------------ today's SQL ------------------------------

    private Map<String, Object> todaySqlStats(Date dayStart, Date now, List<DmDsDO> dataSources) {
        Map<Long, String> envOfDs = envNamesByDataSource(dataSources);
        Map<String, EnvSqlStat> byEnv = new LinkedHashMap<>();
        Map<String, Integer> byType = new LinkedHashMap<>();
        long success = 0;
        long failed = 0;
        List<Long> dsIds = new ArrayList<>(envOfDs.keySet());
        if (!dsIds.isEmpty()) {
            QueryWrapper<DmExecSqlAuditDO> query = new QueryWrapper<>();
            query.select("ds_id", "behaviors", "status", "exec_sql", "operate_time")
                .in("ds_id", dsIds)
                .ge("operate_time", dayStart)
                .lt("operate_time", now)
                .in("status", FINISHED_STATUS);
            for (DmExecSqlAuditDO row : this.executionDal.sqlAuditMapper().selectList(query)) {
                String kind = sqlKind(row);
                String env = envOfDs.getOrDefault(row.getDsId(), "未设置环境");
                EnvSqlStat stat = byEnv.computeIfAbsent(env, EnvSqlStat::new);
                stat.total++;
                boolean ok = row.getStatus() != null && "SUCCESS".equals(row.getStatus().name());
                stat.add(kind, ok);
                byType.merge(kind, 1, Integer::sum);
                if (ok) {
                    success++;
                } else {
                    failed++;
                }
            }
        }
        List<Map<String, Object>> envRows = new ArrayList<>();
        byEnv.values().stream().sorted(Comparator.comparingLong((EnvSqlStat s) -> s.total).reversed())
            .forEach(s -> envRows.add(s.toMap()));

        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("total", success + failed);
        stat.put("success", success);
        stat.put("failed", failed);
        stat.put("byType", typeRows(byType));
        stat.put("byEnv", envRows);
        return stat;
    }

    private Map<Long, String> envNamesByDataSource(List<DmDsDO> dataSources) {
        Map<Long, String> envNames = new LinkedHashMap<>();
        for (var env : this.systemDal.envMapper().selectList(new QueryWrapper<>())) {
            envNames.put(env.getId(), env.getEnvName());
        }
        Map<Long, String> result = new LinkedHashMap<>();
        for (DmDsDO ds : dataSources) {
            result.put(ds.getId(), envNames.getOrDefault(ds.getDsEnvId(), "未设置环境"));
        }
        return result;
    }

    private String sqlKind(DmExecSqlAuditDO row) {
        List<BehaviorRelation> behaviors = row.getBehaviors();
        if (behaviors != null && !behaviors.isEmpty()) {
            boolean dml = false;
            boolean query = false;
            for (BehaviorRelation behavior : behaviors) {
                if (behavior.getAction() == null) {
                    continue;
                }
                String name = behavior.getAction().name();
                if (DDL_ACTIONS.contains(name)) {
                    return "DDL";
                }
                if (DML_ACTIONS.contains(name)) {
                    dml = true;
                }
                if ("READ".equals(name)) {
                    query = true;
                }
            }
            if (dml) {
                return "DML";
            }
            if (query) {
                return "QUERY";
            }
            return "OTHER";
        }
        return keywordKind(row.getExecSql());
    }

    private String keywordKind(String sql) {
        if (sql == null) {
            return "OTHER";
        }
        int index = 0;
        while (index < sql.length() && Character.isWhitespace(sql.charAt(index))) {
            index++;
        }
        int end = index;
        while (end < sql.length() && Character.isLetter(sql.charAt(end))) {
            end++;
        }
        String keyword = sql.substring(index, end).toUpperCase(Locale.ROOT);
        return switch (keyword) {
            case "CREATE", "ALTER", "DROP", "RENAME", "TRUNCATE" -> "DDL";
            case "INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE" -> "DML";
            case "SELECT", "SHOW", "DESC", "DESCRIBE", "EXPLAIN", "WITH" -> "QUERY";
            default -> "OTHER";
        };
    }

    // ------------------------------ today's new tickets / releases ------------------------------

    private Map<String, Object> todayCreated(String puid, Date dayStart) {
        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("tickets", this.approvalDal.approvalMapper().selectCount(
            new QueryWrapper<DmApprovalDO>().eq("primary_uid", puid).eq("deleted", false).ge("gmt_create", dayStart)));
        stat.put("releases", this.releaseDal.releaseMapper().selectCount(
            new QueryWrapper<DmProdReleaseDO>().eq("primary_uid", puid).ge("gmt_create", dayStart)));
        return stat;
    }

    private List<Map<String, Object>> typeRows(Map<String, Integer> types) {
        List<Map<String, Object>> rows = new ArrayList<>();
        types.forEach((type, count) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", type);
            row.put("count", count);
            rows.add(row);
        });
        return rows;
    }

    private static final class EnvSqlStat {

        private final String env;
        private long         total;
        private long         ddl;
        private long         dml;
        private long         query;
        private long         other;
        private long         success;
        private long         failed;

        private EnvSqlStat(String env){
            this.env = env;
        }

        private void add(String kind, boolean ok) {
            switch (kind) {
                case "DDL" -> ddl++;
                case "DML" -> dml++;
                case "QUERY" -> query++;
                default -> other++;
            }
            if (ok) {
                success++;
            } else {
                failed++;
            }
        }

        private Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("env", env);
            row.put("total", total);
            row.put("ddl", ddl);
            row.put("dml", dml);
            row.put("query", query);
            row.put("other", other);
            row.put("success", success);
            row.put("failed", failed);
            return row;
        }
    }
}