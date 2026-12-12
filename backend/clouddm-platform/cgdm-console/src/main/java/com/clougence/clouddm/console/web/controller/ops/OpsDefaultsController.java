package com.clougence.clouddm.console.web.controller.ops;

import static com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.HIGH;
import static com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel.RDP_PRI_USER_KV_CONF_W;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth.AuthStrategy;
import com.clougence.clouddm.console.web.model.vo.ops.OpsDiagnosticsDefaultsVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.opsdefaults.OpsDefaultsService;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.clouddm.platform.dal.model.monitor.AuditType;
import com.clougence.rdp.service.RdpOpAuditService;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Landing defaults for the read-only diagnostics menus. Every logged-in account reads the same
 * tenant-level defaults; only the primary account / maintainer may change them.
 */
@RestController
@RequestMapping(value = DmControllerUrlPrefix.CONSOLE_PREFIX + "/opsDefaults")
public class OpsDefaultsController {

    @Resource
    private OpsDefaultsService opsDefaultsService;
    @Resource
    private RdpOpAuditService  rdpOpAuditService;

    @RequestAuth(strategy = AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/get", method = RequestMethod.POST)
    public ResWebData<OpsDiagnosticsDefaultsVO> get() {
        return ResWebDataUtils.buildSuccess(opsDefaultsService.getDefaults());
    }

    @RequestAuth(level = HIGH, value = RDP_PRI_USER_KV_CONF_W)
    @RequestMapping(value = "/save", method = RequestMethod.POST)
    public ResWebData<?> save(@RequestBody OpsDiagnosticsDefaultsVO defaults, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        opsDefaultsService.saveDefaults(defaults);
        rdpOpAuditService.logAndAddOperationAudit(puid, uid, request.getRequestURI(), request.getRemoteAddr(),
            uid, defaults, HIGH, AuditType.UPDATE_SYSTEM_CONFIG, ResourceType.ACCOUNT);
        return ResWebDataUtils.buildSuccess();
    }
}