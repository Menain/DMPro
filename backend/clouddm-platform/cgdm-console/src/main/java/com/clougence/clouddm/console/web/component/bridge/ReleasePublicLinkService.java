package com.clougence.clouddm.console.web.component.bridge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.console.web.util.NamedThreadFactory;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmReleasePublicTokenDO;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/** Token-bound read-only release links; legacy approval-round signatures remain readable. */
@Service
@Slf4j
public class ReleasePublicLinkService implements UnifiedPostConstruct {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TOKEN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private ScheduledExecutorService cleanerExecutor;

    @Resource
    private ApprovalDal approvalDal;
    @Resource
    private ProdReleaseDal releaseDal;
    @Resource
    private ProdReleaseService releaseService;
    @Resource
    private SystemDal systemDal;
    @Resource
    private com.clougence.clouddm.platform.dal.mapper.approval.DmTicketSelectionLinkMapper ticketSelectionLinkMapper;
    @Value("${jwt.secret}")
    private String signingSecret;

    @Override
    public void init() {
        if (cleanerExecutor != null) {
            return;
        }
        cleanerExecutor = Executors.newSingleThreadScheduledExecutor(
                new NamedThreadFactory("release-public-token-cleaner", true));
        cleanerExecutor.scheduleWithFixedDelay(this::cleanExpiredTokens, 0, 1, TimeUnit.DAYS);
    }

    private void cleanExpiredTokens() {
        try {
            int deleted = releaseDal.publicTokenMapper().deleteExpired();
            int selectionDeleted = ticketSelectionLinkMapper.deleteExpired();
            if (selectionDeleted > 0) log.info("Deleted {} expired ticket selection public links.", selectionDeleted);
            if (deleted > 0) {
                log.info("Deleted {} expired release public tokens.", deleted);
            }
        } catch (Exception e) {
            log.error("Clean expired release public tokens failed.", e);
        }
    }

    @PreDestroy
    public void stop() {
        if (cleanerExecutor != null) {
            cleanerExecutor.shutdown();
            cleanerExecutor = null;
        }
    }

    /** Called by the AK/SK-authenticated autoOps bridge before DingTalk flow creation. */
    public String register(String puid, String token) {
        validateToken(token);
        String baseUrl = publicBaseUrl();
        String hash = hashToken(token);
        releaseDal.publicTokenMapper().insertReserved(hash, puid, encryptToken(token));
        return tokenLink(baseUrl, token);
    }

    /** Reserve if necessary, then bind once inside the release-create transaction. */
    public void bind(String puid, String token, long releaseId) {
        validateToken(token);
        String hash = hashToken(token);
        String cipher = encryptToken(token);
        releaseDal.publicTokenMapper().insertIfAbsent(hash, puid, cipher);
        if (releaseDal.publicTokenMapper().bind(hash, puid, releaseId, cipher) != 1) {
            log.warn("[ReleaseLink] requestId={}, stage=bind_rejected, puid={}, releaseId={}",
                org.slf4j.MDC.get("requestId"), puid, releaseId);
            throw invalidLink();
        }
        log.info("[ReleaseLink] requestId={}, stage=bind_write, puid={}, releaseId={}",
            org.slf4j.MDC.get("requestId"), puid, releaseId);
    }

    protected String encryptToken(String token) {
        return CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(token);
    }

    protected String decryptToken(String cipher) {
        return CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(cipher);
    }

    private String tokenLink(String baseUrl, String token) {
        return baseUrl + "/#/public/release?token=" + token;
    }

    private void validateToken(String token) {
        if (token == null || !token.matches("[A-Za-z0-9]{16}")) {
            throw invalidTemporaryToken();
        }
    }

    private String hashToken(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private String publicBaseUrl() {
        String baseUrl = systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgePublicBaseUrl, String.class);
        if (StringUtils.isBlank(baseUrl)) {
            throw new IllegalStateException("Public release base URL is not configured");
        }
        URI base = URI.create(baseUrl.trim());
        if (!"https".equalsIgnoreCase(base.getScheme()) || StringUtils.isBlank(base.getHost())
                || base.getRawUserInfo() != null || base.getRawQuery() != null || base.getRawFragment() != null
                || (StringUtils.isNotBlank(base.getRawPath()) && !"/".equals(base.getRawPath()))) {
            throw new IllegalArgumentException("Public release base URL must be an HTTPS origin");
        }
        return baseUrl.trim().replaceAll("/+$", "");
    }

