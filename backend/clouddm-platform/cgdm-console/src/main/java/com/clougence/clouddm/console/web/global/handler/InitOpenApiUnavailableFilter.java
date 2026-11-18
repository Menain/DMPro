package com.clougence.clouddm.console.web.global.handler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.utils.JsonUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Registered only by the initialization application, which has no business API controllers.
 * Both the Open API and the console business API answer an explicit 503 while the system is in
 * initialization / upgrade mode, instead of falling through to the static-resource handler and
 * logging a misleading NoResourceFoundException. The setup page's own endpoints stay reachable.
 */
@Slf4j
public class InitOpenApiUnavailableFilter extends OncePerRequestFilter {
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals("/api/open") || path.startsWith("/api/open/")) {
            return false;
        }
        if (path.equals("/api/entry") || path.startsWith("/api/entry/")) {
            // the initialization UI needs these to render and drive the setup / upgrade flow
            return path.equals("/api/entry/dmGlobalSettings") || path.equals("/api/entry/favicon.ico")
                   || path.equals("/api/entry/init") || path.startsWith("/api/entry/init/");
        }
        return true;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = RequestLogContext.id(request);
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Request-Id", requestId);
        response.getWriter().write(JsonUtils.toJson(ResWebDataUtils.buildError("SERVICE_NOT_READY",
            "Service is in initialization/upgrade mode. Complete setup or database upgrade in the internal console, then restart the backend in FULL mode.",
            requestId)));
        log.warn("[OpenApiUnavailable] requestId={}, method={}, path={}, mode=init, status=503, params={}",
            requestId, request.getMethod(), RequestLogContext.text(request.getRequestURI()), RequestLogContext.parameters(request));
    }
}
