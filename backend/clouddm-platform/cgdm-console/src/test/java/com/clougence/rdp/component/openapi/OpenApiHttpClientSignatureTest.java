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
package com.clougence.rdp.component.openapi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.clouddm.console.web.component.config.ConsoleConfig;
import com.clougence.clouddm.console.web.controller.openapi.McpToolsController;
import com.clougence.clouddm.console.web.global.mcp.model.request.ToolCallParams;
import com.clougence.clouddm.console.web.global.mcp.model.response.McpResponse;
import com.clougence.clouddm.console.web.global.mcp.model.response.ToolCallResult;
import com.clougence.clouddm.console.web.global.mcp.utils.Json;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.sun.net.httpserver.HttpServer;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * D-09 (task 10-25-mcp-openapi-signature-align, W5 batch 4): the MCP→open-API forwarding client
 * must sign with the CURRENT hard-cut 7-parameter contract. Before the fix {@code
 * OpenApiHttpClient.genCommonParams} emitted only SignatureMethod/SignatureNonce/AccessKeyId, so
 * every {@code tools/call} forward was rejected by {@link OpenApiSessionManager#preHandle} at the
 * COMMON_PARAMS_HAS_EMTPY guard (HTTP 499) — tools could be listed but never invoked.
 *
 * <p>Coverage shape (three sections):
 * <ul>
 * <li>A — client param-shape pins: all seven signed params + Signature present; Timestamp = decimal
 * epoch millis inside the ±5min window; BodyDigest = SHA-256 lowercase hex over the exact wire
 * bytes (known-answer literal + same-source {@link OpenApiSigner#digestBody} assertion);</li>
 * <li>B — real-interceptor interop: the client output passes the real server interceptor
 * (zero server-side diff — the pre-fix legacy 3-param shape and a tampered body are pinned as the
 * discriminating 499/497 negatives);</li>
 * <li>C — {@code McpToolsController.handleToolCall} forwarding shape over a hand-written JDK
 * HttpServer stub: the wire request (actual query + actual body bytes) satisfies the 7-param
 * contract and the digest is taken over the bytes actually sent.</li>
 * </ul>
 *
 * <p>Discipline: JUnit4 + hand-written mocks/stubs + ReflectionTestUtils (no Spring context /
 * MockMvc / mockStatic; the signer helpers are pure functions called directly). Zero real
 * credentials — test-only AK/SK constants (the SK round-trips the default-key crypt exactly like
 * {@code OpenApiAuthDisableTest}). Server-side validation code is used as-is, never mocked away.
 */
public class OpenApiHttpClientSignatureTest {

    private static final String TEST_AK     = "ak-test-mcp-forward";
    private static final String TEST_SK     = "sk-test-mcp-forward-not-real";
    private static final String HOST        = "127.0.0.1:8222";
    private static final String APPROVE_URI = "/api/open/dbchange/tickets/approve";

    private static final long   SKEW_MILLIS = 5L * 60 * 1000;

    /** Canonical SHA-256 of the empty string (server convention: null and empty bodies share it). */
    private static final String EMPTY_BODY_DIGEST = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    /** Known body + its SHA-256 lowercase hex, computed independently (sha256sum) — known-answer pin. */
    private static final String TICKET_BODY        = "{\"ticketId\":100}";
    private static final String TICKET_BODY_DIGEST = "919bbb8535ee86b4ad4e0a282958e761316bae21edd51a06a5de4967e95f668c";

    private static OpenApiHttpClient client() {
        return new OpenApiHttpClient(HOST, 120, TEST_AK, TEST_SK);
    }

    // ==================================================================================
    // A. client param-shape pins (prd A1)
    // ==================================================================================

    /** Seven signed params + Signature all present; Timestamp/BodyDigest/Method/Path conventions pinned. */
    @Test
    public void genCommonParams_signedParamShape_timestampDigestAndRouteConventions() {
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, TICKET_BODY.getBytes(StandardCharsets.UTF_8));

        assertEquals("exactly the 7 signed params + Signature", 8, params.size());
        assertEquals(TEST_AK, params.get("AccessKeyId"));
        assertEquals("HmacSHA1", params.get("SignatureMethod"));
        assertNotNull(params.get("SignatureNonce"));
        assertFalse(params.get("SignatureNonce").isBlank());
        assertNotNull(params.get("Signature"));
        assertEquals("POST", params.get("HttpMethod"));
        assertEquals(APPROVE_URI, params.get("Path"));

        // Timestamp: decimal epoch-millis string, parseable, inside the server's ±5min window
        String ts = params.get("Timestamp");
        assertNotNull(ts);
        assertTrue("Timestamp must be decimal epoch millis, was: " + ts, ts.matches("\\d+"));
        long tsValue = Long.parseLong(ts);
        assertTrue("Timestamp must be fresh", Math.abs(System.currentTimeMillis() - tsValue) <= SKEW_MILLIS);
        assertTrue(OpenApiSigner.isTimestampFresh(ts, SKEW_MILLIS));

        // BodyDigest: lowercase hex SHA-256 over the body bytes — known-answer literal AND
        // same-source (the server validates through OpenApiSigner.digestBody)
        String digest = params.get("BodyDigest");
        assertEquals("known-answer digest of the body", TICKET_BODY_DIGEST, digest);
        assertEquals("same source as the server algorithm",
            OpenApiSigner.digestBody(TICKET_BODY.getBytes(StandardCharsets.UTF_8)), digest);
        assertTrue("digest must be 64-char lowercase hex", digest.matches("[0-9a-f]{64}"));
    }

    /** The client Signature is verifiable by the exact server-side recomputation. */
    @Test
    public void genCommonParams_signatureMatchesServerSideRecomputation() {
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, TICKET_BODY.getBytes(StandardCharsets.UTF_8));

        // recompute precisely the way OpenApiSessionManager.preHandle does (same key set, same helpers)
        Map<String, String> paramToSign = new HashMap<>();
        paramToSign.put("SignatureMethod", params.get("SignatureMethod"));
        paramToSign.put("SignatureNonce", params.get("SignatureNonce"));
        paramToSign.put("AccessKeyId", params.get("AccessKeyId"));
        paramToSign.put("Timestamp", params.get("Timestamp"));
        paramToSign.put("BodyDigest", params.get("BodyDigest"));
        paramToSign.put("HttpMethod", "POST");
        paramToSign.put("Path", APPROVE_URI);
        String regenSignature = OpenApiSigner.signString(OpenApiSigner.composeStringToSign(paramToSign), TEST_SK);

        assertEquals("client signature must verify under the server's recomputation",
            regenSignature, params.get("Signature"));
    }

    /** Empty and null bodies resolve to the canonical empty digest (server's null/empty convention). */
    @Test
    public void genCommonParams_emptyAndNullBody_canonicalEmptyDigest() {
        assertEquals(EMPTY_BODY_DIGEST, client().genCommonParams("POST", APPROVE_URI, new byte[0]).get("BodyDigest"));
        assertEquals(EMPTY_BODY_DIGEST, client().genCommonParams("POST", APPROVE_URI, null).get("BodyDigest"));
    }

    /** Multibyte content: the digest is taken over the UTF-8 wire bytes (server caches raw bytes). */
    @Test
    public void genCommonParams_utf8MultibyteBody_digestOverUtf8WireBytes() {
        String content = "{\"approver\":\"张三\",\"comment\":\"同意发布\"}";
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, content.getBytes(StandardCharsets.UTF_8));

        String digest = params.get("BodyDigest");
        assertEquals("digest over the UTF-8 wire bytes (same-source server algorithm)",
            OpenApiSigner.digestBody(content.getBytes(StandardCharsets.UTF_8)), digest);
        assertFalse("the UTF-8 convention is pinned: another charset's bytes digest differently",
            digest.equals(OpenApiSigner.digestBody(content.getBytes(StandardCharsets.UTF_16))));

        // the signature still verifies server-side over the multibyte body's digest
        Map<String, String> paramToSign = new HashMap<>();
        paramToSign.put("SignatureMethod", params.get("SignatureMethod"));
        paramToSign.put("SignatureNonce", params.get("SignatureNonce"));
        paramToSign.put("AccessKeyId", params.get("AccessKeyId"));
        paramToSign.put("Timestamp", params.get("Timestamp"));
        paramToSign.put("BodyDigest", digest);
        paramToSign.put("HttpMethod", "POST");
        paramToSign.put("Path", APPROVE_URI);
        assertEquals(OpenApiSigner.signString(OpenApiSigner.composeStringToSign(paramToSign), TEST_SK),
            params.get("Signature"));
    }

    /** The URL query carries the six wire params, lexicographically sorted (AccessKeyId first). */
    @Test
    public void genFullUrl_carriesWireParams_sortedQuery() {
        OpenApiHttpClient client = client();
        Map<String, String> params = client.genCommonParams("POST", APPROVE_URI, TICKET_BODY.getBytes(StandardCharsets.UTF_8));
        String url = client.genFullUrl(APPROVE_URI, params);

        assertTrue(url.startsWith("http://" + HOST + APPROVE_URI + "?"));
        String query = url.substring(url.indexOf('?') + 1);
        for (String key : new String[] { "AccessKeyId", "Signature", "SignatureMethod", "SignatureNonce", "Timestamp", "BodyDigest" }) {
            assertTrue("query must carry " + key, query.contains(key + "="));
        }
        assertFalse("HttpMethod is derived server-side, never sent", query.contains("HttpMethod="));
        assertFalse("Path is derived server-side, never sent", query.contains("Path="));
        assertTrue("params are lexicographically sorted — AccessKeyId first", query.startsWith("AccessKeyId="));
    }

    // ==================================================================================
    // B. real-interceptor interop — server side ZERO diff (prd A2: OpenApiSessionManager used
    //    as-is; the client output must pass it, and the pre-fix shape must fail it)
    // ==================================================================================

    private static final int COMMON_PARAMS_HAS_EMTPY = 499;
    private static final int SIGNATURE_ERROR         = 497;

    private DmAuthUserDO activeUser() {
        DmAuthUserDO user = new DmAuthUserDO();
        user.setUid("uid-mcp-forward-test");
        user.setAccessKey(TEST_AK);
        // test-only key material (never a real credential): round-tripped through the default-key
        // crypt so the interceptor's decrypt yields TEST_SK (OpenApiAuthDisableTest pattern)
        user.setSecretKey(CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(TEST_SK));
        user.setAccountType(AccountType.PRIMARY_ACCOUNT);
        user.setRoleId(1L);
        return user;
    }

    private OpenApiSessionManager realManager() {
        OpenApiSessionManager manager = new OpenApiSessionManager("/api/open");
        DmUserService dmUserService = mock(DmUserService.class);
        when(dmUserService.getUserByAk(TEST_AK)).thenReturn(activeUser());
        ReflectionTestUtils.setField(manager, "dmUserService", dmUserService);
        return manager;
    }

    private HttpServletRequest stubRequest(Map<String, String> params, byte[] body) throws Exception {
        HttpServletRequest raw = mock(HttpServletRequest.class);
        when(raw.getRequestURI()).thenReturn(APPROVE_URI);
        when(raw.getMethod()).thenReturn("POST");
        for (Map.Entry<String, String> entry : params.entrySet()) {
            when(raw.getParameter(entry.getKey())).thenReturn(entry.getValue());
        }
        when(raw.getInputStream()).thenReturn(servletInputStream(body));
        return raw;
    }

    private static ServletInputStream servletInputStream(byte[] bytes) {
        ByteArrayInputStream buffer = new ByteArrayInputStream(bytes);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return buffer.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read() {
                return buffer.read();
            }

            @Override
            public int read(byte[] b, int off, int len) {
                return buffer.read(b, off, len);
            }
        };
    }

    /** The fixed client's output passes the REAL, unmodified OpenApiSessionManager interceptor. */
    @Test
    public void clientOutput_passesRealOpenApiSessionManager_identityAttributesSet() throws Exception {
        byte[] bodyBytes = TICKET_BODY.getBytes(StandardCharsets.UTF_8);
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, bodyBytes);

        HttpServletRequest raw = stubRequest(params, bodyBytes);
        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(raw);
        HttpServletResponse response = mock(HttpServletResponse.class);

        assertTrue("the 7-param client output must pass the real interceptor",
            realManager().preHandle(cached, response, new Object()));

        verify(raw).setAttribute(DmUserService.UID, "uid-mcp-forward-test");
        verify(raw).setAttribute(DmUserService.PUID, "uid-mcp-forward-test"); // primary account → PUID = own uid
        verify(response, never()).setStatus(anyInt());
    }

    /**
     * Discriminating negative: params signed over body A but the request carries body B →
     * the real interceptor rejects with SIGNATURE_ERROR (497) — the digest binds the signature
     * to the bytes actually sent.
     */
    @Test
    public void bodyTamperedAfterSigning_realInterceptorRejects497() throws Exception {
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, TICKET_BODY.getBytes(StandardCharsets.UTF_8));
        byte[] tamperedBody = "{\"ticketId\":999}".getBytes(StandardCharsets.UTF_8);

        HttpServletRequest raw = stubRequest(params, tamperedBody);
        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(raw);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        assertFalse(realManager().preHandle(cached, response, new Object()));
        verify(response).setStatus(SIGNATURE_ERROR);
    }

    /**
     * 路由绑定判别臂：签名按 A 路径生成，请求改投 B 路径 → 真实拦截器 497。
     */
    @Test
    public void signatureForOnePath_replayedOnAnotherPath_realInterceptorRejects497() throws Exception {
        byte[] bodyBytes = TICKET_BODY.getBytes(StandardCharsets.UTF_8);
        Map<String, String> params = client().genCommonParams("POST", APPROVE_URI, bodyBytes);

        HttpServletRequest raw = mock(HttpServletRequest.class);
        when(raw.getRequestURI()).thenReturn("/api/open/dbchange/tickets/reject");
        when(raw.getMethod()).thenReturn("POST");
        for (Map.Entry<String, String> entry : params.entrySet()) {
            when(raw.getParameter(entry.getKey())).thenReturn(entry.getValue());
        }
        when(raw.getInputStream()).thenReturn(servletInputStream(bodyBytes));
        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(raw);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        assertFalse(realManager().preHandle(cached, response, new Object()));
        verify(response).setStatus(SIGNATURE_ERROR);
    }

    /**
     * 预修复缺陷端到端固定：legacy 3-param shape（仅 SignatureMethod/Nonce/AK）命中真实拦截器
     * 的 COMMON_PARAMS_HAS_EMTPY 守卫（499）。
     */
    @Test
    public void legacyThreeParamShape_realInterceptorRejects499() throws Exception {
        Map<String, String> legacy = new HashMap<>();
        legacy.put("SignatureMethod", "HmacSHA1");
        legacy.put("SignatureNonce", "nonce-legacy-3param");
        legacy.put("AccessKeyId", TEST_AK);
        legacy.put("Signature", OpenApiSigner.signString(OpenApiSigner.composeStringToSign(legacy), TEST_SK));

        HttpServletRequest raw = stubRequest(legacy, TICKET_BODY.getBytes(StandardCharsets.UTF_8));
        CachedBodyHttpServletRequest cached = new CachedBodyHttpServletRequest(raw);
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));

        assertFalse(realManager().preHandle(cached, response, new Object()));
        verify(response).setStatus(COMMON_PARAMS_HAS_EMTPY);
    }

    // ==================================================================================
    // C. McpToolsController forwarding shape (prd A2) — hand-written JDK HttpServer stub
    //    captures the ACTUAL wire request produced by handleToolCall → doJsonPost
    // ==================================================================================

    @Test
    public void mcpToolsController_handleToolCall_wireRequestSatisfiesFiveParamContract() throws Exception {
        final String stubResponsePayload = "{\"code\":0,\"data\":\"ok\"}";
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<byte[]> capturedBody = new AtomicReference<>();
        AtomicReference<Map<String, String>> capturedQuery = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedBody.set(exchange.getRequestBody().readAllBytes());
            Map<String, String> query = new HashMap<>();
            String rawQuery = exchange.getRequestURI().getRawQuery();
            for (String kv : rawQuery.split("&")) {
                int eq = kv.indexOf('=');
                query.put(URLDecoder.decode(kv.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(kv.substring(eq + 1), StandardCharsets.UTF_8));
            }
            capturedQuery.set(query);
            byte[] out = stubResponsePayload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        try {
            McpToolsController controller = new McpToolsController();
            Map<String, String> toolApi = new HashMap<>();
            toolApi.put("dbchange_ticket_approve", APPROVE_URI);
            ReflectionTestUtils.setField(controller, "toolApi", toolApi);
            ConsoleConfig config = new ConsoleConfig();
            config.setOpenApiTimeout(30);
            ReflectionTestUtils.setField(controller, "config", config);
            // Forwarding must use the configured local port, never the client-supplied Host header.
            ReflectionTestUtils.setField(controller, "serverPort", server.getAddress().getPort());

            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("ticketId", 100);
            arguments.put("approver", "张三");
            ToolCallParams callParams = new ToolCallParams();
            ReflectionTestUtils.setField(callParams, "name", "dbchange_ticket_approve");
            ReflectionTestUtils.setField(callParams, "arguments", arguments);
            String expectedBody = Json.toJson(callParams.getArguments());

            McpResponse resp = ReflectionTestUtils.invokeMethod(controller, "handleToolCall", "req-1", TEST_AK, TEST_SK, callParams);

            // the forward reached the tool API carrying the exact arguments JSON as the body
            assertEquals(APPROVE_URI, capturedPath.get());
            assertEquals(expectedBody, new String(capturedBody.get(), StandardCharsets.UTF_8));

            // wire-level 7-param contract (server-side recomputation over the RECEIVED bytes)
            Map<String, String> query = capturedQuery.get();
            assertEquals(TEST_AK, query.get("AccessKeyId"));
            assertEquals("HmacSHA1", query.get("SignatureMethod"));
            assertNotNull(query.get("SignatureNonce"));
            assertNotNull(query.get("Signature"));
            assertTrue("wire Timestamp must be decimal epoch millis", query.get("Timestamp").matches("\\d+"));
            assertTrue("wire Timestamp must be fresh",
                OpenApiSigner.isTimestampFresh(query.get("Timestamp"), SKEW_MILLIS));
            assertEquals("BodyDigest must be taken over the bytes actually sent",
                OpenApiSigner.digestBody(capturedBody.get()), query.get("BodyDigest"));

            Map<String, String> paramToSign = new HashMap<>();
            paramToSign.put("SignatureMethod", query.get("SignatureMethod"));
            paramToSign.put("SignatureNonce", query.get("SignatureNonce"));
            paramToSign.put("AccessKeyId", query.get("AccessKeyId"));
            paramToSign.put("Timestamp", query.get("Timestamp"));
            paramToSign.put("BodyDigest", query.get("BodyDigest"));
            paramToSign.put("HttpMethod", "POST");
            paramToSign.put("Path", capturedPath.get());
            assertEquals("wire Signature must verify under the server's recomputation",
                OpenApiSigner.signString(OpenApiSigner.composeStringToSign(paramToSign), TEST_SK),
                query.get("Signature"));

            // the stub payload flows back into the MCP ToolCallResult envelope
            assertNotNull(resp);
            assertEquals("req-1", resp.getId());
            ToolCallResult result = (ToolCallResult) resp.getResult();
            assertEquals(stubResponsePayload, result.getContent().get(0).getText());
        } finally {
            server.stop(0);
        }
    }
}
