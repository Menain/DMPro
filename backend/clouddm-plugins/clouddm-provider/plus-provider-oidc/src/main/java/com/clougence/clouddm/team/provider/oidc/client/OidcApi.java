/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.team.provider.oidc.client;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

import com.alibaba.fastjson2.JSONObject;
import com.auth0.jwt.JWT;
import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.clouddm.sdk.service.config.UserData;
import com.clougence.clouddm.team.provider.oidc.constants.OidcI18nKey;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import lombok.extern.slf4j.Slf4j;
import okhttp3.FormBody;
import okhttp3.Request;
import okhttp3.Response;

/**
 * https://keycloak.java.net.cn/securing-apps/oidc-layers
 * https://openid.net/specs/openid-connect-core-1_0.html
 */
@Slf4j
public class OidcApi {

    private final OidcClient          client;
    private final String              primaryUid;
    private final OidcCfg             conf;
    private final OidcIdTokenVerifier verifier;
    private String                    loginEndpoint;
    private String                    tokenEndpoint;
    private String                    logoutEndpoint;

    //

    OidcApi(OidcClient client, String primaryUid, OidcCfg conf){
        this.client = client;
        this.primaryUid = primaryUid;
        this.conf = conf;
        this.verifier = new OidcIdTokenVerifier(conf);
    }

    public OidcCfg getConf() { return conf; }

