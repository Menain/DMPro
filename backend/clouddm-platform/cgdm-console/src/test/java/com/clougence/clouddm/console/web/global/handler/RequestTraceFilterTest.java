package com.clougence.clouddm.console.web.global.handler;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.clougence.rdp.component.openapi.CachedBodyHttpServletRequest;
import com.clougence.clouddm.console.web.global.exception.GlobalExceptionHandler;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

public class RequestTraceFilterTest {
    @Test
    public void normalStatusProbesUseDebugAndFailedProbesStayVisible() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(RequestTraceFilter.class);
        var previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start(); logger.addAppender(appender);
        logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
        try {
            var request = new MockHttpServletRequest("POST", "/api/entry/dmGlobalSettings");
            new RequestTraceFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
            assertEquals(2, appender.list.size());
            assertTrue(appender.list.stream().allMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.DEBUG));
            appender.list.clear();
            new RequestTraceFilter().doFilter(new MockHttpServletRequest("POST", "/api/entry/dmGlobalSettings"),
                new MockHttpServletResponse(), (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(503));
            assertEquals(ch.qos.logback.classic.Level.WARN, appender.list.get(appender.list.size() - 1).getLevel());
            assertTrue(appender.list.get(appender.list.size() - 1).getFormattedMessage().contains("status=503"));
            appender.list.clear();
            new RequestTraceFilter().doFilter(new MockHttpServletRequest("POST", "/api/entry/dmGlobalSettings"),
                new MockHttpServletResponse(), (req, res) -> req.setAttribute(RequestLogContext.FAILED, true));
            assertEquals(ch.qos.logback.classic.Level.WARN, appender.list.get(appender.list.size() - 1).getLevel());
            assertTrue(appender.list.get(appender.list.size() - 1).getFormattedMessage().contains("businessError=true"));
        } finally {
            logger.setLevel(previousLevel); logger.detachAppender(appender); appender.stop();
        }
    }

    @Test
    public void diagnosticsShowLedgerParametersAndRedactSecretsNestedDataAndSql() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/open/dbchange/ledger/list");
        request.setContentType("application/json");
        request.addParameter("projectName", "灵启\n项目");
        request.addParameter("Signature", "signature-secret");
        request.addParameter("token", "token-secret");
        request.setContent(("{\"projectGroupName\":\"智能创作\",\"involvesDatabaseChange\":\"错值\","
            + "\"ticketIds\":[51,12],\"password\":\"password-secret\",\"sql\":\"SELECT secret-sql\","
            + "\"projectId\":{\"secret\":\"nested-secret\"}}").getBytes(StandardCharsets.UTF_8));
        var cached = new CachedBodyHttpServletRequest(request);
        String diagnostics = RequestLogContext.parameters(cached) + RequestLogContext.body(cached);
        assertTrue(diagnostics.contains("灵启 项目"));
        assertTrue(diagnostics.contains("智能创作"));
        assertTrue(diagnostics.contains("错值"));
        assertTrue(diagnostics.contains("51,12"));
        for (String secret : List.of("signature-secret", "token-secret", "password-secret", "secret-sql", "nested-secret")) {
            assertFalse(diagnostics, diagnostics.contains(secret));
        }
        assertFalse(diagnostics.contains("\n"));
        assertEquals(RequestLogContext.id(cached), RequestLogContext.id(cached));
        request.setContent("{bad-json-password-secret".getBytes(StandardCharsets.UTF_8));
        assertEquals("[omitted: invalid json]", RequestLogContext.body(new CachedBodyHttpServletRequest(request)));
    }

    @Test
    public void failedBusinessRequestHasOneIdSafeContextAndMdcIsRestored() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start(); logger.addAppender(appender);
        var request = new MockHttpServletRequest("GET", "/api/open/dbchange/ledger/list");
        request.addParameter("projectName", "灵启项目");
        request.addParameter("Signature", "do-not-log");
        var response = new MockHttpServletResponse();
        MDC.put("requestId", "outer");
        try {
            new RequestTraceFilter().doFilter(request, response, (req, res) -> {
                RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((jakarta.servlet.http.HttpServletRequest) req));
                new GlobalExceptionHandler().handleNormalException(new ErrorMessageException("involvesDatabaseChange is required"));
            });
            assertEquals("outer", MDC.get("requestId"));
            String id = response.getHeader("X-Request-Id");
            assertNotNull(id);
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));
            assertTrue(logs.contains("start requestId=" + id));
            assertTrue(logs.contains("exception requestId=" + id));
            assertTrue(logs.contains("end requestId=" + id));
            assertTrue(logs.contains("businessError=true"));
            assertTrue(logs.contains("灵启项目"));
            assertFalse(logs.contains("do-not-log"));
        } finally {
            MDC.remove("requestId"); RequestContextHolder.resetRequestAttributes();
            logger.detachAppender(appender); appender.stop();
        }
    }

    @Test
    public void validationRejectedValuesAreNotLoggedInExceptionText() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start(); logger.addAppender(appender);
        try {
            var binding = new org.springframework.validation.BeanPropertyBindingResult(new java.util.HashMap<>(), "request");
            binding.addError(new org.springframework.validation.FieldError("request", "password", "rejected-secret-value",
                false, null, null, "invalid"));
            var parameter = new org.springframework.core.MethodParameter(
                GlobalExceptionHandler.class.getMethod("handleNormalException", Exception.class), 0);
            var failure = new org.springframework.web.bind.MethodArgumentNotValidException(parameter, binding);
            assertTrue(failure.getMessage().contains("rejected-secret-value"));
            new GlobalExceptionHandler().handleMethodArgumentException(failure);
            assertFalse(appender.list.isEmpty());
            for (ILoggingEvent event : appender.list) {
                assertFalse(event.getFormattedMessage().contains("rejected-secret-value"));
                assertNull(event.getThrowableProxy());
            }
        } finally {
            logger.detachAppender(appender); appender.stop();
        }
    }

    @Test
    public void postBodyCanStillBeConsumedAndMdcIsCleanedAfterFailure() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/open/dbchange/ledger/list");
        request.setContentType("application/json");
        byte[] json = "{\"involvesDatabaseChange\":false}".getBytes(StandardCharsets.UTF_8);
        request.setContent(json);
        var response = new MockHttpServletResponse();
        try {
            new RequestTraceFilter().doFilter(new CachedBodyHttpServletRequest(request), response, (req, res) -> {
                assertArrayEquals(json, req.getInputStream().readAllBytes());
                throw new IllegalStateException("failure");
            });
            fail("expected failure");
        } catch (IllegalStateException expected) {
            assertEquals("failure", expected.getMessage());
        }
        assertNull(MDC.get("requestId"));
        assertEquals(Boolean.TRUE, request.getAttribute(RequestLogContext.FAILED));
    }
}
