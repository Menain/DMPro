package com.clougence.clouddm.console.web.service.opsdefaults.impl;

import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.vo.ops.OpsDiagnosticsDefaultsVO;
import com.clougence.clouddm.console.web.service.opsdefaults.OpsDefaultsService;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysUserConfDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Stores the diagnostics landing defaults as one JSON value in the admin account's system
 * config (the same {@code dm_sys_user_conf} row shape every console setting uses, read by
 * {@link SystemDal#fetchSystemConf}). Keeping it out of {@code RootUserConfig} prevents the
 * structured blob from showing up as a raw JSON text field in the generic preference page.
 */
@Slf4j
@Service
public class OpsDefaultsServiceImpl implements OpsDefaultsService {

    static final String        CONFIG_NAME     = "opsDiagnosticsDefaults";
    /** Mirrors the slow-SQL quick-time options (5m..7d); the page's max span is 7 days. */
    private static final Set<Integer> TIME_RANGES = Set.of(5, 30, 60, 180, 360, 1440, 4320, 10080);

    @Resource
    private SystemDal           systemDal;
    @Resource
    private DataSourceDal       dsDal;

    @Override
    public OpsDiagnosticsDefaultsVO getDefaults() {
        DmSysUserConfDO row = systemDal.userConfMapper().queryByUidAndConfigName(AuthDal.ROOT_USER_UID, CONFIG_NAME);
        if (row == null || StringUtils.isBlank(row.getConfigValue())) {
            return new OpsDiagnosticsDefaultsVO();
        }
        try {
            OpsDiagnosticsDefaultsVO defaults = JsonUtils.toObj(row.getConfigValue(), OpsDiagnosticsDefaultsVO.class);
            return defaults == null ? new OpsDiagnosticsDefaultsVO() : defaults;
        } catch (Exception e) {
            log.warn("[OpsDefaults] invalid stored defaults, ignored: {}", row.getConfigValue(), e);
            return new OpsDiagnosticsDefaultsVO();
        }
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void saveDefaults(OpsDiagnosticsDefaultsVO defaults) {
        requireDatasource(defaults.getSlowSqlDsId());
        requireDatasource(defaults.getSessionDsId());
        requireDatasource(defaults.getLockAnalysisDsId());
        requireDatasource(defaults.getSpaceDsId());
        Integer minutes = defaults.getSlowSqlTimeRangeMinutes();
        if (minutes != null && !TIME_RANGES.contains(minutes)) {
            throw new ErrorMessageException("Unsupported slow SQL default time range: " + minutes);
        }

        String json = JsonUtils.toJson(defaults);
        DmSysUserConfDO row = systemDal.userConfMapper().queryByUidAndConfigName(AuthDal.ROOT_USER_UID, CONFIG_NAME);
        if (row == null) {
            systemDal.userConfMapper().insertUserConfig(AuthDal.ROOT_USER_UID, CONFIG_NAME, json);
        } else {
            systemDal.userConfMapper().updateUserConfig(AuthDal.ROOT_USER_UID, CONFIG_NAME, json);
        }
    }

    private void requireDatasource(Long dsId) {
        if (dsId == null) {
            return;
        }
        DmDsDO ds = dsDal.dsMapper().queryDsIdentityById(dsId);
        if (ds == null) {
            throw new ErrorMessageException("Ops default datasource does not exist: " + dsId);
        }
    }
}