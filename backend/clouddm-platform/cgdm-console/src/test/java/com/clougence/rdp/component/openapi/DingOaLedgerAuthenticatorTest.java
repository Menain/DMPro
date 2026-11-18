package com.clougence.rdp.component.openapi;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.clouddm.console.web.controller.openapi.DbChangeOpenApi;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerListFO;
import com.clougence.clouddm.console.web.service.governance.GovOpenApiService;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;

public class DingOaLedgerAuthenticatorTest {
    private static final String SECRET = "test-connector-secret";
    private static final String AK = "test-service-account-ak";
    private final SystemDal configs = mock(SystemDal.class);
    private final DmUserService users = mock(DmUserService.class);
    private final GovOpenApiService service = mock(GovOpenApiService.class);
    private final com.clougence.clouddm.console.web.component.bridge.TicketSelectionPublicLinkService previews =
        mock(com.clougence.clouddm.console.web.component.bridge.TicketSelectionPublicLinkService.class);
    private DingOaLedgerAuthenticator auth;
    private OpenApiSessionManager manager;
    private MockMvc mvc;
    private DmAuthUserDO user;

    @Before
    public void setup() {
        auth = new DingOaLedgerAuthenticator();
        ReflectionTestUtils.setField(auth, "systemDal", configs);
        ReflectionTestUtils.setField(auth, "dmUserService", users);
        when(configs.fetchSystemConf("dingOaLedgerApiSecret"))
            .thenReturn(CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(SECRET));
        when(configs.fetchSystemConf("dingOaLedgerAccessKey")).thenReturn(AK);
        user = new DmAuthUserDO();
        user.setUid("tenant-a");
        user.setAccountType(AccountType.PRIMARY_ACCOUNT);
        when(users.getUserByAk(AK)).thenReturn(user);
        manager = new OpenApiSessionManager("/api/open");
        ReflectionTestUtils.setField(manager, "dingOaLedgerAuthenticator", auth);
        ReflectionTestUtils.setField(manager, "dmUserService", users);
        var controller = new DbChangeOpenApi();
        ReflectionTestUtils.setField(controller, "govOpenApiService", service);
        ReflectionTestUtils.setField(controller, "ticketSelectionPublicLinkService", previews);
        when(service.ledgerListOpen(anyString(), anyString(), any())).thenReturn(List.of());
        when(service.ledgerOptionsOpen(anyString(), anyString(), any())).thenReturn(
            new com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerOptionsVO(
                List.of("9007199254740993", "12"), List.of("生产 DML 工单", "预发 DDL 工单")));
        mvc = MockMvcBuilders.standaloneSetup(controller).addInterceptors(manager).build();
    }

