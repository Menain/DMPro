package com.clougence.rdp.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.bridge.TicketSelectionPublicLinkService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/public/tickets")
public class PublicTicketSelectionController {
    @Resource private TicketSelectionPublicLinkService linkService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @GetMapping("/detail")
    public ResWebData<PublicTicketSelectionVO> detail(@RequestParam String token, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        return ResWebDataUtils.buildSuccess(linkService.detail(token));
    }
}
