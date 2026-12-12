package com.clougence.clouddm.console.web.component.bridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateByTokenFO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseCreateFO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateByTokenVO;
import com.clougence.clouddm.console.web.service.governance.GovOpenApiService;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmReleaseSelectionCreateMapper;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmReleaseSelectionCreateDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Atomic creation and durable replay for DingTalk-originated production releases. */
@Service
@Slf4j
public class ReleaseSelectionCreateService {
    @Resource private TicketSelectionPublicLinkService ticketSelectionPublicLinkService;
    @Resource private GovOpenApiService govOpenApiService;
    @Resource private DmReleaseSelectionCreateMapper receiptMapper;
    @Resource private ReleasePublicLinkService releasePublicLinkService;

    @Transactional(rollbackFor = Throwable.class)
    public OpenDbChangeReleaseCreateByTokenVO create(String puid, String uid, DbChangeReleaseCreateByTokenFO fo) {
        if (StringUtils.isBlank(puid) || StringUtils.isBlank(uid)) {
            throw new ErrorMessageException("Authenticated service account is required");
        }
        if (fo == null || fo.getSelectionToken() == null
                || !fo.getSelectionToken().matches("[A-Za-z0-9]{16}")
                || StringUtils.isBlank(fo.getExternalFlowId()) || fo.getExternalFlowId().length() > 256
                || "null".equalsIgnoreCase(fo.getExternalFlowId().trim()) || fo.getExecutionMode() == null) {
            throw new ErrorMessageException("selectionToken, externalFlowId and executionMode are required and must be valid");
        }
        String flowId = fo.getExternalFlowId().trim();
        String dingtalkUserId = StringUtils.trimToEmpty(fo.getDingtalkUserId());
        String resolvedApplicantAccount = StringUtils.isNotBlank(dingtalkUserId)
            ? StringUtils.trimToEmpty(govOpenApiService.resolveDingtalkApplicantAccount(puid, dingtalkUserId))
            : StringUtils.trimToEmpty(fo.getCreatorAccount());
        if (StringUtils.isNotBlank(dingtalkUserId) && StringUtils.isBlank(resolvedApplicantAccount)) {
            log.warn("[ReleaseSelection] requestId={}, stage=applicant_mapping_fallback, puid={}, dingtalkUserIdHash={}",
                org.slf4j.MDC.get("requestId"), puid, hash(dingtalkUserId).substring(0, 12));
        }
        String tokenHash = hash(fo.getSelectionToken());
        var candidate = new DmReleaseSelectionCreateDO();
        candidate.setRequestKey(hash(JsonUtils.toJson(List.of(puid, flowId))));
        candidate.setPrimaryUid(puid);
        candidate.setExternalFlowId(flowId);
        candidate.setTokenHash(tokenHash);
        candidate.setRequestHash(hash(JsonUtils.toJson(Arrays.asList(tokenHash, fo.getExecutionMode().name(),
            dingtalkUserId, StringUtils.trimToEmpty(fo.getCreatorAccount()), StringUtils.trimToEmpty(fo.getTitle()),
            StringUtils.trimToEmpty(fo.getChangeDesc())))));
        log.info("[ReleaseSelection] requestId={}, stage=create_requested, puid={}, uid={}, externalFlowId={}, executionMode={}",
            org.slf4j.MDC.get("requestId"), puid, uid, com.clougence.clouddm.console.web.global.handler.RequestLogContext.text(flowId), fo.getExecutionMode());
        // Uniqueness on request and token serializes retries and prohibits another flow binding this token.
        // Reservation, source locks, snapshots and receipt all commit or roll back together.
        receiptMapper.reserve(candidate);
        var receipt = receiptMapper.lockByRequestKey(candidate.getRequestKey());
        if (receipt == null || !Objects.equals(receipt.getPrimaryUid(), puid)
                || !Objects.equals(receipt.getExternalFlowId(), flowId)
                || !Objects.equals(receipt.getTokenHash(), tokenHash)
                || !Objects.equals(receipt.getRequestHash(), candidate.getRequestHash())) {
            throw new ErrorMessageException("Release creation conflict: token belongs to another flow or this flow's request has changed");
        }
        // Replay before checking preview expiry or current ledger occupancy.
        if (receipt.getReleaseId() != null) {
            log.info("[ReleaseSelection] requestId={}, stage=reused, externalFlowId={}, releaseId={}, approvalId={}",
                org.slf4j.MDC.get("requestId"), com.clougence.clouddm.console.web.global.handler.RequestLogContext.text(flowId), receipt.getReleaseId(), receipt.getApprovalId());
            return response("EXISTING", receipt);
        }
        var grant = ticketSelectionPublicLinkService.resolveForRelease(puid, fo.getSelectionToken());
        var create = new DbChangeReleaseCreateFO();
        create.setTicketIds(grant.ticketIds());
        // Prefer the DingTalk applicant mapping; an empty value intentionally lets the
        // OpenAPI service use the authenticated opsUser as a reliable fallback.
        create.setCreatorAccount(resolvedApplicantAccount);
        create.setTitle(StringUtils.trimToEmpty(fo.getTitle()));
        create.setChangeDesc(StringUtils.trimToEmpty(fo.getChangeDesc()));
        create.setExecutionMode(fo.getExecutionMode());
        create.setSkipOutbound(true);
        // The selection token is the same link the approver already opened: bind it to this
        // release instead of allocating a second token.
        create.setPublicLinkToken(fo.getSelectionToken());
        var result = govOpenApiService.createRelease(puid, uid, create);
        if (result == null || result.getReleaseId() == null || result.getTicketId() == null) {
            throw new IllegalStateException("Release creation did not return its release and approval IDs");
        }
        receipt.setReleaseId(result.getReleaseId());
        receipt.setApprovalId(result.getTicketId());
        receipt.setReleaseNo(result.getReleaseNo());
        receipt.setSourceTicketIdsJson(JsonUtils.toJson(grant.ticketIds()));
        if (receiptMapper.complete(receipt) != 1) throw new IllegalStateException("Release creation receipt could not be saved");
        log.info("[ReleaseSelection] requestId={}, stage=create_prepared, externalFlowId={}, releaseId={}, approvalId={}, sourceTicketIds={}",
            org.slf4j.MDC.get("requestId"), com.clougence.clouddm.console.web.global.handler.RequestLogContext.text(flowId), receipt.getReleaseId(), receipt.getApprovalId(), grant.ticketIds());
        return response("CREATED", receipt);
    }

    private OpenDbChangeReleaseCreateByTokenVO response(String result, DmReleaseSelectionCreateDO receipt) {
        String releaseLink = null;
        if (receipt.getReleaseId() != null) {
            try {
                releaseLink = releasePublicLinkService.ensureLink(receipt.getReleaseId());
            } catch (Exception e) {
                log.warn("[ReleaseSelection] ensure public link failed for release {}", receipt.getReleaseId(), e);
            }
        }
        return new OpenDbChangeReleaseCreateByTokenVO(result, receipt.getReleaseId(), receipt.getReleaseNo(),
            receipt.getApprovalId(), List.copyOf(Arrays.asList(JsonUtils.toObj(receipt.getSourceTicketIdsJson(), Long[].class))),
            releaseLink);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
