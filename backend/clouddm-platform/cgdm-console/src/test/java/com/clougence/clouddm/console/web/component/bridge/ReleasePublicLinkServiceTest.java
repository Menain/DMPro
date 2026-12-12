package com.clougence.clouddm.console.web.component.bridge;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.component.publiclink.PublicSnapshotWriter;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmReleasePublicTokenMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmReleasePublicTokenDO;

public class ReleasePublicLinkServiceTest {
    private static final String TOKEN = "aB1234567890cDef";
    private ReleasePublicLinkService service;
    private DmReleasePublicTokenMapper tokens;
    private DmProdReleaseMapper releases;
    private DmApprovalMapper approvals;
    private ProdReleaseService details;
    private SystemDal system;
    private DmProdReleaseDO release;
    private DmApprovalDO approval;

    @Before
    public void setUp() {
        service = new ReleasePublicLinkService() {
            @Override protected String encryptToken(String token) { return "encrypted:" + token; }
            @Override protected String decryptToken(String cipher) { return cipher.substring("encrypted:".length()); }
        };
        ProdReleaseDal dal = mock(ProdReleaseDal.class);
        ApprovalDal approvalDal = mock(ApprovalDal.class);
        tokens = mock(DmReleasePublicTokenMapper.class);
        releases = mock(DmProdReleaseMapper.class);
        approvals = mock(DmApprovalMapper.class);
        details = mock(ProdReleaseService.class);
        system = mock(SystemDal.class);
        when(dal.publicTokenMapper()).thenReturn(tokens);
        when(dal.releaseMapper()).thenReturn(releases);
        when(approvalDal.approvalMapper()).thenReturn(approvals);
        ReflectionTestUtils.setField(service, "releaseDal", dal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "releaseService", details);
        ReflectionTestUtils.setField(service, "systemDal", system);
        ReflectionTestUtils.setField(service, "snapshotWriter", mock(PublicSnapshotWriter.class));
        ReflectionTestUtils.setField(service, "signingSecret", "legacy-secret");
        when(system.fetchSystemConf(RootUserConfig.Fields.dingBridgePublicBaseUrl, String.class))
                .thenReturn("https://sql.example.com/");
        release = new DmProdReleaseDO();
        release.setId(16L); release.setPrimaryUid("tenant"); release.setApprovalId(44L);
        when(releases.queryById(16L)).thenReturn(release);
        approval = new DmApprovalDO();
        approval.setPrimaryUid("tenant"); approval.setApproBiz(ApprovalBiz.DM_PROD_RELEASE);
        approval.setApprovalRound(1); approval.setPublicLinkExpiresAt(new Date(System.currentTimeMillis() + 60000));
        when(approvals.queryById(44L)).thenReturn(approval);
    }

    private String hash(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
    }

    private DmReleasePublicTokenDO bound() {
        DmReleasePublicTokenDO row = new DmReleasePublicTokenDO();
        row.setPrimaryUid("tenant"); row.setReleaseId(16L); row.setTokenCipher("encrypted:" + TOKEN);
        row.setExpireAt(new Date(System.currentTimeMillis() + 86400_000L));
        return row;
    }

    private void assertInvalid(Runnable action) {
        try {
            action.run();
            fail("Expected invalid public token to be rejected");
        } catch (ErrorMessageException expected) {
            // Public boundary must fail without exposing detail.
        }
    }

    @Test public void registerUsesFixedTokenOnlyUrl() throws Exception {
        assertEquals("https://sql.example.com/public/release/" + TOKEN + ".html", service.register("tenant", TOKEN));
        verify(tokens).insertReserved(hash(TOKEN), "tenant", "encrypted:" + TOKEN);
    }

    @Test public void creationReservesAndBindsWithoutPriorRegistration() throws Exception {
        when(tokens.bind(hash(TOKEN), "tenant", 16L, "encrypted:" + TOKEN)).thenReturn(1);
        service.bind("tenant", TOKEN, 16L);
        verify(tokens).insertIfAbsent(hash(TOKEN), "tenant", "encrypted:" + TOKEN);
        verify(tokens).bind(hash(TOKEN), "tenant", 16L, "encrypted:" + TOKEN);
    }

    @Test public void duplicateOrCrossTenantBindingIsRejected() {
        assertInvalid(() -> service.bind("other-tenant", TOKEN, 17L));
    }

    @Test public void tokenOnlyLookupReturnsWholeRelease() throws Exception {
        when(tokens.queryByHash(hash(TOKEN))).thenReturn(bound());
        ProdReleaseDetailVO detail = new ProdReleaseDetailVO();
        when(details.getDetail("tenant", 16L)).thenReturn(detail);
        assertSame(detail, service.getDetail(0, 0, 0, 0, TOKEN));
        verifyNoInteractions(approvals);
    }

    @Test public void unboundTokenCannotReadSql() throws Exception {
        DmReleasePublicTokenDO row = bound(); row.setReleaseId(null);
        when(tokens.queryByHash(hash(TOKEN))).thenReturn(row);
        assertInvalid(() -> service.getDetail(0, 0, 0, 0, TOKEN));
        verifyNoInteractions(details);
    }

    @Test public void unknownTokenCannotReadSql() {
        assertInvalid(() -> service.getDetail(0, 0, 0, 0, TOKEN));
        verifyNoInteractions(details);
    }