    void initWellKnown() {
        try {
            // fetch well-known
            JSONObject wellKnownJson = this.client.callApi((client, http) -> {
                Request request = new Request.Builder().url(this.conf.getWellKnownURL()).build();
                Response response = http.newCall(request).execute();
                if (!response.isSuccessful()) {
                    throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_API_WELLKNOWN_ERROR, response.code() + ":" + response.message());
                }

                return JSONObject.parseObject(response.body().string());
            });
            log.info("oidcWellKnownJson primaryUid：" + this.primaryUid + " is " + JsonUtils.toJson(wellKnownJson));

            // authMethod support check
            // JSONArray authMethodType = wellKnownJson.getJSONArray("token_endpoint_auth_methods_supported");
            // List<String> typeSet = authMethodType.toList(String.class);
            // if (!typeSet.contains("client_secret_basic")) {
            //     throw ThirdPartyApiException.asRDP().with(OidcI18nKey.OIDC_VERIFY_AUTH_METHOD_ERROR, "client_secret_basic");
            // }

            // fetch jwks
            String jwksUrl = (String) wellKnownJson.get("jwks_uri");
            if (StringUtils.isBlank(jwksUrl)) {
                throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_API_WELLKNOWN_MISSING_JWKS_URI_ERROR);
            }
            JSONObject jwksJson = this.client.callApi((client, http) -> {
                Request request = new Request.Builder().url(jwksUrl).build();
                Response response = http.newCall(request).execute();
                if (!response.isSuccessful()) {
                    throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_API_WELLKNOWN_ERROR, response.code() + ":" + response.message());
                }

                return JSONObject.parseObject(response.body().string());
            });

            // 2. fetch token by code
            this.loginEndpoint = (String) wellKnownJson.get("authorization_endpoint");
            this.tokenEndpoint = (String) wellKnownJson.get("token_endpoint");
            this.logoutEndpoint = (String) wellKnownJson.get("end_session_endpoint");
            this.verifier.initialize((String) wellKnownJson.get("issuer"), jwksJson);
            log.info("oidcJwkList primaryUid：" + this.primaryUid + ", sigJwk keys [" + //
                     StringUtils.join(this.verifier.getSigningKeyIds(), ",") + "];");
        } catch (ThirdPartyApiException e) {
            if (StringUtils.equals(e.getMessageKey(), OidcI18nKey.OIDC_UNKNOWN_CALL_API_ERROR)) {
                throw ThirdPartyApiException.as().with(e, OidcI18nKey.OIDC_API_WELLKNOWN_ERROR, e.getMessage());
            }
            throw e;
        } catch (Exception e) {
            throw ThirdPartyApiException.as().with(e, OidcI18nKey.OIDC_API_WELLKNOWN_ERROR, e.getMessage());
        }
    }

    public String getJumpUrl(String state, String jumpUrl) throws UnsupportedEncodingException {
        String redirectUri = getRedirectUri(jumpUrl);
        return this.loginEndpoint + "?" +//
               "response_type=code&" +//
               "client_id=" + URLEncoder.encode(this.conf.getClientId(), "UTF-8") + "&" +//
               "scope=" + URLEncoder.encode(this.conf.getScope(), "UTF-8") + "&" +//
               "state=" + URLEncoder.encode(state, "UTF-8") + "&" +//
               "redirect_uri=" + URLEncoder.encode(redirectUri, "UTF-8");
    }

    /**
     * Uses the explicitly configured OIDC redirect URI when present. The request-derived
     * callback remains the compatibility fallback for existing installations.
     */
    String getRedirectUri(String jumpUrl) {
        return StringUtils.defaultIfBlank(this.conf.getRedirectUri(), StringUtils.defaultString(jumpUrl, ""));
    }

    public String getLogoutJumpUrl(String status, String jumpUrl, String idToken) throws UnsupportedEncodingException {
        if (StringUtils.isBlank(this.logoutEndpoint)) {
            return jumpUrl + "&state=" + URLEncoder.encode(status, "UTF-8");
        }

        return this.logoutEndpoint + "?" +//
               "id_token_hint=" + URLEncoder.encode(StringUtils.defaultString(idToken, ""), "UTF-8") + "&" +//
               "client_id=" + URLEncoder.encode(this.conf.getClientId(), "UTF-8") + "&" +//
               "state=" + URLEncoder.encode(status, "UTF-8") + "&" +//
               "post_logout_redirect_uri=" + URLEncoder.encode(jumpUrl, "UTF-8");
    }

    /**
     * The authorization-code exchange result (R14, design §13.1): the verified id_token plus the
     * raw access_token from the SAME IdP TLS response. The access_token is only consulted as the
     * department-claim source when the id_token carries none (Logto was observed to put the
     * dingtalk_dept_* claims exclusively into the access_token) — never for identity.
     */
    public record OidcTokens(String idToken, String accessToken) {}

    public String fetchIdToken(String code, String jumpUrl) {
        return fetchTokens(code, jumpUrl).idToken();
    }

    /**
     * Same code→token exchange as the historical fetchIdToken (which now delegates here — its
     * signature and every caller are untouched), additionally returning the response's
     * access_token. The id_token is still signature-verified before return; the access_token is
     * passed through unverified because it is NEVER used for authentication — its dept claims are
     * raw organizational metadata re-validated/truncated console-side (DingDeptClaimParser), and
     * the token itself comes straight from the IdP's TLS response, not from client input.
     */
    public OidcTokens fetchTokens(String code, String jumpUrl) {
        if (StringUtils.isBlank(code)) {
            throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_API_TOKEN_ERROR);
        }

        JSONObject fetchToken = this.client.callApi((client, http) -> {
            Request request = new Request.Builder().url(this.tokenEndpoint) //
                .header("content-type", "application/x-www-form-urlencoded")
                .post(new FormBody.Builder()//
                    .addEncoded("grant_type", "authorization_code")
                    .addEncoded("client_id", this.conf.getClientId())
                    .addEncoded("client_secret", this.conf.getClientSecret())
                    .addEncoded("code", code)
                    .addEncoded("redirect_uri", getRedirectUri(jumpUrl))//https://www.rfc-editor.org/rfc/rfc6749.txt [Page 33] description of redirect_uri
                    .build())
                .build();

            Response response = http.newCall(request).execute();
            if (!response.isSuccessful()) {
                JSONObject errorData = JSONObject.parseObject(response.body().string());
                String errorCode = errorData.getString("error");
                String errorDesc = errorData.getString("error_description");
                throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_UNKNOWN_CALL_API_ERROR, errorCode + ":" + errorDesc);
            }

            return JSONObject.parseObject(response.body().string());
        });

        String idToken = fetchToken.getString("id_token");
        String accessToken = fetchToken.getString("access_token");

        // R14 diagnostics: top-level response key names ONLY — the values include the raw tokens
        // and must never reach the log (R11).
        log.info("oidc token exchange response — responseKeys: {}, accessTokenPresent: {}",
            fetchToken.keySet(), StringUtils.isNotBlank(accessToken));

        try {
            this.verifier.verify(idToken);
            return new OidcTokens(idToken, accessToken);
        } catch (Exception e) {
            log.error("oidc verify ID Token failed, " + e.getMessage());
            throw ThirdPartyApiException.as().with(e, OidcI18nKey.OIDC_VERIFY_TOKEN_ERROR, e.getMessage());
        }
    }

    private static final String OIDC_UID      = "sub";
    private static final String OIDC_UserName = "name";
    private static final String OIDC_Account  = "preferred_username";

    private static final String OIDC_Mail     = "email";
    private static final String OIDC_Phone    = "phone_number";
    // Casdoor embeds its raw user object into tokens, where the phone number arrives as the
    // non-standard "phone" claim and "phone_number" is absent; read it as a fallback.
    private static final String OIDC_Phone_Casdoor = "phone";
    private static final String OIDC_Picture  = "picture";
    // Casdoor 自定义用户字段（钉钉头像 URL），标准 picture 缺失时回退读取。
    private static final String OIDC_Picture_Casdoor = "oauth_DingTalk_avatarUrl";
    // DingTalk directory department claims relayed by the IdP (e.g. Logto custom claims).
    // Raw pass-through only — normalization/parsing happens console-side (DingDeptClaimParser).
    private static final String OIDC_DeptIds   = "dingtalk_dept_ids";
    private static final String OIDC_DeptNames = "dingtalk_dept_names";
    private static final String OIDC_DingtalkUserId = "dingtalk_userid";

    public UserData fetchUserInfo(String idToken) {
        DecodedJWT decodedJWT = JWT.decode(idToken);
        String externalUID = decodedJWT.getClaim(OIDC_UID).asString();
        if (StringUtils.isBlank(externalUID)) {
            throw ThirdPartyApiException.as().with(OidcI18nKey.OIDC_VERIFY_TOKEN_MISSING_UNIQUE_ID_ERROR);
        }

        UserData userData = new UserData();
        userData.setExternalUID(externalUID);
        userData.setUserName(decodedJWT.getClaim(OIDC_UserName).asString());
        userData.setEmail(decodedJWT.getClaim(OIDC_Mail).asString());
        String phone = decodedJWT.getClaim(OIDC_Phone).asString();
        if (StringUtils.isBlank(phone)) {
            phone = decodedJWT.getClaim(OIDC_Phone_Casdoor).asString();
        }
        userData.setPhone(phone);
        userData.setBindAccount(decodedJWT.getClaim(OIDC_Account).asString());
        userData.setAvatar(decodedJWT.getClaim(OIDC_Picture).asString());
        if (StringUtils.isBlank(userData.getAvatar())) {
            userData.setAvatar(decodedJWT.getClaim(OIDC_Picture_Casdoor).asString());
        }
        userData.setDeptIds(readRawClaim(decodedJWT, OIDC_DeptIds));
        userData.setDeptNames(readRawClaim(decodedJWT, OIDC_DeptNames));
        userData.setAccessToken(idToken);
        return userData;
    }

    /**
     * Reads a claim as a raw string without interpreting its content. The IdP-side assembly of
     * the department claims is outside this repo (research E15: single value / delimited string /
     * JSON array shapes all observed in the wild), so every scalar shape is passed through as-is:
     * string claim → verbatim; numeric scalar claim → its decimal string; array claim (the
     * dingtalk dept_id_list shape) → re-serialized as a JSON array string. Missing claim → null.
     * The console-side parser owns all normalization and never trusts this value.
     */
    private static String readRawClaim(DecodedJWT decodedJWT, String claimName) {
        try {
            String raw = decodedJWT.getClaim(claimName).asString();
            if (raw != null) {
                return raw;
            }
            Long numeric = decodedJWT.getClaim(claimName).asLong();
            if (numeric != null) {
                return String.valueOf(numeric);
            }
            List<String> list = decodedJWT.getClaim(claimName).asList(String.class);
            if (list != null && !list.isEmpty()) {
                return JsonUtils.toJson(list);
            }
        } catch (Exception e) {
            log.warn("oidc claim {} has an unsupported shape — ignored: {}", claimName, e.getMessage());
        }
        return null;
    }

    /**
     * R14 claim-source fallback (design §13.1): when the id_token carried no department claims,
     * read dingtalk_dept_ids/names from the access_token payload of the same code exchange
     * (observed Logto shape — dept claims live ONLY in the access_token). JWT.decode without
     * verification mirrors the fetchUserInfo pattern: the token arrives directly from the IdP's
     * TLS response (not client input), it is never used for identity, and the console-side parser
     * re-validates/truncates every value. Opaque (non-JWT) access tokens or any decode failure
     * are swallowed — dept claims simply stay null and the feature stays dormant; login is never
     * blocked. Only ever called on the first (real code-exchange) path — the completion replay
     * has no access_token; there the csrf-row carry-through covers provisioning (design §13.3).
     */
    public static void fillDeptClaimsFromAccessToken(UserData userData, String accessToken) {
        // Every gate branch is deliberately SILENT (anti spam): the blank-accessToken branch is hit
        // by EVERY SPI replay (completion replay AND the sso-login replay of every existing user —
        // no code exchange there), so a log line on it would be per-login noise; the deptIds-present
        // branch fires for every id_token-claim IdP. The "claim source missing entirely" negative
        // signal stays visible via the fetchTokens responseKeys/accessTokenPresent log, which only
        // the first (real code-exchange) path ever reaches.
        if (userData == null || StringUtils.isNotBlank(userData.getDeptIds()) || StringUtils.isBlank(accessToken)) {
            return;
        }
        try {
            DecodedJWT decoded = JWT.decode(accessToken);
            // R14 diagnostics: claim KEY NAMES only — claim values may carry personal data and
            // are never logged (R11).
            Map<String, Claim> claims = decoded.getClaims();
            log.info("oidc access_token dept claim probe — jwtDecodeOk: true, claimKeys: {}, hasDingtalkDeptIds: {}, hasDingtalkDeptNames: {}",
                claims.keySet(), claims.containsKey(OIDC_DeptIds), claims.containsKey(OIDC_DeptNames));
            userData.setDeptIds(readRawClaim(decoded, OIDC_DeptIds));
            userData.setDeptNames(readRawClaim(decoded, OIDC_DeptNames));
        } catch (Exception e) {
            // log the exception CLASS NAME only — some java-jwt decode exceptions embed the raw
            // token segment in their message (e.g. 3-part dot-separated, base64url-decodable but
            // not valid JSON), which could leak personal claims (R11).
            log.warn("oidc access_token dept claim extraction failed — accessTokenPresent: true, jwtDecodeOk: false — ignored (login unaffected): {}", e.getClass().getSimpleName());
        }
    }

    public static void fillDingtalkUserIdFromAccessToken(UserData userData, String accessToken) {
        if (userData == null || StringUtils.isBlank(accessToken)) {
            return;
        }
        try {
            userData.setDingtalkUserId(JWT.decode(accessToken).getClaim(OIDC_DingtalkUserId).asString());
        } catch (Exception e) {
            log.warn("oidc access_token DingTalk user claim unavailable (login unaffected): {}", e.getClass().getSimpleName());
        }
    }
}
