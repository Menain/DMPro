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
package com.clougence.rdp.controller;

import java.util.List;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.governance.SchemaArchiveService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.govarchive.GovArchiveRunListFO;
import com.clougence.clouddm.console.web.model.fo.govarchive.GovArchiveTableDetailFO;
import com.clougence.clouddm.console.web.model.fo.govarchive.GovArchiveTableListFO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveTableDetailVO;
import com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * Read-only access to the production schema archive.
 * <p>
 * The archive is written by the weekly patrol, never by this controller; every
 * console user may inspect snapshots for data audits.
 */
@RestController
@RequestMapping(value = DmControllerUrlPrefix.CONSOLE_PREFIX)
public class GovSchemaArchiveController {

    /** A page of archived tables carries structure JSON on demand only — still cap the page. */
    private static final int MAX_PAGE_SIZE = 200;

    @Resource
    private SchemaArchiveService archiveService;

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/govSchemaArchive/runs", method = RequestMethod.POST)
    public ResWebData<?> runs(@Valid @RequestBody GovArchiveRunListFO fo, HttpServletRequest request) {
        List<GovArchiveRunVO> data = archiveService.listRuns(fo.getPage(), clampSize(fo.getSize()));
        return ResWebDataUtils.buildSuccess(data);
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/govSchemaArchive/tables", method = RequestMethod.POST)
    public ResWebData<?> tables(@Valid @RequestBody GovArchiveTableListFO fo, HttpServletRequest request) {
        GovArchiveRunDetailVO data = archiveService.runDetail(fo.getArchiveRunId(),
            Math.max(fo.getPage(), 1), clampSize(fo.getSize()), fo.getPairId());
        return ResWebDataUtils.buildSuccess(data);
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/govSchemaArchive/detail", method = RequestMethod.POST)
    public ResWebData<?> detail(@Valid @RequestBody GovArchiveTableDetailFO fo, HttpServletRequest request) {
        GovArchiveTableDetailVO data = archiveService.tableDetail(fo.getId());
        return ResWebDataUtils.buildSuccess(data);
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }
}
