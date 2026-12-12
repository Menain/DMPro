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
package com.clougence.clouddm.console.web.controller.openapi;

import java.util.List;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.constants.DmMcpI18nKey;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.global.mcp.McpApiProvider;
import com.clougence.clouddm.console.web.global.mcp.model.McpTool;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseDetailFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseLinkRegisterFO;
import com.clougence.clouddm.console.web.component.bridge.ReleasePublicLinkService;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseReturnFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketCommandFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketListFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketStmtFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerListFO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketStmtVO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketVO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerTicketVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.governance.GovOpenApiService;
import com.clougence.rdp.component.openapi.OpenApiSessionManager;

import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;

/**
 * Open API for governance db-change queries (P4).
 * <p>
 * Governance endpoints authenticated by OpenApiSessionManager (AK/SK); ledger reads also
 * accept the route-scoped DingTalk connector HMAC-SHA256 contract.
 * All methods use @RequestAuth(strategy=Ignore) per openapi convention (JwtInterceptor skips /api/open).
 * Structured access logging at entry point for external caller audit trail.
 */
@McpApiProvider
@RestController
@RequestMapping(value = DmControllerUrlPrefix.OPEN_API_PREFIX + "/dbchange")
@Slf4j
public class DbChangeOpenApi extends BasicApi {

