package com.clougence.clouddm.console.web.global.handler;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.clougence.rdp.component.openapi.OpenApiSessionManager;
import com.clougence.utils.JsonUtils;
import jakarta.servlet.FilterChain;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

public class InitOpenApiUnavailableFilterTest {
    @Test
    public void getAndPostBusinessApiReturnExplicit503InsteadOfStaticResourceFallback() throws Exception {
        for (String method : new String[] {"GET", "POST"}) {
            var filter = new InitOpenApiUnavailableFilter();
            var request = new MockHttpServletRequest(method, "/api/open/dbchange/ledger/list");
            request.addParameter("projectName", "灵启项目");
            request.addParameter("token", "secret-must-not-be-echoed");
            var response = new MockHttpServletResponse();
            var chain = mock(FilterChain.class);
            filter.doFilter(request, response, chain);
            assertEquals(503, response.getStatus());
            assertEquals("no-store", response.getHeader("Cache-Control"));
            var json = JsonUtils.defaultObjectMapper().readTree(response.getContentAsString());
            assertEquals("SERVICE_NOT_READY", json.get("code").asText());
            assertTrue(json.get("msg").asText().contains("initialization/upgrade"));
            assertEquals(response.getHeader("X-Request-Id"), json.get("requestId").asText());
            assertFalse(response.getContentAsString().contains("secret-must-not-be-echoed"));
            verifyNoInteractions(chain);
        }
    }

    @Test
    public void consoleBusinessApiAlsoReturns503InsteadOfStaticResourceFallback() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/entry/govrelease/detail");
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        new InitOpenApiUnavailableFilter().doFilter(request, response, chain);
        assertEquals(503, response.getStatus());
        var json = JsonUtils.defaultObjectMapper().readTree(response.getContentAsString());
        assertEquals("SERVICE_NOT_READY", json.get("code").asText());
        verifyNoInteractions(chain);
    }

    @Test
    public void doesNotBlockStatusSetupOrFrontendRoutes() throws Exception {
        for (String path : new String[] {"/api/entry/dmGlobalSettings", "/api/entry/init/applyConfig",
            "/api/entry/init/ws/install-log", "/api/entry/favicon.ico", "/", "/api/open-other"}) {
            var request = new MockHttpServletRequest("POST", path);
            var response = new MockHttpServletResponse();
            var chain = mock(FilterChain.class);
            new InitOpenApiUnavailableFilter().doFilter(request, response, chain);
            verify(chain).doFilter(request, response);
            assertEquals(200, response.getStatus());
        }
    }

    @Test
    public void preservesExistingRequestIdAndHandlesServletContextPath() throws Exception {
        var request = new MockHttpServletRequest("POST", "/cdm/api/open/dbchange/releases/create-by-token");
        request.setContextPath("/cdm");
        request.setAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID, "trace-123");
        var response = new MockHttpServletResponse();
        new InitOpenApiUnavailableFilter().doFilter(request, response, mock(FilterChain.class));
        assertEquals(503, response.getStatus());
        assertEquals("trace-123", response.getHeader("X-Request-Id"));
    }
}
