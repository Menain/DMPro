package com.clougence.rdp.controller;

import org.springframework.web.bind.annotation.*;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionRecoveryService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionRecoverFO;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionRetryFO;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionVerifyFO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/dbChangeV2")
public class SqlExecutionController {
    @Resource private SqlExecutionRecoveryService recoveryService;

    @PostMapping("/retryExecutionUnit")
    @RequestAuth(SecRoleAuthLabel.RDP_WORKER_ORDER_REQUEST)
    public ResWebData<?> retry(@Valid @RequestBody SqlExecutionRetryFO fo, HttpServletRequest request) {
        recoveryService.retryPre((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo);
        return ResWebDataUtils.buildSuccess();
    }

    @PostMapping("/recoverExecution")
    @RequestAuth(SecRoleAuthLabel.RDP_WORKER_ORDER_REQUEST)
    public ResWebData<?> recover(@Valid @RequestBody SqlExecutionRecoverFO fo, HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(recoveryService.recover((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo, false));
    }

    @PostMapping("/verifyExecutionUnit")
    @RequestAuth(SecRoleAuthLabel.RDP_WORKER_ORDER_REQUEST)
    public ResWebData<?> verify(@Valid @RequestBody SqlExecutionVerifyFO fo, HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(recoveryService.verify((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo, false));
    }
}