    @Resource
    private com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionRecoveryService executionRecoveryService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/execution/verify", method = RequestMethod.POST)
    public ResWebData<?> verifyExecution(@RequestBody @Valid com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionVerifyFO fo,
                                        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        return ResWebDataUtils.buildSuccess(executionRecoveryService.verify(puid, uid, fo, true));
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/execution/recover", method = RequestMethod.POST)
    public ResWebData<?> recoverExecution(@RequestBody @Valid com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionRecoverFO fo,
                                         HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        return ResWebDataUtils.buildSuccess(executionRecoveryService.recover(puid, uid, fo, true));
    }

    @Resource
    private com.clougence.clouddm.console.web.service.governance.ProdReleaseService prodReleaseService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/confirm", method = RequestMethod.POST)
    public ResWebData<?> confirmRelease(@Valid @RequestBody DbChangeReleaseDetailFO fo, HttpServletRequest request) {
        prodReleaseService.confirmRelease((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo.getReleaseId());
        return ResWebDataUtils.buildSuccess();
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/execute", method = RequestMethod.POST)
    public ResWebData<?> executeRelease(@Valid @RequestBody DbChangeReleaseDetailFO fo, HttpServletRequest request) {
        prodReleaseService.executeRelease((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo.getReleaseId());
        return ResWebDataUtils.buildSuccess();
    }

    @Resource
    private ProjectOwnershipService ownershipService;

    @Resource
    private com.clougence.clouddm.console.web.service.dbpair.DbPairService dbPairService;

    @Resource
    private GovOpenApiService govOpenApiService;
    @Resource
    private ReleasePublicLinkService releasePublicLinkService;

    @Resource
    private com.clougence.clouddm.console.web.component.bridge.TicketSelectionPublicLinkService ticketSelectionPublicLinkService;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/ledger/preview", method = RequestMethod.POST)
    public com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerPreviewVO ledgerPreview(
            @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerPreviewFO fo,
            HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        return ticketSelectionPublicLinkService.create(puid, fo);
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/public-link/register", method = RequestMethod.POST)
    public ResWebData<String> registerReleaseLink(@RequestBody @Valid DbChangeReleaseLinkRegisterFO fo,
                                                   HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        return ResWebDataUtils.buildSuccess(releasePublicLinkService.register(puid, fo.getToken()));
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/ownership/list", method = RequestMethod.POST)
    public ResWebData<?> ownershipList() {
        return ResWebDataUtils.buildSuccess(ownershipService.dictionary());
    }

    /**
     * Read-only db-pair lookups so external callers can resolve {@code groups[].pairId} without
     * reading it off the console. Uses the same filter as submission (tenant boundary, enabled
     * status, ownership, PRE-side completeness), so a pair listed here is one submit accepts.
     */
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/pairs", method = RequestMethod.POST)
    public ResWebData<?> pairs(@RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbPairListFO fo,
                               HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        log.info("[DbChangeOpenApi] pairs projectId={}, projectGroupId={}, side={}", fo.getProjectId(),
            fo.getProjectGroupId(), fo.getSide());
        return ResWebDataUtils.buildSuccess(dbPairService.availablePairs(puid, fo.getSide(), fo.getProjectId(),
            fo.getProjectGroupId()));
    }

    // ==================== Interface A: tickets by dbName ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKETS)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets", method = RequestMethod.POST)
    public ResWebData<List<OpenDbChangeTicketVO>> tickets(@RequestBody @Valid DbChangeTicketListFO fo,
                                                           HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] tickets request id={}, uid={}, dbName={}, ticketType={}, executedOnly={}, page={}, size={}",
            requestId, uid, fo.getDbName(), fo.getTicketType(), fo.isExecutedOnly(), fo.getPage(), fo.getSize());

        List<OpenDbChangeTicketVO> result = govOpenApiService.listTickets(puid, uid, fo);
        log.info("[DbChangeOpenApi] tickets request id={}, result count={}", requestId, result.size());
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Interface B: statements by ticketId ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_STATEMENTS)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/statements", method = RequestMethod.POST)
    public ResWebData<OpenDbChangeTicketStmtVO> ticketStatements(@RequestBody @Valid DbChangeTicketStmtFO fo,
                                                                  HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketStatements request id={}, uid={}, ticketId={}",
            requestId, uid, fo.getTicketId());

        OpenDbChangeTicketStmtVO result = govOpenApiService.ticketStatements(puid, uid, fo);
        int groupCount = result != null && result.getGroups() != null ? result.getGroups().size() : 0;
        log.info("[DbChangeOpenApi] ticketStatements request id={}, ticketId={}, groups={}",
            requestId, fo.getTicketId(), groupCount);
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Interface C: release detail by releaseId ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_RELEASE)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/detail", method = RequestMethod.POST)
    public ResWebData<ProdReleaseDetailVO> releaseDetail(@RequestBody @Valid DbChangeReleaseDetailFO fo,
                                                          HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseDetail request id={}, uid={}, releaseId={}",
            requestId, uid, fo.getReleaseId());

        ProdReleaseDetailVO result = govOpenApiService.releaseDetail(puid, uid, fo);
        int stmtGroupCount = result != null && result.getStmtGroups() != null ? result.getStmtGroups().size() : 0;
        log.info("[DbChangeOpenApi] releaseDetail request id={}, releaseId={}, stmtGroups={}",
            requestId, fo.getReleaseId(), stmtGroupCount);
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Interface D: release return (external withdrawal sync) ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_RELEASE_RETURN)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/return", method = RequestMethod.POST)
    public ResWebData<?> releaseReturn(@RequestBody @Valid DbChangeReleaseReturnFO fo,
                                        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseReturn request id={}, uid={}, releaseId={}, releaseNo={}",
            requestId, uid, fo.getReleaseId(), fo.getReleaseNo());

        govOpenApiService.returnRelease(puid, uid, fo);

        log.info("[DbChangeOpenApi] releaseReturn request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Commands: approve / reject / cancel ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_APPROVE)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/approve", method = RequestMethod.POST)
    public ResWebData<?> ticketApprove(@RequestBody @Valid DbChangeTicketCommandFO fo,
                                       HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketApprove request id={}, uid={}, ticketId={}, approver={}, externalFlowId={}",
            requestId, uid, fo.getTicketId(), fo.getApprover(), fo.getExternalFlowId());

        govOpenApiService.approveTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketApprove request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_REJECT)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/reject", method = RequestMethod.POST)
    public ResWebData<?> ticketReject(@RequestBody @Valid DbChangeTicketCommandFO fo,
                                      HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketReject request id={}, uid={}, ticketId={}, approver={}, externalFlowId={}",
            requestId, uid, fo.getTicketId(), fo.getApprover(), fo.getExternalFlowId());

        govOpenApiService.rejectTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketReject request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_CANCEL)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/cancel", method = RequestMethod.POST)
    public ResWebData<?> ticketCancel(@RequestBody @Valid DbChangeTicketCommandFO fo,
                                      HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketCancel request id={}, uid={}, ticketId={}, approver={}, externalFlowId={}",
            requestId, uid, fo.getTicketId(), fo.getApprover(), fo.getExternalFlowId());

