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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.clouddm.console.web.global.mcp.McpSessionManager;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.rdp.service.impl.RdpUserServiceImpl;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * D-05 (task 10-25-exec-safety-identity-guards M2): a DISABLED account must never pass AK/SK
 * authentication. The fix is a service-layer single point — {@code RdpUserServiceImpl.getUserByAk}
 * switched from {@code queryByAccessKey} (all rows) to the new {@code queryActiveByAccessKey}
 * (own row enabled AND, for sub-accounts, an existing enabled primary row — a missing parent row
 * fails CLOSED). All three auth consumers (Open API interceptor, MCP interceptor, worker-heartbeat
 * identity check) therefore reject through their PRE-EXISTING null branches with
 * {@code USER_NOT_EXIST} (HTTP 498) — the disable state is never disclosed (parity with the web
 * login's {@code LoginServiceImpl.checkAccountStatus} disable rejection).
 * <p>
 * Coverage shape (no DB in unit tests): the three-state matrix (disabled sub / disabled primary /
 * re-enabled) lives in the SQL — pinned here as the mapper-XML statement pin (the seven-pin
 * pattern); the manager pins prove the null→498 wiring on BOTH consumption points plus the
 * contrast that a re-enabled (active) account proceeds to signature verification (497 on a wrong
 * signature — NOT 498), and the service pin proves the single-point switch itself.
 * <p>
 * Discipline: JUnit4 + hand-written mocks + ReflectionTestUtils (no Spring context / MockMvc /
 * mockStatic); zero real credentials anywhere (round-tripped test-only keys).
 */
public class OpenApiAuthDisableTest {

    private static final String AK          = "ak-test-disabled-matrix";
    private static final int    USER_NOT_EXIST  = 498;
    private static final int    SIGNATURE_ERROR = 497;

    private DmAuthUserMapper    userMapper;

    // ==================================================================================
    // A. the service-layer single point: getUserByAk → queryActiveByAccessKey
    // ==================================================================================

    private RdpUserServiceImpl userService() {
        RdpUserServiceImpl service = new RdpUserServiceImpl();
        AuthDal authDal = mock(AuthDal.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        return service;
    }

    @Test
    public void getUserByAk_switchedToActiveOnlyStatement_neverTheAllRowsStatement() {
        DmAuthUserDO active = activeUser();
        when(userMapper.queryActiveByAccessKey(AK)).thenReturn(active);

        assertSame("the active account resolves verbatim (no extra filtering in the service)",
            active, userService().getUserByAk(AK));

        verify(userMapper).queryActiveByAccessKey(AK);
        verify(userMapper, never()).queryByAccessKey(anyString()); // the switch is the fix — pinned
    }

    @Test
    public void getUserByAk_disabledAccountResolvesNull_sqlLevelRejection() {
        // disabled sub / disabled primary / missing parent row: the SQL filters all three shapes
        // to zero rows (the three-state matrix lives in the statement, pinned in section D below)
        when(userMapper.queryActiveByAccessKey(AK)).thenReturn(null);

        assertNull(userService().getUserByAk(AK));
    }

    @Test
    public void getUserByAk_blankAk_nullWithoutAnyLookup() {
        assertNull(userService().getUserByAk("  "));
        assertNull(userService().getUserByAk(null));
        verifyNoInteractions(userMapper);
    }

    // ==================================================================================
    // B. the Open API consumption point (OpenApiSessionManager.preHandle)
    // ==================================================================================

    private DmUserService      dmUserService;
    private OpenApiSessionManager openApiManager;
    private HttpServletRequest request;
    private HttpServletResponse    response;

    @Before
    public void setUp() {
        userMapper = mock(DmAuthUserMapper.class);

        openApiManager = new OpenApiSessionManager("/api/open");
        dmUserService = mock(DmUserService.class);
        ReflectionTestUtils.setField(openApiManager, "dmUserService", dmUserService);

        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
    }

    private void stubOpenApiRequest() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/open/dbchange/tickets");
        when(request.getParameter("AccessKeyId")).thenReturn(AK);
        when(request.getParameter("Signature")).thenReturn("wrong-signature");
        when(request.getParameter("SignatureMethod")).thenReturn("HmacSHA256");
        when(request.getParameter("SignatureNonce")).thenReturn("nonce-1");
        when(request.getParameter("Timestamp")).thenReturn(String.valueOf(System.currentTimeMillis()));
        when(request.getParameter("BodyDigest")).thenReturn("digest-1");
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
    }

    private static DmAuthUserDO activeUser() {
        DmAuthUserDO user = new DmAuthUserDO();
        user.setUid("uid-openapi-test");
        user.setAccessKey(AK);
        // test-only key material (never a real credential): round-tripped through the default-key
        // crypt so the interceptor's decrypt yields a deterministic secret
        user.setSecretKey(CryptService.INSTANCE.encryptUseDefaultKeyAndSalt("test-sk-not-real"));
        user.setAccountType(AccountType.PRIMARY_ACCOUNT);
        user.setRoleId(1L);
        return user;
    }

    @Test
    public void openApi_disabledAccount_userNotExistRejection_noIdentityAttributes() throws Exception {
        stubOpenApiRequest();
        when(dmUserService.getUserByAk(AK)).thenReturn(null); // disabled → the SQL returned no row

        assertFalse(openApiManager.preHandle(request, response, new Object()));

        verify(response).setStatus(USER_NOT_EXIST); // the pre-existing error code — no disable leak
        verify(request, never()).setAttribute(eq(DmUserService.UID), any());
        verify(request, never()).setAttribute(eq(DmUserService.PUID), any());
    }

    @Test
    public void openApi_reEnabledAccount_proceedsToSignatureCheck_wrongSignatureIs497Not498() throws Exception {
        // 重新启用三态对照: an ACTIVE account passes the disable gate and reaches the signature
        // comparison — the wrong signature yields SIGNATURE_ERROR (497), proving the 498 above is
        // specific to the disabled/unresolvable state, not a blanket rejection
        stubOpenApiRequest();
        when(dmUserService.getUserByAk(AK)).thenReturn(activeUser());

        assertFalse(openApiManager.preHandle(request, response, new Object()));

        verify(response).setStatus(SIGNATURE_ERROR);
        verify(response, never()).setStatus(USER_NOT_EXIST);
    }

    @Test
    public void openApi_nonOpenApiUri_passesThrough_withoutAnyLookup() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/entry/other");

        assertTrue(openApiManager.preHandle(request, response, new Object()));

        verify(dmUserService, never()).getUserByAk(anyString());
    }

    // ==================================================================================
    // C. the MCP consumption point (McpSessionManager.preHandle — same root, same rejection)
    // ==================================================================================

    private RdpUserService     rdpUserService;
    private McpSessionManager  mcpManager;

    private void setUpMcp() {
        mcpManager = new McpSessionManager("/mcp");
        rdpUserService = mock(RdpUserService.class);
        ReflectionTestUtils.setField(mcpManager, "rdpUserService", rdpUserService);
    }

    private void stubMcpRequest() throws Exception {
        when(request.getRequestURI()).thenReturn("/mcp/message");
        when(request.getParameter("AccessKeyId")).thenReturn(AK);
        when(request.getParameter("Signature")).thenReturn("wrong-signature");
        when(request.getParameter("SignatureMethod")).thenReturn("HmacSHA256");
        when(request.getParameter("SignatureNonce")).thenReturn("nonce-2");
        when(request.getParameter("Timestamp")).thenReturn(String.valueOf(System.currentTimeMillis()));
        when(request.getParameter("BodyDigest")).thenReturn(OpenApiSigner.digestBody(new byte[0]));
        when(response.getWriter()).thenReturn(new PrintWriter(new StringWriter()));
    }

    @Test
    public void mcp_disabledAccount_userNotExistRejection_sameRootAsOpenApi() throws Exception {
        setUpMcp();
        stubMcpRequest();
        when(rdpUserService.getUserByAk(AK)).thenReturn(null); // the shared service single point

        assertFalse(mcpManager.preHandle(request, response, new Object()));

        verify(response).setStatus(USER_NOT_EXIST);
        verify(request, never()).setAttribute(eq(RdpUserService.UID), any());
        verify(request, never()).setAttribute(eq(RdpUserService.PUID), any());
    }

    @Test
    public void mcp_reEnabledAccount_wrongSignatureIs497Not498() throws Exception {
        setUpMcp();
        stubMcpRequest();
        when(rdpUserService.getUserByAk(AK)).thenReturn(activeUser());

        assertFalse(mcpManager.preHandle(request, response, new Object()));

        verify(response).setStatus(SIGNATURE_ERROR);
        verify(response, never()).setStatus(USER_NOT_EXIST);
    }

    // ==================================================================================
    // D. mapper XML pins (M2.5 — the seven-pin pattern: statement text read off the XML on the
    //    classpath; mock-level tests cannot observe SQL content). The three-state disable matrix
    //    (disabled sub / disabled primary / re-enabled) is exactly this statement's semantics.
    // ==================================================================================

    private static String statement(String xml, String openTag, String closeTag) {
        int start = xml.indexOf(openTag);
        assertTrue("statement missing: " + openTag, start >= 0);
        int end = xml.indexOf(closeTag, start);
        assertTrue("statement unclosed: " + openTag, end > start);
        return xml.substring(start, end).replaceAll("\\s+", " ");
    }

    @Test
    public void queryActiveByAccessKey_sqlCarriesOwnAndPrimaryDisableGates_failClosed() throws Exception {
        try (java.io.InputStream in = getClass().getClassLoader()
                .getResourceAsStream("mybatis/mapper/DmAuthUserMapper.xml")) {
            assertNotNull("DmAuthUserMapper.xml must be on the test classpath", in);
            String xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String stmt = statement(xml, "<select id=\"queryActiveByAccessKey\"", "</select>");

            assertTrue("the AK predicate survives", stmt.contains("access_key = #{accessKey}"));
            assertTrue("own-row disable gate (禁用子账号/禁用主账号自身)", stmt.contains("disable = 0"));
            assertTrue("primary accounts (no parent) pass on their own state",
                stmt.contains("parent_id IS NULL OR parent_id &lt;= 0"));
            assertTrue("sub-accounts require an EXISTING enabled primary row (missing parent fails CLOSED)",
                stmt.contains("EXISTS (") && stmt.contains("p.id = dm_auth_user.parent_id")
                    && stmt.contains("p.disable = 0"));
        }
    }

    @Test
    public void queryByAccessKey_untouched_additiveDiscipline() throws Exception {
        try (java.io.InputStream in = getClass().getClassLoader()
                .getResourceAsStream("mybatis/mapper/DmAuthUserMapper.xml")) {
            assertNotNull(in);
            String xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String legacy = statement(xml, "<select id=\"queryByAccessKey\"", "</select>");

            // the legacy all-rows statement stays byte-stable in semantics: AK-uniqueness
            // generation (NamingDaoImpl.genAccessKey) MUST keep seeing disabled accounts' keys
            assertTrue(legacy.contains("access_key = #{accessKey}"));
            assertFalse("no disable filter may leak into the all-rows statement",
                legacy.contains("disable"));
            assertFalse(legacy.contains("EXISTS"));
        }
    }

    // ==================================================================================
    // E. worker-heartbeat identity (the third getUserByAk consumer): the disabled rejection
    //    rides the shared null branch — asserted at the service seam (no RSocket harness here;
    //    ConsoleStatusRServiceProvider.checkAndMaintainHb maps null → WorkerState.NOT_EXIST).
    // ==================================================================================

    @Test
    public void heartbeatIdentityConsumer_readsTheSameActiveOnlySeam() {
        when(userMapper.queryActiveByAccessKey(AK)).thenReturn(null);
        // the worker-heartbeat identity check consumes the same single point
        // (null → its pre-existing WorkerState.NOT_EXIST branch)
        assertNull(userService().getUserByAk(AK));
        verify(userMapper).queryActiveByAccessKey(AK);
    }
}