    @Test public void tokenTenantMustMatchReleaseTenant() throws Exception {
        DmReleasePublicTokenDO row = bound(); row.setPrimaryUid("other-tenant");
        when(tokens.queryByHash(hash(TOKEN))).thenReturn(row);
        assertInvalid(() -> service.getDetail(0, 0, 0, 0, TOKEN));
        verifyNoInteractions(details);
    }

    @Test public void generatedOutboundUsesOneTokenAndPersistsAssociation() throws Exception {
        String url = service.createLink(16, 44, 1);
        assertTrue(url.matches("https://sql.example.com/public/release/[A-Za-z0-9]{16}\\.html"));
        String token = url.substring(url.lastIndexOf('/') + 1, url.length() - ".html".length());
        verify(tokens).insertBound(hash(token), "tenant", 16L, "encrypted:" + token);
    }

    @Test public void outboundRetriesAndNewRoundsReuseAutoOpsToken() {
        when(tokens.queryByReleaseId(16L)).thenReturn(bound());
        String url = service.createLink(16, 44, 1);
        approval.setApprovalRound(2);
        assertEquals(url, service.createLink(16, 44, 2));
        assertTrue(url.endsWith("/public/release/" + TOKEN + ".html"));
        verify(tokens, never()).insertBound(anyString(), anyString(), anyLong(), anyString());
    }

    @Test public void invalidFormatIsRejectedBeforePersistence() {
        assertInvalid(() -> service.register("tenant", "short"));
        verifyNoInteractions(tokens);
    }

    @Test public void legacySignedLinkRemainsReadable() throws Exception {
        long expiry = approval.getPublicLinkExpiresAt().getTime();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("legacy-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac.doFinal(("release-public:v1:16:44:1:" + expiry).getBytes(StandardCharsets.UTF_8)));
        service.getDetail(16, 44, 1, expiry, token);
        verify(details).getDetail("tenant", 16L);
        assertInvalid(() -> service.getDetail(16, 44, 2, expiry, token));
    }

    @Test public void expiredDbTokenIsRejected() throws Exception {
        DmReleasePublicTokenDO row = bound(); row.setExpireAt(new Date(0));
        when(tokens.queryByHash(hash(TOKEN))).thenReturn(row);
        assertInvalid(() -> service.getDetail(0, 0, 0, 0, TOKEN));
        verifyNoInteractions(details);
    }

    @Test public void selectionReservationStoresTheTicketSetOnTheReleasePathToken() throws Exception {
        when(tokens.insertSelection(anyString(), eq("tenant"), anyString(), anyString(), anyString())).thenReturn(1);

        var reserved = service.reserveSelectionLink("tenant", java.util.List.of(51L, 12L));

        assertTrue(reserved.token().matches("[A-Za-z0-9]{16}"));
        assertTrue(reserved.expiresAt() > System.currentTimeMillis());
        verify(tokens).insertSelection(hash(reserved.token()), "tenant", "encrypted:" + reserved.token(),
            "[12,51]", hash("selection:tenant:[12,51]"));
    }

    @Test public void selectionReservationReusesAnUnboundTokenAndSkipsBoundOnes() {
        DmReleasePublicTokenDO reusable = new DmReleasePublicTokenDO();
        reusable.setPrimaryUid("tenant"); reusable.setTokenCipher("encrypted:" + TOKEN);
        reusable.setTicketIdsJson("[12,51]"); reusable.setReleaseId(null);
        reusable.setExpireAt(new Date(System.currentTimeMillis() + 86_400_000L));
        when(tokens.queryBySelectionHash(anyString())).thenReturn(reusable);

        var reserved = service.reserveSelectionLink("tenant", java.util.List.of(12L, 51L));
        assertEquals(TOKEN, reserved.token());
        verify(tokens, never()).insertSelection(anyString(), anyString(), anyString(), anyString(), anyString());

        reusable.setReleaseId(16L);
        when(tokens.insertSelection(anyString(), eq("tenant"), anyString(), anyString(), anyString())).thenReturn(1);
        assertNotEquals(TOKEN, service.reserveSelectionLink("tenant", java.util.List.of(12L, 51L)).token());
    }

    @Test public void resolveSelectionTokenRejectsBoundExpiredForeignAndUnstoredTokens() throws Exception {
        DmReleasePublicTokenDO row = new DmReleasePublicTokenDO();
        row.setPrimaryUid("tenant"); row.setTicketIdsJson("[12,51]"); row.setReleaseId(null);
        row.setExpireAt(new Date(System.currentTimeMillis() + 86_400_000L));
        when(tokens.queryByHash(hash(TOKEN))).thenReturn(row);

        var grant = service.resolveSelectionToken("tenant", TOKEN);
        assertEquals(java.util.List.of(12L, 51L), grant.ticketIds());

        assertInvalid(() -> service.resolveSelectionToken("other", TOKEN));
        row.setReleaseId(16L);
        assertInvalid(() -> service.resolveSelectionToken("tenant", TOKEN));
        row.setReleaseId(null); row.setExpireAt(new Date(0));
        assertInvalid(() -> service.resolveSelectionToken("tenant", TOKEN));
        assertInvalid(() -> service.resolveSelectionToken("tenant", "bbbbbbbbbbbbbbbb"));
    }
}