        govOpenApiService.cancelTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketCancel request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Command: return ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_RETURN)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/return", method = RequestMethod.POST)
    public ResWebData<?> ticketReturn(@RequestBody @Valid DbChangeTicketCommandFO fo,
                                      HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketReturn request id={}, uid={}, ticketId={}, reason={}",
            requestId, uid, fo.getTicketId(), fo.getReason());

        govOpenApiService.returnTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketReturn request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Command: execute ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_EXECUTE)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/execute", method = RequestMethod.POST)
    public ResWebData<?> ticketExecute(@RequestBody @Valid DbChangeTicketCommandFO fo,
                                       HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketExecute request id={}, uid={}, ticketId={}",
            requestId, uid, fo.getTicketId());

        govOpenApiService.executeTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketExecute request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Command: submit ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_SUBMIT)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/submit", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketSubmitVO> ticketSubmit(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketSubmitFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketSubmit request id={}, uid={}, ownerAccount={}, ticketType={}, groupCount={}",
            requestId, uid, fo.getOwnerAccount(), fo.getTicketType(),
            fo.getGroups() != null ? fo.getGroups().size() : 0);

        com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketSubmitVO result =
            govOpenApiService.submitTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketSubmit request id={}, ticketId={}, ticketStatus={}",
            requestId, result.getTicketId(), result.getTicketStatus());
        return ResWebDataUtils.buildSuccess(result);
    }

    @Resource
    private com.clougence.clouddm.console.web.service.govticket.GovSubmissionService submissions;

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/retryChecks", method = RequestMethod.POST)
    public ResWebData<?> retryTicketChecks(
        @Valid @RequestBody com.clougence.clouddm.console.web.model.fo.govticket.GovTicketV2TicketIdFO fo,
        HttpServletRequest request) {
        submissions.retryChecks((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo.getTicketId(), true);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Command: resubmit ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_RESUBMIT)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/resubmit", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketSubmitVO> ticketResubmit(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketResubmitFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketResubmit request id={}, uid={}, ticketId={}, groupCount={}",
            requestId, uid, fo.getTicketId(),
            fo.getGroups() != null ? fo.getGroups().size() : 0);

        com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketSubmitVO result =
            govOpenApiService.resubmitTicket(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketResubmit request id={}, ticketId={}, ticketStatus={}",
            requestId, result.getTicketId(), result.getTicketStatus());
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Command: releases/create ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_RELEASE_CREATE)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/create", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateVO> releaseCreate(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseCreate request id={}, uid={}, creatorAccount={}, ticketCount={}, skipOutbound={}",
            requestId, uid, fo.getCreatorAccount(),
            fo.getTicketIds() != null ? fo.getTicketIds().size() : 0, fo.getSkipOutbound());

        com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateVO result =
            govOpenApiService.createRelease(puid, uid, fo);

        log.info("[DbChangeOpenApi] releaseCreate request id={}, releaseId={}, releaseNo={}",
            requestId, result.getReleaseId(), result.getReleaseNo());
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Command: releases/create-with-approval ====================

    /**
     * User-facing create: same merge validation as {@code /releases/create}, but starts the
     * approval flow instead of assuming it already exists. For an External-channel environment
     * this fires the DingTalk bridge outbound hook (same as the console 转发布单 button);
     * {@code skipOutbound} in the request body is ignored on this entry.
     */
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/create-with-approval", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateVO> releaseCreateWithApproval(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseCreateWithApproval request id={}, uid={}, creatorAccount={}, ticketCount={}",
            requestId, uid, fo.getCreatorAccount(),
            fo.getTicketIds() != null ? fo.getTicketIds().size() : 0);

        com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateVO result =
            govOpenApiService.createReleaseWithApproval(puid, uid, fo);

        log.info("[DbChangeOpenApi] releaseCreateWithApproval request id={}, releaseId={}, releaseNo={}",
            requestId, result.getReleaseId(), result.getReleaseNo());
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Command: releases/cancel-with-approval ====================

    /**
     * User-facing cancellation for a release whose approval flow was started by DBMS
     * ({@code /releases/create-with-approval}): local termination PLUS a best-effort DingTalk
     * {@code flows/cancel}. The inbound {@code /tickets/cancel} command is unchanged — it
     * assumes the external engine already revoked the flow on its side (echo isolation).
     */
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/cancel-with-approval", method = RequestMethod.POST)
    public ResWebData<?> releaseCancelWithApproval(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCancelFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseCancelWithApproval request id={}, uid={}, releaseId={}",
            requestId, uid, fo.getReleaseId());

        govOpenApiService.cancelReleaseWithApproval(puid, uid, fo);

        log.info("[DbChangeOpenApi] releaseCancelWithApproval request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    @Resource
    private com.clougence.clouddm.console.web.component.bridge.ReleaseSelectionCreateService releaseSelectionCreateService;

    /** Command authentication uses the existing AK/SK channel; connector HMAC cannot create releases. */
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/create-by-token", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateByTokenVO> releaseCreateByToken(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateByTokenFO fo,
        HttpServletRequest request) {
        var result = releaseSelectionCreateService.create((String) request.getAttribute(RdpUserService.PUID),
            (String) request.getAttribute(RdpUserService.UID), fo);
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Command: releases/resubmit ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_RELEASE_RESUBMIT)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/releases/resubmit", method = RequestMethod.POST)
    public ResWebData<?> releaseResubmit(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseResubmitFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] releaseResubmit request id={}, uid={}, releaseId={}, ticketCount={}",
            requestId, uid, fo.getReleaseId(),
            fo.getTicketIds() != null ? fo.getTicketIds().size() : 0);

        govOpenApiService.resubmitRelease(puid, uid, fo);

        log.info("[DbChangeOpenApi] releaseResubmit request id={}, completed", requestId);
        return ResWebDataUtils.buildSuccess();
    }

    // ==================== Read: tickets/detail ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_TICKET_DETAIL)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/tickets/detail", method = RequestMethod.POST)
    public ResWebData<com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketDetailVO> ticketDetail(
        @RequestBody @Valid com.clougence.clouddm.console.web.model.fo.openapi.DbChangeTicketDetailFO fo,
        HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        log.info("[DbChangeOpenApi] ticketDetail request id={}, uid={}, ticketId={}",
            requestId, uid, fo.getTicketId());

        com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeTicketDetailVO result =
            govOpenApiService.ticketDetail(puid, uid, fo);

        log.info("[DbChangeOpenApi] ticketDetail request id={}, ticketId={}, found={}",
            requestId, fo.getTicketId(), result != null);
        return ResWebDataUtils.buildSuccess(result);
    }

    // ==================== Read: ledger/list (ding-bridge R5, path 1 entry) ====================

    @McpTool(DmMcpI18nKey.M_DBCHANGE_LEDGER_LIST)
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/ledger/list", method = RequestMethod.POST)
    public Object ledgerList(@RequestBody @Valid DbChangeLedgerListFO fo,
                                                                    HttpServletRequest request,
                                                                    jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);

        if (Boolean.TRUE.equals(request.getAttribute(
                com.clougence.rdp.component.openapi.DingOaLedgerAuthenticator.AUTHENTICATED_ATTRIBUTE))) {
            log.info("[LedgerQuery] requestId={}, stage=received, uid={}, params={}, body={}", requestId, uid,
                com.clougence.clouddm.console.web.global.handler.RequestLogContext.parameters(request),
                com.clougence.clouddm.console.web.global.handler.RequestLogContext.body(request));
            var options = govOpenApiService.ledgerOptionsOpen(puid, uid, fo);
            log.info("[LedgerQuery] requestId={}, stage=completed, count={}", requestId, options.keyList().size());
            return options;
        }

        log.info("[DbChangeOpenApi] ledgerList request id={}, uid={}, ticketType={}, promoted={}, pageNum={}, pageSize={}",
            requestId, uid, fo.getTicketType(), fo.getPromoted(), fo.getPageNum(), fo.getPageSize());

        List<OpenDbChangeLedgerTicketVO> result = govOpenApiService.ledgerListOpen(puid, uid, fo);

        log.info("[DbChangeOpenApi] ledgerList request id={}, result count={}", requestId, result.size());
        return ResWebDataUtils.buildSuccess(result);
    }

    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/ledger/list", method = RequestMethod.GET)
    public Object ledgerListGet(
            @Valid @org.springframework.web.bind.annotation.ModelAttribute DbChangeLedgerListFO fo,
            HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response) {
        return ledgerList(fo, request, response);
    }

    // ==================== Command: ownership/correct ====================

    /**
     * Correct project ownership of a ledger-eligible ticket. Shares the console ledger rules:
     * PRE_DDL FINISHED with all statements SUCCESS, or PROD_DML WAIT_RELEASE with all statements
     * PENDING; the ticket must not be merged into a release. The caller must be the ticket owner,
     * the primary account, or a maintainer. {@code currentProjectGroupId} is an optimistic guard.
     */
    @RequestAuth(strategy = RequestAuth.AuthStrategy.Ignore)
    @RequestMapping(value = "/ownership/correct", method = RequestMethod.POST)
    public ResWebData<?> correctOwnership(@Valid @RequestBody com.clougence.clouddm.console.web.model.fo.ownership.OwnershipCorrectFO fo,
                                          HttpServletRequest request) {
        String puid = (String) request.getAttribute(RdpUserService.PUID);
        String uid = (String) request.getAttribute(RdpUserService.UID);
        String requestId = (String) request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);
        boolean administrator = puid.equals(uid) || Boolean.TRUE.equals(request.getAttribute(RdpUserService.IS_MAINTAINER));

        log.info("[DbChangeOpenApi] correctOwnership request id={}, uid={}, ticketId={}, currentProjectGroupId={}, projectGroupId={}",
            requestId, uid, fo.getTicketId(), fo.getCurrentProjectGroupId(), fo.getProjectGroupId());
        govOpenApiService.correctOwnership(puid, uid, administrator, fo);
        return ResWebDataUtils.buildSuccess();
    }
}
