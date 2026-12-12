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
package com.clougence.clouddm.console.web.controller.openapi;

import java.util.List;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.pocsync.PocPatrolService;
import com.clougence.clouddm.console.web.component.pocsync.PocReleaseService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.model.fo.pocsync.PocSyncExecuteFO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolItemDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;

/**
 * OpenAPI surface of the POC sync feature. Queries are open to every AK owner of the tenant
 * (viewing is not restricted); execution requires the AK owner to be a primary account or a
 * maintainer, enforced inside the service.
 */
@RestController
@RequestMapping(DmControllerUrlPrefix.OPEN_API_PREFIX + "/pocsync")
public class PocSyncOpenApi {

    @Resource
    private PocReleaseService pocReleaseService;
    @Resource
    private PocPatrolService  pocPatrolService;

    @RequestMapping(value = "/execute", method = RequestMethod.POST)
    public ResWebData<Long> execute(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        if (fo == null || (fo.getReleaseId() == null && fo.getProjectGroupId() == null)) {
            throw new IllegalArgumentException("releaseId or projectGroupId is required");
        }
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.execute(puid, uid, fo.getReleaseId(), fo.getProjectGroupId()));
    }

    @RequestMapping(value = "/releases", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseDO>> listReleases(@RequestBody(required = false) PocSyncExecuteFO fo,
                                                         HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listReleases(puid(request),
            fo == null ? null : fo.getReleaseId(), fo == null ? null : fo.getProjectGroupId(),
            fo == null ? null : fo.getStatusScope(), limit(fo)));
    }

    @RequestMapping(value = "/release/stmts", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseStmtDO>> listReleaseStmts(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        if (fo == null || fo.getReleaseId() == null) {
            throw new IllegalArgumentException("releaseId is required");
        }
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listStmts(puid(request), fo.getReleaseId(), limit(fo)));
    }

    @RequestMapping(value = "/patrol/runs", method = RequestMethod.POST)
    public ResWebData<List<DmPocPatrolRunDO>> listPatrolRuns(@RequestBody(required = false) PocSyncExecuteFO fo,
                                                             HttpServletRequest request) {
        int page = fo == null || fo.getPage() == null ? 1 : fo.getPage();
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.listRuns(puid(request), page, limit(fo)));
    }

    @RequestMapping(value = "/patrol/items", method = RequestMethod.POST)
    public ResWebData<List<DmPocPatrolItemDO>> listPatrolItems(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        if (fo == null || fo.getRunId() == null) {
            throw new IllegalArgumentException("runId is required");
        }
        int page = fo.getPage() == null ? 1 : fo.getPage();
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.listItems(puid(request), fo.getRunId(),
            fo.getBindingId(), page, limit(fo)));
    }

    private static String puid(HttpServletRequest request) {
        return (String) request.getAttribute(RdpUserService.PUID);
    }

    private static int limit(PocSyncExecuteFO fo) {
        return fo == null || fo.getLimit() == null ? 50 : fo.getLimit();
    }
}