    public String createLink(long releaseId, long approvalId, int round) {
        String baseUrl = systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgePublicBaseUrl, String.class);
        if (StringUtils.isBlank(baseUrl)) {
            return null;
        }
        String publicBase = publicBaseUrl();
        DmApprovalDO approval = approvalDal.approvalMapper().queryById(approvalId);
        DmProdReleaseDO release = releaseDal.releaseMapper().queryById(releaseId);
        if (approval == null || release == null || !approvalIdEquals(release, approvalId)
                || !release.getPrimaryUid().equals(approval.getPrimaryUid())
                || approval.getApproBiz() != ApprovalBiz.DM_PROD_RELEASE
                || approval.getApprovalRound() == null || approval.getApprovalRound() != round) {
            throw new IllegalStateException("Release approval link state is invalid");
        }
        DmReleasePublicTokenDO bound = releaseDal.publicTokenMapper().queryByReleaseId(releaseId);
        if (bound != null && release.getPrimaryUid().equals(bound.getPrimaryUid())
                && StringUtils.isNotBlank(bound.getTokenCipher())) {
            return tokenLink(publicBase, decryptToken(bound.getTokenCipher()));
        }
        StringBuilder token = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            token.append(TOKEN_ALPHABET.charAt(RANDOM.nextInt(TOKEN_ALPHABET.length())));
        }
        String value = token.toString();
        // A hash collision fails the insert rather than reusing another release's token.
        releaseDal.publicTokenMapper().insertBound(hashToken(value), release.getPrimaryUid(), releaseId,
                encryptToken(value));
        return tokenLink(publicBase, value);
    }

    public ProdReleaseDetailVO getDetail(long releaseId, long approvalId, int round, long expiresAt, String token) {
        if (releaseId == 0) {
            validateToken(token);
            DmReleasePublicTokenDO registered = releaseDal.publicTokenMapper().queryByHash(hashToken(token));
            if (registered == null || registered.getReleaseId() == null || registered.getReleaseId() <= 0) {
                throw invalidTemporaryToken();
            }
            if (registered.getExpireAt() == null || System.currentTimeMillis() >= registered.getExpireAt().getTime()) {
                throw invalidTemporaryToken();
            }
            DmProdReleaseDO registeredRelease = releaseDal.releaseMapper().queryById(registered.getReleaseId());
            if (registeredRelease == null || !registered.getPrimaryUid().equals(registeredRelease.getPrimaryUid())) {
                throw invalidTemporaryToken();
            }
            return publicView(releaseService.getDetail(registered.getPrimaryUid(), registered.getReleaseId()));
        }
        DmProdReleaseDO release = releaseDal.releaseMapper().queryById(releaseId);
        if (release == null || !approvalIdEquals(release, approvalId) || round <= 0 || StringUtils.isBlank(token)) {
            throw invalidLink();
        }
        DmApprovalDO approval = approvalDal.approvalMapper().queryById(approvalId);
        if (approval == null || !release.getPrimaryUid().equals(approval.getPrimaryUid())
                || approval.getApprovalRound() == null || approval.getApprovalRound() != round) {
            throw invalidLink();
        }
        if (approval.getApproBiz() != ApprovalBiz.DM_PROD_RELEASE) {
            throw invalidLink();
        }
        Date storedExpiry = approval.getPublicLinkExpiresAt();
        if (storedExpiry == null || expiresAt != storedExpiry.getTime() || System.currentTimeMillis() >= expiresAt) {
            throw invalidLink();
        }
        byte[] expected = sign(releaseId, approvalId, round, expiresAt).getBytes(StandardCharsets.US_ASCII);
        byte[] provided = token.getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, provided)) {
            throw invalidLink();
        }
        return publicView(releaseService.getDetail(release.getPrimaryUid(), releaseId));
    }

    /**
     * Public links are for reviewing the SQL and its execution status, not the data returned by
     * SELECT statements. Drop the per-unit result payload (columns/rows) before serialization.
     */
    private ProdReleaseDetailVO publicView(ProdReleaseDetailVO detail) {
        if (detail == null || detail.getStmtGroups() == null) {
            return detail;
        }
        for (ProdReleaseDetailVO.StmtGroup group : detail.getStmtGroups()) {
            if (group.getStmts() == null) {
                continue;
            }
            for (ProdReleaseDetailVO.StmtEntry stmt : group.getStmts()) {
                if (stmt.getExecution() == null || stmt.getExecution().getUnits() == null) {
                    continue;
                }
                for (var unit : stmt.getExecution().getUnits()) {
                    unit.setResult(null);
                }
            }
        }
        return detail;
    }

    private boolean approvalIdEquals(DmProdReleaseDO release, long approvalId) {
        return release.getApprovalId() != null && release.getApprovalId() == approvalId;
    }

    private String sign(long releaseId, long approvalId, int round, long expiry) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String body = "release-public:v1:" + releaseId + ":" + approvalId + ":" + round + ":" + expiry;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot sign public release link", e);
        }
    }

    private ErrorMessageException invalidLink() {
        return new ErrorMessageException("Release link is invalid or expired");
    }

    private ErrorMessageException invalidTemporaryToken() {
        return new ErrorMessageException("Temporary token does not exist or has expired");
    }
}
