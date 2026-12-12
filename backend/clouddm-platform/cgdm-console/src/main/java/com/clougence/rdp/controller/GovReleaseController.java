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
package com.clougence.rdp.controller;

import static com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel.GOV_ROUTE_OVERRIDE;
import static com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel.GOV_SCHEMA_GATE_OVERRIDE;

import java.util.List;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.component.governance.GovRouteOverrideService;
import com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpMsgKeys;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseDetailFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseListFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCancelFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseResubmitFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnStmtFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseRetryStmtFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseStmtUnitsFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.RouteOverrideGrantFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.RouteOverrideListFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.SchemaGateOverrideGrantFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.SchemaGateOverrideListFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.SchemaGateOverrideRevokeFO;
import com.clougence.clouddm.console.web.model.vo.DmPageVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseListVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.RouteOverrideVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.SchemaGateOverrideVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.clouddm.platform.dal.model.monitor.AuditType;
import com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel;
import com.clougence.rdp.service.RdpOpAuditService;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;

/**
 * Production release controller — create (RefAnyOnes), list/detail (RefAnyOnes + tenant filter),
 * retryStmt/returnStmt (RefPrimaryOrMaintainer — processing side only), override grant/list/revoke
 * (GOV_SCHEMA_GATE_OVERRIDE — ADR-011 governed schema-gate override, actually wired here +
 * releaseDetail.vue myAuth gating, heeding the PROD_PROMOTE "defined but never enforced" precedent),
 * route override grant/list (GOV_ROUTE_OVERRIDE — ADR-013 M3 governed route override, isolated
 * from the schema-gate override, same wiring discipline).
 */
@RestController
@RequestMapping(value = DmControllerUrlPrefix.CONSOLE_PREFIX)
@Slf4j
public class GovReleaseController {

    @Resource
    private ProdReleaseService prodReleaseService;
    @Resource
    private SchemaGateOverrideService schemaGateOverrideService;
    @Resource
    private GovRouteOverrideService govRouteOverrideService;
    @Resource
    private RdpOpAuditService rdpOpAuditService;

