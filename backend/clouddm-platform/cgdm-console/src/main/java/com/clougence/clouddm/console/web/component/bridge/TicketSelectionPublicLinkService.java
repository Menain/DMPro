package com.clougence.clouddm.console.web.component.bridge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.governance.RiskLevel;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerPreviewFO;
import com.clougence.clouddm.console.web.model.fo.ownership.OwnershipFilterFO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerPreviewVO;
import com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO;
import com.clougence.clouddm.console.web.service.governance.GovLedgerService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import lombok.extern.slf4j.Slf4j;

/** Persistent three-day links deduplicated only by the normalized ticket ID set. */
@Service
@Slf4j
public class TicketSelectionPublicLinkService {
    private static final long TTL = Duration.ofDays(3).toMillis();
    private static final SecureRandom RANDOM = new SecureRandom();
    @Resource private ApprovalDal approvalDal;
    @Resource private TicketDbStmtDal ticketDbStmtDal;
    @Resource private GovLedgerService govLedgerService;
    @Resource private SystemDal systemDal;
    @Resource private com.clougence.clouddm.platform.dal.mapper.approval.DmTicketSelectionLinkMapper linkMapper;

    public record Grant(String puid, List<Long> ticketIds, long expiresAt) {}

    public OpenDbChangeLedgerPreviewVO create(String puid, DbChangeLedgerPreviewFO fo) {
        requireIds(fo.getTicketIds());
        List<Long> ids = fo.getTicketIds().stream().sorted().toList();
        Map<Long, DmApprovalDO> tickets = load(puid, ids);
        String risk = aggregate(ids.stream().map(tickets::get).toList());
        String baseUrl = publicBaseUrl();
        String selectionHash = hash(JsonUtils.toJson(ids));
        var link = linkMapper.queryBySelection(selectionHash);
        boolean reused = link != null;
        if (link == null) {
            Long groupId = tickets.get(ids.get(0)).getProjectGroupId();
            if (groupId == null || tickets.values().stream().anyMatch(t -> !Objects.equals(groupId, t.getProjectGroupId()))) {
                throw new ErrorMessageException("Selected tickets must belong to the same project group");
            }
            OwnershipFilterFO filter = new OwnershipFilterFO();
            filter.setProjectGroupId(groupId);
            var candidates = govLedgerService.list(puid, filter).stream().filter(row -> !row.isPromoted())
                .map(row -> row.getTicketId()).collect(java.util.stream.Collectors.toSet());
            if (!candidates.containsAll(ids)) throw new ErrorMessageException("Selected tickets are no longer available in the ledger; refresh and reselect");
            byte[] random = new byte[32]; RANDOM.nextBytes(random);
            String generated = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
            var candidate = new com.clougence.clouddm.platform.dal.model.approval.DmTicketSelectionLinkDO();
            candidate.setSelectionHash(selectionHash);
            candidate.setPrimaryUid(puid);
            candidate.setTicketIdsJson(JsonUtils.toJson(ids));
            candidate.setTokenHash(hash(generated));
            candidate.setTokenCipher(com.clougence.clouddm.api.common.crypt.CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(generated));
            candidate.setExpireAt(new java.util.Date(System.currentTimeMillis() + TTL));
            // The normalized ticket set is the reuse key. The same preview token may be
            // submitted by a later flow; source eligibility is checked again during creation.
            linkMapper.insertOrRenew(candidate);
            link = linkMapper.queryBySelection(selectionHash);
        }
        if (link == null || !JsonUtils.toJson(ids).equals(link.getTicketIdsJson())) throw invalid();
        String token = com.clougence.clouddm.api.common.crypt.CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(link.getTokenCipher());
        log.info("[TicketPreview] requestId={}, stage=link_resolved, puid={}, ticketIds={}, riskLevel={}, reused={}",
            org.slf4j.MDC.get("requestId"), puid, ids, risk, reused);
        return new OpenDbChangeLedgerPreviewVO(risk, baseUrl + "/#/public/tickets?token=" + token);
    }

