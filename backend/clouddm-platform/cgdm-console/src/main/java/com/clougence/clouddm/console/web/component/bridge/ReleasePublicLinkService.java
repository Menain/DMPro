package com.clougence.clouddm.console.web.component.bridge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.publiclink.PublicSnapshotWriter;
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
import com.clougence.utils.JsonUtils;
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
    private final Set<Long>     pendingRefresh = ConcurrentHashMap.newKeySet();
    private final Set<Long>     rerunRefresh   = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService cleanerExecutor;

    @Resource
    private PublicSnapshotWriter snapshotWriter;
    @Resource
    private ApprovalDal approvalDal;
    @Resource
    private ProdReleaseDal releaseDal;
    @Resource
    private ProdReleaseService releaseService;
    @Resource
    private SystemDal systemDal;
    @Value("${jwt.secret}")
    private String signingSecret;

    @Override
    public void init() {
        if (cleanerExecutor != null) {
            return;
        }
        cleanerExecutor = Executors.newSingleThreadScheduledExecutor(
                new NamedThreadFactory("release-public-token-cleaner", true));
        // Static pages are removed with their token rows. A short interval keeps a served page
        // from outliving its token by more than a few minutes; the queries only touch fingerprints
        // and expire_at, so running them frequently is cheap.
        cleanerExecutor.scheduleWithFixedDelay(this::cleanExpiredTokens, 0, 5, TimeUnit.MINUTES);
        // Catch up pages for releases that reached a terminal state before this build (or while
        // the process was down): a restart re-renders every active bound link once.
        cleanerExecutor.schedule(this::refreshActiveSnapshots, 30, TimeUnit.SECONDS);
    }

    private void refreshActiveSnapshots() {
        try {
            for (DmReleasePublicTokenDO row : releaseDal.publicTokenMapper().selectActiveBound()) {
                if (row.getReleaseId() != null) {
                    submitRefresh(row.getReleaseId());
                }
            }
        } catch (Exception e) {
            log.warn("[PublicSnapshot] startup refresh of active snapshots failed", e);
        }
    }

    private void cleanExpiredTokens() {
        try {
            for (DmReleasePublicTokenDO row : releaseDal.publicTokenMapper().selectExpired()) {
                deleteSnapshotFile(row.getTokenCipher(), snapshotWriter::deleteRelease);
            }
            int deleted = releaseDal.publicTokenMapper().deleteExpired();
            if (deleted > 0) {
                log.info("Deleted {} expired release public tokens.", deleted);
            }
        } catch (Exception e) {
            log.error("Clean expired release public tokens failed.", e);
        }
    }

    private void deleteSnapshotFile(String tokenCipher, java.util.function.Consumer<String> delete) {
        if (StringUtils.isBlank(tokenCipher)) {
            return;
        }
        try {
            delete.accept(decryptToken(tokenCipher));
        } catch (Exception e) {
            log.warn("[PublicSnapshot] delete expired snapshot failed", e);
        }
    }

    @PreDestroy
    public void stop() {
        if (cleanerExecutor != null) {
            cleanerExecutor.shutdown();
            cleanerExecutor = null;
        }
    }

    /** Ticket set captured by a selection-stage token, before any release exists. */
    public record SelectionGrant(String puid, List<Long> ticketIds, long expiresAt) {
    }

    /** A reserved selection token and the expiry the page should display. */
    public record ReservedSelection(String token, long expiresAt) {
    }

    /** Called by the AK/SK-authenticated autoOps bridge before DingTalk flow creation. */
    public String register(String puid, String token) {
        validateToken(token);
        String baseUrl = publicBaseUrl();
        String hash = hashToken(token);
        releaseDal.publicTokenMapper().insertReserved(hash, puid, encryptToken(token));
        return tokenLink(baseUrl, token);
    }

    /**
     * Allocate or reuse the single 16-char token that carries a ticket selection. The token is
     * reserved with the selected ticket set and rendered as the selection page; the later
     * create-by-token call binds the same token to the release, so the URL never changes.
     */
    public ReservedSelection reserveSelectionLink(String puid, List<Long> ticketIds) {
        List<Long> ids = ticketIds.stream().sorted().distinct().toList();
        String idsJson = JsonUtils.toJson(ids);
        String selectionHash = hashToken("selection:" + puid + ":" + idsJson);
        DmReleasePublicTokenDO existing = releaseDal.publicTokenMapper().queryBySelectionHash(selectionHash);
        if (reusableSelection(existing, puid)) {
            return new ReservedSelection(decryptToken(existing.getTokenCipher()), existing.getExpireAt().getTime());
        }
        long expiresAt = System.currentTimeMillis() + TimeUnit.DAYS.toMillis(3);
        for (int attempt = 0; attempt < 3; attempt++) {
            String token = randomToken();
            try {
                releaseDal.publicTokenMapper().insertSelection(hashToken(token), puid, encryptToken(token), idsJson,
                    selectionHash);
                return new ReservedSelection(token, expiresAt);
            } catch (DuplicateKeyException e) {
                // Concurrent preview for the same set wins the unique selection key; a token-hash
                // collision retries with another token.
                DmReleasePublicTokenDO raced = releaseDal.publicTokenMapper().queryBySelectionHash(selectionHash);
                if (reusableSelection(raced, puid)) {
                    return new ReservedSelection(decryptToken(raced.getTokenCipher()), raced.getExpireAt().getTime());
                }
            }
        }
        throw new IllegalStateException("Cannot allocate a public link token");
    }

    /** Resolve the selected ticket set of an unbound token; used by create-by-token. */
    public SelectionGrant resolveSelectionToken(String puid, String token) {
        if (token == null || !token.matches("[A-Za-z0-9]{16}")) {
            throw invalidTemporaryToken();
        }
        DmReleasePublicTokenDO row = releaseDal.publicTokenMapper().queryByHash(hashToken(token));
        if (row == null || !puid.equals(row.getPrimaryUid()) || row.getReleaseId() != null
                || row.getExpireAt() == null || System.currentTimeMillis() >= row.getExpireAt().getTime()
                || StringUtils.isBlank(row.getTicketIdsJson())) {
            throw invalidTemporaryToken();
        }
        List<Long> ids = Arrays.asList(JsonUtils.toObj(row.getTicketIdsJson(), Long[].class));
        if (ids.isEmpty() || ids.size() > 50 || ids.stream().anyMatch(id -> id == null || id <= 0)
                || Set.copyOf(ids).size() != ids.size()) {
            throw invalidTemporaryToken();
        }
        return new SelectionGrant(row.getPrimaryUid(), ids, row.getExpireAt().getTime());
    }

    private boolean reusableSelection(DmReleasePublicTokenDO row, String puid) {
        return row != null && puid.equals(row.getPrimaryUid()) && row.getReleaseId() == null
                && StringUtils.isNotBlank(row.getTokenCipher()) && row.getExpireAt() != null
                && System.currentTimeMillis() < row.getExpireAt().getTime();
    }

    private String randomToken() {
        StringBuilder token = new StringBuilder(16);
        for (int i = 0; i < 16; i++) {
            token.append(TOKEN_ALPHABET.charAt(RANDOM.nextInt(TOKEN_ALPHABET.length())));
        }
        return token.toString();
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
        refreshSnapshotAfterCommit(releaseId);
    }

    protected String encryptToken(String token) {
        return CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(token);
    }

    protected String decryptToken(String cipher) {
        return CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(cipher);
    }

    /** Link of the selection-stage page; the same URL later serves the bound release. */
    public String selectionLink(String token) {
        try {
            return tokenLink(publicBaseUrl(), token);
        } catch (IllegalStateException e) {
            throw new ErrorMessageException("Public release base URL is not configured");
        }
    }

    private String tokenLink(String baseUrl, String token) {
        return baseUrl + "/public/release/" + token + ".html";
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
            refreshSnapshotAfterCommit(releaseId);
            return tokenLink(publicBase, decryptToken(bound.getTokenCipher()));
        }
        // A hash collision fails the insert rather than reusing another release's token.
        String value = randomToken();
        releaseDal.publicTokenMapper().insertBound(hashToken(value), release.getPrimaryUid(), releaseId,
                encryptToken(value));
        refreshSnapshotAfterCommit(releaseId);
        return tokenLink(publicBase, value);
    }

    /**
     * Ensure a bound token/link exists for a release and return it, or null when the public base
     * URL is not configured. Used by entry points whose DingTalk flow already exists (the caller
     * puts the link into its form) — the outbound bridge path uses {@link #createLink} instead.
     */
    public String ensureLink(long releaseId) {
        DmProdReleaseDO release = releaseDal.releaseMapper().queryById(releaseId);
        if (release == null || release.getApprovalId() == null) {
            return null;
        }
        if (StringUtils.isBlank(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgePublicBaseUrl, String.class))) {
            return null;
        }
        DmReleasePublicTokenDO bound = releaseDal.publicTokenMapper().queryByReleaseId(releaseId);
        if (bound != null && StringUtils.isNotBlank(bound.getTokenCipher())) {
            refreshSnapshotAfterCommit(releaseId);
            return tokenLink(publicBaseUrl(), decryptToken(bound.getTokenCipher()));
        }
        DmApprovalDO approval = approvalDal.approvalMapper().queryById(release.getApprovalId());
        int round = approval != null && approval.getApprovalRound() != null ? approval.getApprovalRound() : 1;
        return createLink(releaseId, release.getApprovalId(), round);
    }

    /**
     * Rewrite the static page after the current transaction commits. Multiple state changes in
     * one transaction collapse into a single render, and failures never reach the business path.
     */
    public void refreshSnapshotAfterCommit(long releaseId) {
        if (releaseId <= 0) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCommit() {
                    submitRefresh(releaseId);
                }
            });
        } else {
            submitRefresh(releaseId);
        }
    }

    /**
     * One writer thread, one render per release at a time. A state change that lands while a
     * render is in flight must not be dropped (the last event would never reach the page), so it
     * marks the release dirty and the running task renders once more when it finishes.
     */
    private void submitRefresh(long releaseId) {
        Runnable task = () -> {
            try {
                writeReleaseSnapshot(releaseId);
            } catch (Exception e) {
                log.warn("[PublicSnapshot] refresh release {} failed", releaseId, e);
            } finally {
                this.pendingRefresh.remove(releaseId);
                if (this.rerunRefresh.remove(releaseId)) {
                    submitRefresh(releaseId);
                }
            }
        };
        if (!this.pendingRefresh.add(releaseId)) {
            this.rerunRefresh.add(releaseId);
            return;
        }
        if (!snapshotWriter.submit(task)) {
            // Queue full / writer stopped: drop the mark so a later key node can try again.
            this.pendingRefresh.remove(releaseId);
            this.rerunRefresh.remove(releaseId);
        }
    }

    private void writeReleaseSnapshot(long releaseId) {
        DmReleasePublicTokenDO bound = releaseDal.publicTokenMapper().queryByReleaseId(releaseId);
        if (bound == null || bound.getReleaseId() == null || StringUtils.isBlank(bound.getTokenCipher())) {
            return;
        }
        DmProdReleaseDO release = releaseDal.releaseMapper().queryById(releaseId);
        if (release == null) {
            return;
        }
        ProdReleaseDetailVO detail = publicView(releaseService.getDetail(release.getPrimaryUid(), releaseId));
        snapshotWriter.writeRelease(decryptToken(bound.getTokenCipher()), detail);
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