    @Resource
    private com.clougence.clouddm.console.web.service.approval.ApprovalControlService approvalControlService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/create", method = RequestMethod.POST)
    public ResWebData<?> create(@Valid @RequestBody ProdReleaseCreateFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        long releaseId = prodReleaseService.createRelease(puid, uid, fo);
        return ResWebDataUtils.buildSuccess(releaseId);
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/list", method = RequestMethod.POST)
    public ResWebData<?> list(@RequestBody ProdReleaseListFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        DmPageVO<ProdReleaseListVO> data = prodReleaseService.listReleases(
            puid, fo != null ? fo.getStatus() : null,
            fo != null ? fo.getDays() : null,
            fo != null ? fo.getFinished() : null,
            fo != null ? fo.getPage() : 1, fo != null ? fo.getSize() : 20);
        return ResWebDataUtils.buildSuccess(data);
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/detail", method = RequestMethod.POST)
    public ResWebData<?> detail(@Valid @RequestBody ProdReleaseDetailFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        boolean includeSql = fo.getIncludeSql() == null || fo.getIncludeSql();
        boolean includePreview = fo.getIncludePreview() == null || fo.getIncludePreview();
        ProdReleaseDetailVO data = prodReleaseService.getDetail(puid, fo.getReleaseId(), includeSql, includePreview);
        if (data.getApprovalId() != null && data.getApprovalId() > 0) {
            var query = new com.clougence.clouddm.console.web.model.fo.ticket.RdpQueryTicketDetailFO();
            query.setTicketId(data.getApprovalId());
            query.setRefreshCache(false);
            data.setApprovalProgress(approvalControlService.queryTicketBaseInfo(puid,
                (String) request.getAttribute(RdpUserService.UID), query));
        }
        return ResWebDataUtils.buildSuccess(data);
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/stmtUnits", method = RequestMethod.POST)
    public ResWebData<?> stmtUnits(@Valid @RequestBody ProdReleaseStmtUnitsFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        return ResWebDataUtils.buildSuccess(prodReleaseService.getStmtUnits(puid, fo.getReleaseId(), fo.getStmtId()));
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/execute", method = RequestMethod.POST)
    public ResWebData<?> execute(@Valid @RequestBody ProdReleaseDetailFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        boolean administrator = puid != null && uid != null
            && (puid.equals(uid) || Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER)));
        ProdReleaseDetailVO detail = prodReleaseService.getDetail(puid, fo.getReleaseId(), false, false);
        boolean applicant = detail != null && uid != null && uid.equals(detail.getCreatorUid());
        if (!administrator && !applicant) {
            throw new ErrorMessageException("Only the release applicant or an administrator may execute the release");
        }
        if (applicant && !administrator) {
            boolean modifiedWaitExec = "APPROVED".equals(detail.getStatus())
                && detail.getEvents() != null && !detail.getEvents().isEmpty()
                && "RELEASE_REVISION_SUBMITTED".equals(
                    detail.getEvents().get(detail.getEvents().size() - 1).getEventType())
                && "APPROVED".equals(detail.getEvents().get(detail.getEvents().size() - 1).getToStatus())
                && detail.getStmtGroups() != null
                && detail.getStmtGroups().stream().flatMap(group -> group.getStmts().stream())
                    .noneMatch(stmt -> "FAILED".equals(stmt.getExecStatus()) || "REVISION".equals(stmt.getExecStatus()));
            if (!modifiedWaitExec) {
                throw new ErrorMessageException("Release is not waiting for execution after revision");
            }
        }
        prodReleaseService.executeRelease(puid, uid, fo.getReleaseId());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/forceRecover", method = RequestMethod.POST)
    public ResWebData<?> forceRecover(@Valid @RequestBody ProdReleaseDetailFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        boolean administrator = puid != null && uid != null
            && (puid.equals(uid) || Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER)));
        if (!administrator) throw new ErrorMessageException("Only the primary account or a maintainer may recover a release");
        prodReleaseService.forceRecoverRelease(puid, uid, fo.getReleaseId(), "Administrator forced recovery");
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefPrimaryOrMaintainer)
    @RequestMapping(value = "/govrelease/adminRepair", method = RequestMethod.POST)
    public ResWebData<?> adminRepair(@Valid @RequestBody com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseAdminRepairFO fo,
                                     HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String reason = fo.getReason().trim();
        if (fo.getStmtId() != null) {
            prodReleaseService.adminRepairStmt(puid, uid, fo.getStmtId(), fo.getAction(), reason);
        } else if (fo.getReleaseId() == null) {
            throw new ErrorMessageException("releaseId or stmtId is required");
        } else if ("RETRY".equals(fo.getAction())) {
            prodReleaseService.adminRetryRelease(puid, uid, fo.getReleaseId(), reason);
        } else {
            prodReleaseService.adminFinishRelease(puid, uid, fo.getReleaseId(), fo.getAction(), reason);
        }
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefPrimaryOrMaintainer)
    @RequestMapping(value = "/govrelease/retryStmt", method = RequestMethod.POST)
    public ResWebData<?> retryStmt(@Valid @RequestBody ProdReleaseRetryStmtFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        prodReleaseService.retryReleaseStmt(puid, uid, fo.getStmtId());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/returnStmt", method = RequestMethod.POST)
    public ResWebData<?> returnStmt(@Valid @RequestBody ProdReleaseReturnStmtFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        prodReleaseService.returnStmt(puid, uid, fo);
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel.RDP_WORKER_ORDER_REQUEST)
    @RequestMapping(value = "/govrelease/reviseStmt", method = RequestMethod.POST)
    public ResWebData<?> reviseStmt(
            @Valid @RequestBody com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReviseStmtFO fo,
            HttpServletRequest request) {
        prodReleaseService.reviseReleaseStmt((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo);
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/return", method = RequestMethod.POST)
    public ResWebData<?> returnRelease(@Valid @RequestBody ProdReleaseReturnFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        // Manual fallback for administrators; applicant withdrawals arrive through the open API.
        boolean administrator = puid != null && uid != null
            && (puid.equals(uid) || Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER)));
        if (!administrator) {
            throw new ErrorMessageException(I18nRdpMsgKeys.GOV_RELEASE_RETURN_ADMIN_ONLY.name(),
                DmI18nUtils.getMessage(I18nRdpMsgKeys.GOV_RELEASE_RETURN_ADMIN_ONLY));
        }
        prodReleaseService.returnRelease(puid, uid, fo.getReleaseId(), fo.getReason());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/resubmit", method = RequestMethod.POST)
    public ResWebData<?> resubmit(@Valid @RequestBody ProdReleaseResubmitFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        boolean isMaintainer = Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER));
        prodReleaseService.resubmitRelease(puid, uid, isMaintainer, fo);
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.RefAnyOnes)
    @RequestMapping(value = "/govrelease/cancel", method = RequestMethod.POST)
    public ResWebData<?> cancelRelease(@Valid @RequestBody ProdReleaseCancelFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        boolean isMaintainer = Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER));
        prodReleaseService.cancelRelease(puid, uid, isMaintainer, fo.getReleaseId(), fo.getReason());
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== ADR-011 governed schema-gate override ====================
    // Dedicated label (GOV_SCHEMA_GATE_OVERRIDE, tag=DBA) on ALL THREE endpoints — the
    // "define but never wire" PROD_PROMOTE precedent is explicitly heeded. Tenant check
    // (puid == release.primaryUid) lives in the service; grant/revoke additionally carry a
    // SecurityLevel.HIGH operation audit (new AuditTypes). Hash drift is NOT overridable —
    // the override covers exactly the PRECHECK/DIFF schema gate classes.

