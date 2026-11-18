package com.clougence.rdp.component.openapi;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;
import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.utils.StringUtils;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** DingTalk connector signing, restricted to ledger options and read-only ticket preview links. */
@Component
@lombok.extern.slf4j.Slf4j
public class DingOaLedgerAuthenticator {
    public static final String LEDGER_PATH = "/api/open/dbchange/ledger/list";
    public static final String PREVIEW_PATH = "/api/open/dbchange/ledger/preview";
    public static final String TIMESTAMP_HEADER = "X-Ddpaas-Signature-Timestamp";
    public static final String SIGNATURE_HEADER = "X-Ddpaas-Signature";
    public static final String AUTHENTICATED_ATTRIBUTE = "DING_OA_LEDGER_AUTHENTICATED";
    private static final long SKEW_MILLIS = 15 * 60 * 1000L;

    @Resource private SystemDal systemDal;
    @Resource private DmUserService dmUserService;

    public static boolean hasSigningHeaders(HttpServletRequest request) {
        return request.getHeader(TIMESTAMP_HEADER) != null || request.getHeader(SIGNATURE_HEADER) != null;
    }

    public boolean authenticate(HttpServletRequest request, HttpServletResponse response) throws Exception {
        response.setHeader("Cache-Control", "no-store");
        boolean ledgerQuery = LEDGER_PATH.equals(request.getRequestURI())
            && ("GET".equals(request.getMethod()) || "POST".equals(request.getMethod()));
        boolean preview = PREVIEW_PATH.equals(request.getRequestURI()) && "POST".equals(request.getMethod());
        if (!ledgerQuery && !preview) {
            return reject(response, 403, "connector_route_forbidden");
        }
        String timestamp = request.getHeader(TIMESTAMP_HEADER);
        String signature = request.getHeader(SIGNATURE_HEADER);
        if (StringUtils.isBlank(timestamp) || StringUtils.isBlank(signature)) {
            return reject(response, 403, "missing_auth_headers");
        }
        long now = System.currentTimeMillis();
        try {
            long ts = Long.parseLong(timestamp);
            if (ts < now - SKEW_MILLIS || ts > now + SKEW_MILLIS) {
                return reject(response, 403, "timestamp_expired");
            }
        } catch (NumberFormatException e) {
            return reject(response, 403, "invalid_timestamp");
        }

        String encryptedSecret = systemDal.fetchSystemConf(RootUserConfig.Fields.dingOaLedgerApiSecret);
        String accountAk = systemDal.fetchSystemConf(RootUserConfig.Fields.dingOaLedgerAccessKey);
        if (StringUtils.isBlank(encryptedSecret) || StringUtils.isBlank(accountAk)) {
            return reject(response, 503, "connector_not_configured");
        }
        String secret;
        try {
            secret = CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(encryptedSecret);
        } catch (RuntimeException e) {
            return reject(response, 503, "connector_not_configured");
        }
        if (StringUtils.isBlank(secret)) return reject(response, 503, "connector_not_configured");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] expected = Base64.getEncoder().encode(mac.doFinal(timestamp.getBytes(StandardCharsets.UTF_8)));
        if (!MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8))) {
            return reject(response, 403, "signature_mismatch");
        }

        // Reuse active-account lookup: a disabled account or parent cannot authorize reads.
        // Identity comes only from administrator configuration, never caller-supplied tenant IDs.
        var user = dmUserService.getUserByAk(accountAk);
        if (user == null || user.isDisable() || user.getAccountType() == null || StringUtils.isBlank(user.getUid())) {
            return reject(response, 403, "connector_account_unavailable");
        }
        String puid = user.getUid();
        if (user.getAccountType() != AccountType.PRIMARY_ACCOUNT) {
            var primary = dmUserService.getUserById(user.getParentId());
            if (primary == null || primary.isDisable() || primary.getAccountType() != AccountType.PRIMARY_ACCOUNT) {
                return reject(response, 403, "connector_account_unavailable");
            }
            puid = primary.getUid();
        }
        request.setAttribute(DmUserService.UID, user.getUid());
        request.setAttribute(DmUserService.PUID, puid);
        request.setAttribute(DmUserService.USER_ROLE, user.getRoleId());
        request.setAttribute(DmUserService.IS_MAINTAINER, user.isMaintainer());
        request.setAttribute(AUTHENTICATED_ATTRIBUTE, true);
        return true;
    }

    private boolean reject(HttpServletResponse response, int status, String code) throws Exception {
        log.warn("[OpenApiAuth] requestId={}, mode=dingoa_hmac, accepted=false, status={}, reason={}",
            org.slf4j.MDC.get("requestId"), status, code);
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"success\":false,\"code\":\"" + code + "\",\"msg\":\"" + code + "\"}");
        return false;
    }
}
