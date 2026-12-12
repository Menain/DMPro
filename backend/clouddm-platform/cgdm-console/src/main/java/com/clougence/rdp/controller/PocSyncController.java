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
import com.clougence.clouddm.console.web.component.pocsync.PocPatrolService;
import com.clougence.clouddm.console.web.component.pocsync.PocReleaseService;
import com.clougence.clouddm.console.web.component.pocsync.PocSyncDef;
import com.clougence.clouddm.console.web.component.pocsync.PocSyncService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.pocsync.PocSyncBindingFO;
import com.clougence.clouddm.console.web.model.fo.pocsync.PocSyncExecuteFO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolItemDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocPatrolRunDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseUnitTargetDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * Console surface for the standalone POC env sync feature. Mutations and execution are
 * additionally gated to primary account / maintainer inside the services.
 */
@RestController
@RequestMapping(DmControllerUrlPrefix.CONSOLE_PREFIX + "/pocSync")
public class PocSyncController {

    @Resource
    private PocSyncService   pocSyncService;
    @Resource
    private PocReleaseService pocReleaseService;
    @Resource
    private PocPatrolService pocPatrolService;

    // ==================== binding ====================

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/binding/list", method = RequestMethod.POST)
    public ResWebData<List<DmPocSyncBindingDO>> listBindings(HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocSyncService.listBindings(puid(request)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/binding/create", method = RequestMethod.POST)
    public ResWebData<DmPocSyncBindingDO> createBinding(@Valid @RequestBody PocSyncBindingFO fo, HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocSyncService.createBinding(puid(request), uid(request), fo));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/binding/update", method = RequestMethod.POST)
    public ResWebData<DmPocSyncBindingDO> updateBinding(@Valid @RequestBody PocSyncBindingFO fo, HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocSyncService.updateBinding(puid(request), uid(request), fo));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/binding/delete", method = RequestMethod.POST)
    public ResWebData<?> deleteBinding(@RequestBody PocSyncBindingFO fo, HttpServletRequest request) {
        if (fo == null || fo.getId() == null) {
            throw new IllegalArgumentException("id is required");
        }
        this.pocSyncService.deleteBinding(puid(request), uid(request), fo.getId());
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== project-group POC release ====================

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/list", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseDO>> listReleases(@RequestBody(required = false) PocSyncExecuteFO fo,
                                                         HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listReleases(puid(request),
            fo == null ? null : fo.getReleaseId(), fo == null ? null : fo.getProjectGroupId(),
            fo == null ? null : fo.getStatusScope(), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/stmts", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseStmtDO>> listReleaseStmts(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseId(), "releaseId");
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listStmts(puid(request), fo.getReleaseId(), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/units", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseUnitDO>> listReleaseUnits(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseStmtId(), "releaseStmtId");
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listUnits(puid(request), fo.getReleaseStmtId(), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/targets", method = RequestMethod.POST)
    public ResWebData<List<DmPocReleaseUnitTargetDO>> listReleaseTargets(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getUnitId(), "unitId");
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.listTargets(puid(request), fo.getUnitId(), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/stmt/retry", method = RequestMethod.POST)
    public ResWebData<Long> retryStmt(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseStmtId(), "releaseStmtId");
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.executeStmt(puid(request), uid(request), fo.getReleaseStmtId()));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/stmt/markApplied", method = RequestMethod.POST)
    public ResWebData<?> markStmtApplied(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseStmtId(), "releaseStmtId");
        this.pocReleaseService.skipStmt(puid(request), uid(request), fo.getReleaseStmtId(),
            PocSyncDef.STMT_APPLIED, fo.getRemark());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/stmt/ignore", method = RequestMethod.POST)
    public ResWebData<?> ignoreStmt(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseStmtId(), "releaseStmtId");
        this.pocReleaseService.skipStmt(puid(request), uid(request), fo.getReleaseStmtId(),
            PocSyncDef.STMT_IGNORED, fo.getRemark());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/execute", method = RequestMethod.POST)
    public ResWebData<Long> executeRelease(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        if (fo == null || (fo.getReleaseId() == null && fo.getProjectGroupId() == null)) {
            throw new IllegalArgumentException("releaseId or projectGroupId is required");
        }
        return ResWebDataUtils.buildSuccess(this.pocReleaseService.execute(puid(request), uid(request),
            fo.getReleaseId(), fo.getProjectGroupId()));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/pause", method = RequestMethod.POST)
    public ResWebData<?> pauseRelease(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getReleaseId(), "releaseId");
        this.pocReleaseService.pause(puid(request), uid(request), fo.getReleaseId());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/unit/update", method = RequestMethod.POST)
    public ResWebData<?> updateReleaseUnit(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getUnitId(), "unitId");
        this.pocReleaseService.updateUnit(puid(request), uid(request), fo.getUnitId(), fo.getSqlText());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/release/unit/delete", method = RequestMethod.POST)
    public ResWebData<?> deleteReleaseUnit(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getUnitId(), "unitId");
        this.pocReleaseService.deleteUnit(puid(request), uid(request), fo.getUnitId());
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== PROD -> POC patrol ====================

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/runs", method = RequestMethod.POST)
    public ResWebData<List<DmPocPatrolRunDO>> listPatrolRuns(@RequestBody(required = false) PocSyncExecuteFO fo,
                                                             HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.listRuns(puid(request), page(fo), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/runs/count", method = RequestMethod.POST)
    public ResWebData<Long> countPatrolRuns(HttpServletRequest request) {
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.countRuns(puid(request)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/bindings", method = RequestMethod.POST)
    public ResWebData<List<DmPocSyncBindingDO>> listPatrolBindings(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getRunId(), "runId");
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.listRunBindings(puid(request), fo.getRunId()));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/items", method = RequestMethod.POST)
    public ResWebData<List<DmPocPatrolItemDO>> listPatrolItems(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getRunId(), "runId");
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.listItems(puid(request), fo.getRunId(),
            fo.getBindingId(), page(fo), limit(fo)));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/items/count", method = RequestMethod.POST)
    public ResWebData<Long> countPatrolItems(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getRunId(), "runId");
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.countItems(puid(request), fo.getRunId(), fo.getBindingId()));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/alignSql", method = RequestMethod.POST)
    public ResWebData<String> buildPatrolAlignSql(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getRunId(), "runId");
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.buildAlignSql(puid(request), fo.getRunId(), fo.getBindingId()));
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/runNow", method = RequestMethod.POST)
    public ResWebData<Long> runPatrolNow(HttpServletRequest request) {
        long runId = this.pocPatrolService.startRun(puid(request), PocSyncDef.TRIGGER_MANUAL, uid(request), true);
        return ResWebDataUtils.buildSuccess(runId);
    }

    @RequestAuth(SecRoleAuthLabel.DM_QUERY_CONSOLE)
    @RequestMapping(value = "/patrol/stop", method = RequestMethod.POST)
    public ResWebData<String> stopPatrol(@RequestBody PocSyncExecuteFO fo, HttpServletRequest request) {
        requireId(fo == null ? null : fo.getRunId(), "runId");
        return ResWebDataUtils.buildSuccess(this.pocPatrolService.stopRun(puid(request), uid(request), fo.getRunId()));
    }

    private static String puid(HttpServletRequest request) {
        return (String) request.getAttribute(RdpUserService.PUID);
    }

    private static String uid(HttpServletRequest request) {
        return (String) request.getAttribute(RdpUserService.UID);
    }

    private static int limit(PocSyncExecuteFO fo) {
        return fo == null || fo.getLimit() == null ? 50 : fo.getLimit();
    }

    private static int page(PocSyncExecuteFO fo) {
        return fo == null || fo.getPage() == null ? 1 : fo.getPage();
    }

    private static void requireId(Long id, String name) {
        if (id == null) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}