    @RequestAuth(GOV_SCHEMA_GATE_OVERRIDE)
    @RequestMapping(value = "/govrelease/overrideGrant", method = RequestMethod.POST)
    public ResWebData<?> overrideGrant(@Valid @RequestBody SchemaGateOverrideGrantFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        long overrideId = schemaGateOverrideService.grant(puid, uid, fo);
        // C8 M2 chain columns (design D3 matrix): release binding + explicit CONSOLE (UI grant)
        rdpOpAuditService.logAndAddOperationAudit(puid, uid, request.getRequestURI(), request.getRemoteAddr(),
            fo.getReleaseId(), fo, SecurityLevel.HIGH, AuditType.GOV_SCHEMA_GATE_OVERRIDE_GRANT,
            ResourceType.PURE_URL, "release:" + fo.getReleaseId(),
            com.clougence.rdp.service.model.AuditChainMO.ofRelease(fo.getReleaseId(), null,
                com.clougence.clouddm.platform.dal.model.monitor.AuditChannel.CONSOLE));
        return ResWebDataUtils.buildSuccess(overrideId);
    }

    @RequestAuth(GOV_SCHEMA_GATE_OVERRIDE)
    @RequestMapping(value = "/govrelease/overrideList", method = RequestMethod.POST)
    public ResWebData<?> overrideList(@Valid @RequestBody SchemaGateOverrideListFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        List<SchemaGateOverrideVO> data = schemaGateOverrideService.list(puid, fo.getReleaseId());
        return ResWebDataUtils.buildSuccess(data);
    }

    @RequestAuth(GOV_SCHEMA_GATE_OVERRIDE)
    @RequestMapping(value = "/govrelease/overrideRevoke", method = RequestMethod.POST)
    public ResWebData<?> overrideRevoke(@Valid @RequestBody SchemaGateOverrideRevokeFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        // C8 M2: revoke returns the row's releaseId (already loaded by the tenant check — zero
        // extra SELECT, red line 4) for the audit release_id column
        long releaseId = schemaGateOverrideService.revoke(puid, uid, fo.getId());
        rdpOpAuditService.logAndAddOperationAudit(puid, uid, request.getRequestURI(), request.getRemoteAddr(),
            fo.getId(), fo, SecurityLevel.HIGH, AuditType.GOV_SCHEMA_GATE_OVERRIDE_REVOKE,
            ResourceType.PURE_URL, "override:" + fo.getId(),
            com.clougence.rdp.service.model.AuditChainMO.ofRelease(releaseId, null,
                com.clougence.clouddm.platform.dal.model.monitor.AuditChannel.CONSOLE));
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== ADR-013 M3 governed route override ====================
    // Dedicated label (GOV_ROUTE_OVERRIDE, tag=DBA) on BOTH endpoints — the "define but never
    // wire" PROD_PROMOTE precedent is explicitly heeded (the C4 override block's twin). Tenant
    // check (puid == release.primaryUid) + stmt ownership live in the service; the grant carries
    // a SecurityLevel.HIGH operation audit (the consumption writes its own HIGH audit row in the
    // GRANTOR's name inside findAndConsume). PLAN DRIFT and TEXT HASH DRIFT are NOT overridable
    // — this override covers exactly the two route-block classes (DML_BATCH unsupported ∨ GHOST
    // capability failure), fully isolated from the C4 schema-gate override (裁决 4). No revoke
    // endpoint — the design D8 column set has no revoke face (a grant lives until consume/expiry).

    @RequestAuth(GOV_ROUTE_OVERRIDE)
    @RequestMapping(value = "/govrelease/routeOverrideGrant", method = RequestMethod.POST)
    public ResWebData<?> routeOverrideGrant(@Valid @RequestBody RouteOverrideGrantFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        long overrideId = govRouteOverrideService.create(puid, uid, fo);
        // C8 M2 chain columns (design D3 matrix): release binding + explicit CONSOLE (UI grant)
        rdpOpAuditService.logAndAddOperationAudit(puid, uid, request.getRequestURI(), request.getRemoteAddr(),
            fo.getReleaseId(), fo, SecurityLevel.HIGH, AuditType.GOV_ROUTE_OVERRIDE_GRANT,
            ResourceType.PURE_URL, "release:" + fo.getReleaseId(),
            com.clougence.rdp.service.model.AuditChainMO.ofRelease(fo.getReleaseId(), null,
                com.clougence.clouddm.platform.dal.model.monitor.AuditChannel.CONSOLE));
        return ResWebDataUtils.buildSuccess(overrideId);
    }

    @RequestAuth(GOV_ROUTE_OVERRIDE)
    @RequestMapping(value = "/govrelease/routeOverrideList", method = RequestMethod.POST)
    public ResWebData<?> routeOverrideList(@Valid @RequestBody RouteOverrideListFO fo, HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        List<RouteOverrideVO> data = govRouteOverrideService.list(puid, fo.getReleaseId());
        return ResWebDataUtils.buildSuccess(data);
    }
}