    public PublicTicketSelectionVO detail(String token) {
        Grant grant = open(token);
        Map<Long, DmApprovalDO> rows = load(grant.puid(), grant.ticketIds());
        List<PublicTicketSelectionVO.Ticket> tickets = new ArrayList<>();
        for (Long id : grant.ticketIds()) {
            DmApprovalDO row = rows.get(id);
            ApprovalMO mo = JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class);
            List<PublicTicketSelectionVO.Group> groups = ticketDbStmtDal.stmtMapper().queryByTicketId(id).stream()
                .map(g -> new PublicTicketSelectionVO.Group(Long.toString(g.getId()), g.getDbName(), g.getSqlContent(),
                    g.getExecStatus())).toList();
            tickets.add(new PublicTicketSelectionVO.Ticket(Long.toString(id), row.getTicketTitle(), mo.getTicketType(),
                row.getTicketStatus() == null ? null : row.getTicketStatus().name(), mo.getProjectName(),
                mo.getProjectGroupName(), label(level(mo)), groups));
        }
        return new PublicTicketSelectionVO(aggregate(grant.ticketIds().stream().map(rows::get).toList()), grant.expiresAt(), tickets);
    }

    /** Command caller authentication remains mandatory; the token only locates the source set. */
    public Grant resolveForRelease(String puid, String token) {
        Grant grant = open(token);
        if (!Objects.equals(puid, grant.puid())) throw invalid();
        load(puid, grant.ticketIds());
        return grant;
    }

    private Map<Long, DmApprovalDO> load(String puid, List<Long> ids) {
        Map<Long, DmApprovalDO> result = new HashMap<>();
        for (DmApprovalDO row : approvalDal.approvalMapper().selectBatchIds(ids)) {
            if (!Objects.equals(puid, row.getPrimaryUid()) || row.getApproBiz() != ApprovalBiz.DM_CHANGE) throw invalid();
            ApprovalMO mo = JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class);
            if (mo == null || !("PRE_DDL".equals(mo.getTicketType()) || "PROD_DML".equals(mo.getTicketType()))) throw invalid();
            result.put(row.getId(), row);
        }
        if (result.size() != ids.size()) throw invalid();
        return result;
    }

    private String aggregate(List<DmApprovalDO> tickets) {
        RiskLevel risk = RiskLevel.LOW;
        for (DmApprovalDO row : tickets) risk = RiskLevel.max(risk, level(JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class)));
        return label(risk);
    }

    private RiskLevel level(ApprovalMO mo) {
        try { return RiskLevel.valueOf(mo.getRiskLevel()); }
        catch (IllegalArgumentException | NullPointerException ignored) { return RiskLevel.LOW; }
    }

    private String label(RiskLevel level) {
        return switch (level) { case LOW -> "低"; case MEDIUM -> "中"; case HIGH -> "高"; case CRITICAL -> "极高"; };
    }

    private void requireIds(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 50 || ids.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(ids).size() != ids.size()) {
            throw new ErrorMessageException("ticketIds must contain 1 to 50 distinct positive ticket IDs");
        }
    }

    private Grant open(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw invalid();
        var link = linkMapper.queryByToken(hash(token));
        if (link == null || link.getExpireAt() == null || link.getExpireAt().getTime() <= System.currentTimeMillis()) throw invalid();
        List<Long> ids = java.util.Arrays.asList(JsonUtils.toObj(link.getTicketIdsJson(), Long[].class));
        requireIds(ids);
        return new Grant(link.getPrimaryUid(), ids, link.getExpireAt().getTime());
    }

    private String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String publicBaseUrl() {
        String value = systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgePublicBaseUrl, String.class);
        if (StringUtils.isBlank(value)) throw new ErrorMessageException("Public release base URL is not configured");
        URI uri = URI.create(value.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || StringUtils.isBlank(uri.getHost()) || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (StringUtils.isNotBlank(uri.getRawPath()) && !"/".equals(uri.getRawPath()))) {
            throw new ErrorMessageException("Public release base URL must be an HTTPS origin");
        }
        return value.trim().replaceAll("/+$", "");
    }

    private ErrorMessageException invalid() { return new ErrorMessageException("Ticket preview link or selection is invalid or expired"); }
}
