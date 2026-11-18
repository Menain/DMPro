package com.clougence.clouddm.console.web.controller.system;

import java.util.*;
import org.springframework.web.bind.annotation.*;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.*;
import com.clougence.clouddm.api.sidecar.status.*;
import com.clougence.clouddm.comm.model.RSocketSendDTO;
import com.clougence.clouddm.comm.model.RSocketSendType;
import com.clougence.clouddm.console.web.component.config.UserConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth.AuthStrategy;
import com.clougence.clouddm.console.web.model.fo.UpsertUserConfigFO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.model.system.DmSysWorkerDO;
import com.clougence.clouddm.platform.dal.model.monitor.*;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.rdp.service.RdpOpAuditService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;

@RestController("sqlExecutionManagementController")
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/sqlExecution")
public class SqlExecutionController {
    @Resource private SystemDal systemDal;
    @Resource private AuthDal authDal;
    @Resource private DataSourceDal dsDal;
    @Resource private UserConfigService userConfigService;
    @Resource private WorkerStatusRService workerStatus;
    @Resource private DmDsConfigService dsConfigService;
    @Resource private RdpOpAuditService auditService;

    @RequestAuth(strategy = AuthStrategy.RefPrimaryOrMaintainer)
    @PostMapping("/overview")
    public ResWebData<?> overview(HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("concurrency", systemDal.fetchSystemConf(SqlExecutionStatsDTO.CONFIG_NAME, Integer.class, SqlExecutionStatsDTO.DEFAULT_CONCURRENCY));
        result.put("minConcurrency", 1);
        result.put("maxConcurrency", SqlExecutionStatsDTO.MAX_CONCURRENCY);
        result.put("queueCapacity", systemDal.fetchSystemConf(SqlExecutionStatsDTO.QUEUE_CONFIG_NAME, Integer.class, SqlExecutionStatsDTO.QUEUE_CAPACITY));
        result.put("minQueueCapacity", 1);
        result.put("maxQueueCapacity", SqlExecutionStatsDTO.MAX_QUEUE_CAPACITY);
        result.put("ghostConcurrency", systemDal.fetchSystemConf("ghostExecutionConcurrency", Integer.class, 2));
        result.put("minGhostConcurrency", 1);
        result.put("maxGhostConcurrency", 200);
        List<Map<String, Object>> workers = new ArrayList<>();
        var clusters = systemDal.clusterMapper().listByCondition(puid, null, null, null, null);
        for (var cluster : clusters) {
            for (var worker : systemDal.workerMapper().queryConnectedByClusterId(cluster.getId())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", worker.getWorkerName());
                row.put("workerSeqNumber", worker.getWorkerSeqNumber());
                try {
                    row.put("stats", workerStatus.sqlExecutionStats(route(worker)));
                    row.put("available", true);
                } catch (Exception e) {
                    row.put("available", false);
                }
                workers.add(row);
            }
        }
        result.put("workers", workers);
        result.put("datasources", dsDal.dsMapper().listByOwner(puid).stream().map(ds -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", ds.getId());
            row.put("name", ds.getInstanceDesc());
            row.put("instanceId", ds.getInstanceId());
            row.put("type", ds.getDataSourceType());
            return row;
        }).toList());
        return ResWebDataUtils.buildSuccess(result);
    }

    @RequestAuth(strategy = AuthStrategy.RefPrimaryOrMaintainer, level = SecurityLevel.HIGH)
    @PostMapping("/configure")
    public ResWebData<?> configure(@RequestBody @Valid ConcurrencyFO fo, HttpServletRequest request) {
        var root = authDal.queryRootUser();
        String rootUid = root == null ? AuthDal.ROOT_USER_UID : root.getUid();
        UpsertUserConfigFO update = new UpsertUserConfigFO();
        update.setUpdateConfigs(Map.of(
            SqlExecutionStatsDTO.CONFIG_NAME, Integer.toString(fo.getConcurrency()),
            SqlExecutionStatsDTO.QUEUE_CONFIG_NAME, Integer.toString(fo.getQueueCapacity()),
            "ghostExecutionConcurrency", Integer.toString(fo.getGhostConcurrency())));
        var changes = userConfigService.upsertConfigValue(rootUid, update);
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        auditService.logAndAddOperationAudit(puid, uid, request.getRequestURI(), request.getRemoteAddr(),
            uid, changes, SecurityLevel.HIGH, AuditType.UPDATE_SYSTEM_CONFIG, ResourceType.ACCOUNT);
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = AuthStrategy.RefPrimaryOrMaintainer)
    @PostMapping("/databaseLoad")
    public ResWebData<?> databaseLoad(@RequestBody @Valid DatasourceFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        var ds = dsDal.dsMapper().listByOwnerAndIds(puid, List.of(fo.getDsId())).stream().findFirst().orElse(null);
        if (ds == null) throw new ErrorMessageException(DmI18nUtils.getMessage("SQL_EXECUTION_DATASOURCE_UNAVAILABLE"));
        DatabaseLoadDTO unavailable = new DatabaseLoadDTO();
        unavailable.setStatus("UNAVAILABLE");
        unavailable.setSampledAt(System.currentTimeMillis());
        if (ds.getBindClusterId() == null) return ResWebDataUtils.buildSuccess(unavailable);
        var workers = systemDal.workerMapper().queryConnectedByClusterId(ds.getBindClusterId());
        if (workers.isEmpty()) return ResWebDataUtils.buildSuccess(unavailable);
        try {
            return ResWebDataUtils.buildSuccess(workerStatus.databaseLoad(route(workers.get(0)), dsConfigService.fetchDsConfigFromExists(ds.getId())));
        } catch (Exception e) {
            return ResWebDataUtils.buildSuccess(unavailable);
        }
    }

    private RSocketSendDTO route(DmSysWorkerDO worker) {
        RSocketSendDTO route = new RSocketSendDTO();
        route.setClusterId(worker.getClusterId());
        route.setWorkerSeqNumber(worker.getWorkerSeqNumber());
        route.setWorkerIP(worker.getWorkerIp());
        route.setUid(worker.getUid());
        route.setRSocketSendType(RSocketSendType.SPECIFIED);
        return route;
    }

    @Data
    public static class ConcurrencyFO {
        @NotNull @Min(1) @Max(SqlExecutionStatsDTO.MAX_CONCURRENCY)
        private Integer concurrency;
        @NotNull @Min(1) @Max(SqlExecutionStatsDTO.MAX_QUEUE_CAPACITY)
        private Integer queueCapacity;
        @NotNull @Min(1) @Max(200)
        private Integer ghostConcurrency;
    }

    @Data
    public static class DatasourceFO {
        @NotNull @Positive
        private Long dsId;
    }
}
