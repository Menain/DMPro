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
package com.clougence.clouddm.console.web.controller.system;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth.AuthStrategy;
import com.clougence.clouddm.console.web.service.monitor.PlatformMonitorService;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Administrator-only operational dashboard for the whole platform.
 * Access is gated by {@link AuthStrategy#RefPrimaryOrMaintainer} (primary account or maintainer).
 */
@RestController("platformMonitorController")
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/platformMonitor")
public class PlatformMonitorController {

    @Resource private PlatformMonitorService platformMonitorService;

    @RequestAuth(strategy = AuthStrategy.RefPrimaryOrMaintainer)
    @PostMapping("/overview")
    public ResWebData<?> overview(HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        return ResWebDataUtils.buildSuccess(this.platformMonitorService.overview(puid));
    }
}