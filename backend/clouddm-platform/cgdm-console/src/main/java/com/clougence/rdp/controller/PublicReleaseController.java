package com.clougence.rdp.controller;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.bridge.ReleasePublicLinkService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;

/** Anonymous, token-bound read-only release detail. */
@RestController
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/public/release")
public class PublicReleaseController {

    @Resource
    private ReleasePublicLinkService linkService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/detail", method = RequestMethod.GET)
    public ResWebData<ProdReleaseDetailVO> detail(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") long releaseId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") long approvalId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int round,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") long expiresAt,
            @org.springframework.web.bind.annotation.RequestParam String token,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        return ResWebDataUtils.buildSuccess(linkService.getDetail(releaseId, approvalId, round, expiresAt, token));
    }
}