    private static String sign(String timestamp, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(timestamp.getBytes(StandardCharsets.UTF_8)));
    }

    private MockHttpServletRequest signed(String path, String timestamp) throws Exception {
        var request = new MockHttpServletRequest("GET", path);
        request.addHeader(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, timestamp);
        request.addHeader(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(timestamp, SECRET));
        return request;
    }

    @Test
    public void signedPreviewReturnsExactlyRiskAndLinkWithStringTicketIds() throws Exception {
        when(previews.create(eq("tenant-a"), any())).thenReturn(
            new com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerPreviewVO("高", "https://example.com/#/public/tickets?token=test"));
        String ts = Long.toString(System.currentTimeMillis());
        mvc.perform(post(DingOaLedgerAuthenticator.PREVIEW_PATH)
                .header(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, ts)
                .header(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(ts, SECRET))
                .contentType("application/json").content("{\"ticketIds\":[\"51\",\"12\"]}"))
            .andExpect(status().isOk())
            .andExpect(content().json("{\"riskLevel\":\"高\",\"ticketLink\":\"https://example.com/#/public/tickets?token=test\"}", true))
            .andExpect(header().string("Cache-Control", "no-store"));
        verify(previews).create(eq("tenant-a"), argThat(fo -> List.of(51L, 12L).equals(fo.getTicketIds())));
        var response = new MockHttpServletResponse();
        assertFalse(manager.preHandle(signed(DingOaLedgerAuthenticator.PREVIEW_PATH, ts), response, null));
        assertEquals(403, response.getStatus()); // GET is intentionally not authorized for link creation.
    }

    @Test
    public void signatureMatchesAutoOpsTimestampOnlyStandardBase64Contract() throws Exception {
        // Fixed cross-language vector, also reproducible with Python hmac/hashlib/base64.
        assertEquals("ZyA8DP+vbq+okArVTmm21tdGmswdb9I+qFep+3AuonQ=", sign("1730000000000", SECRET));
    }

    @Test
    public void getBindsFiltersAndUsesConfiguredTenantRatherThanCallerIdentity() throws Exception {
        String ts = Long.toString(System.currentTimeMillis());
        mvc.perform(get(DingOaLedgerAuthenticator.LEDGER_PATH)
                .header(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, ts)
                .header(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(ts, SECRET))
                .param("projectName", "灵启项目").param("projectGroupName", "订单产品线")
                .param("involvesDatabaseChange", "是")
                .param("pageNum", "2").param("pageSize", "5").param("puid", "tenant-b"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.keyList[0]").value("9007199254740993"))
            .andExpect(jsonPath("$.valueList[0]").value("生产 DML 工单"))
            .andExpect(jsonPath("$.keyList[1]").value("12"))
            .andExpect(jsonPath("$.valueList[1]").value("预发 DDL 工单"))
            .andExpect(jsonPath("$.keyList.length()").value(2))
            .andExpect(jsonPath("$.valueList.length()").value(2))
            .andExpect(jsonPath("$.data").doesNotExist())
            .andExpect(jsonPath("$.sqlSummary").doesNotExist());
        var capture = org.mockito.ArgumentCaptor.forClass(DbChangeLedgerListFO.class);
        verify(service).ledgerOptionsOpen(eq("tenant-a"), eq("tenant-a"), capture.capture());
        assertEquals("灵启项目", capture.getValue().getProjectName());
        assertEquals("订单产品线", capture.getValue().getProjectGroupName());
        assertEquals("是", capture.getValue().getInvolvesDatabaseChange());
        assertEquals(2, capture.getValue().getPageNum());
        assertEquals(5, capture.getValue().getPageSize());
    }

    @Test
    public void postJsonUsesSameSignatureAndLedgerProjection() throws Exception {
        String ts = Long.toString(System.currentTimeMillis());
        mvc.perform(post(DingOaLedgerAuthenticator.LEDGER_PATH)
                .header(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, ts)
                .header(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(ts, SECRET))
                .contentType("application/json").content("{\"projectName\":\"灵启项目\",\"projectGroupName\":\"订单产品线\",\"involvesDatabaseChange\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.keyList[0]").value("9007199254740993"))
            .andExpect(jsonPath("$.valueList[0]").value("生产 DML 工单"))
            .andExpect(jsonPath("$.keyList[1]").value("12"))
            .andExpect(jsonPath("$.valueList[1]").value("预发 DDL 工单"));
        verify(service).ledgerOptionsOpen(eq("tenant-a"), eq("tenant-a"), argThat(fo ->
            "true".equals(fo.getInvolvesDatabaseChange()) && "灵启项目".equals(fo.getProjectName())
                && "订单产品线".equals(fo.getProjectGroupName())));
    }

    @Test
    public void emptyOptionsAreSerializedAsTwoArraysWithoutEnvelope() throws Exception {
        when(service.ledgerOptionsOpen(anyString(), anyString(), any())).thenReturn(
            new com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerOptionsVO(List.of(), List.of()));
        String ts = Long.toString(System.currentTimeMillis());
        mvc.perform(get(DingOaLedgerAuthenticator.LEDGER_PATH)
                .header(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, ts)
                .header(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(ts, SECRET))
                .param("involvesDatabaseChange", "否"))
            .andExpect(status().isOk())
            .andExpect(content().json("{\"keyList\":[],\"valueList\":[]}", true));
    }

    @Test
    public void rejectsMissingMalformedExpiredFutureAndOverflowTimestamp() throws Exception {
        for (String ts : List.of("", "not-a-number", "0", Long.toString(Long.MAX_VALUE),
                Long.toString(Long.MIN_VALUE), Long.toString(System.currentTimeMillis() - 901000),
                Long.toString(System.currentTimeMillis() + 901000))) {
            var response = new MockHttpServletResponse();
            assertFalse(manager.preHandle(signed(DingOaLedgerAuthenticator.LEDGER_PATH, ts), response, null));
            assertEquals(403, response.getStatus());
        }
        var request = new MockHttpServletRequest("GET", DingOaLedgerAuthenticator.LEDGER_PATH);
        request.addHeader(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, Long.toString(System.currentTimeMillis()));
        assertFalse(manager.preHandle(request, new MockHttpServletResponse(), null));
        verifyNoInteractions(service, users);
    }

    @Test
    public void rejectsWrongSignatureWithoutAkFallbackOrQuery() throws Exception {
        var request = signed(DingOaLedgerAuthenticator.LEDGER_PATH, Long.toString(System.currentTimeMillis()));
        request.removeHeader(DingOaLedgerAuthenticator.SIGNATURE_HEADER);
        request.addHeader(DingOaLedgerAuthenticator.SIGNATURE_HEADER, "invalid");
        request.addHeader("AccessKeyId", AK);
        var response = new MockHttpServletResponse();
        assertFalse(manager.preHandle(request, response, null));
        assertEquals(403, response.getStatus());
        verifyNoInteractions(users, service);
    }

    @Test
    public void connectorSignatureCannotAuthorizeOtherReadsCommandsOrTrailingPaths() throws Exception {
        for (String path : List.of("/api/open/dbchange/releases/execute", "/api/open/dbchange/releases/detail",
                "/api/open/query/execute", DingOaLedgerAuthenticator.LEDGER_PATH + "/")) {
            var request = signed(path, Long.toString(System.currentTimeMillis()));
            request.setMethod("POST");
            var response = new MockHttpServletResponse();
            assertFalse(manager.preHandle(request, response, null));
            assertEquals(403, response.getStatus());
        }
        verifyNoInteractions(configs, users, service);
    }

    @Test
    public void missingSecretOrAccountDisablesConnector() throws Exception {
        when(configs.fetchSystemConf("dingOaLedgerApiSecret")).thenReturn("");
        var response = new MockHttpServletResponse();
        assertFalse(auth.authenticate(signed(DingOaLedgerAuthenticator.LEDGER_PATH,
            Long.toString(System.currentTimeMillis())), response));
        assertEquals(503, response.getStatus());
        when(configs.fetchSystemConf("dingOaLedgerApiSecret"))
            .thenReturn(CryptService.INSTANCE.encryptUseDefaultKeyAndSalt(SECRET));
        when(configs.fetchSystemConf("dingOaLedgerAccessKey")).thenReturn("");
        response = new MockHttpServletResponse();
        assertFalse(auth.authenticate(signed(DingOaLedgerAuthenticator.LEDGER_PATH,
            Long.toString(System.currentTimeMillis())), response));
        assertEquals(503, response.getStatus());
        verifyNoInteractions(users, service);
    }

    @Test
    public void disabledOrMissingAccountCannotReadLedger() throws Exception {
        when(users.getUserByAk(AK)).thenReturn(null);
        var response = new MockHttpServletResponse();
        assertFalse(auth.authenticate(signed(DingOaLedgerAuthenticator.LEDGER_PATH,
            Long.toString(System.currentTimeMillis())), response));
        assertEquals(403, response.getStatus());
        when(users.getUserByAk(AK)).thenReturn(user);
        user.setDisable(true);
        assertFalse(auth.authenticate(signed(DingOaLedgerAuthenticator.LEDGER_PATH,
            Long.toString(System.currentTimeMillis())), new MockHttpServletResponse()));
    }

    @Test
    public void subAccountResolvesParentTenantAndRejectsDisabledParent() throws Exception {
        user.setAccountType(AccountType.SUB_ACCOUNT);
        user.setUid("sub-a");
        user.setParentId(8L);
        var primary = new DmAuthUserDO();
        primary.setUid("tenant-a");
        primary.setAccountType(AccountType.PRIMARY_ACCOUNT);
        when(users.getUserById(8L)).thenReturn(primary);
        var request = signed(DingOaLedgerAuthenticator.LEDGER_PATH, Long.toString(System.currentTimeMillis()));
        assertTrue(manager.preHandle(request, new MockHttpServletResponse(), null));
        assertEquals("tenant-a", request.getAttribute(DmUserService.PUID));
        assertEquals("sub-a", request.getAttribute(DmUserService.UID));
        assertNotNull(request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID));
        primary.setDisable(true);
        assertFalse(auth.authenticate(signed(DingOaLedgerAuthenticator.LEDGER_PATH,
            Long.toString(System.currentTimeMillis())), new MockHttpServletResponse()));
    }
    @Test
    public void connectorHmacCannotCreateReleaseBySelectionToken() throws Exception {
        String ts = Long.toString(System.currentTimeMillis());
        mvc.perform(post("/api/open/dbchange/releases/create-by-token")
                .header(DingOaLedgerAuthenticator.TIMESTAMP_HEADER, ts)
                .header(DingOaLedgerAuthenticator.SIGNATURE_HEADER, sign(ts, SECRET))
                .contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(service, previews);
    }

}
