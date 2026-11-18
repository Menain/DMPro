package com.clougence.clouddm.console.web.global.handler;

import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.rdp.component.openapi.CachedBodyHttpServletRequest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class RequestTraceFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpServletRequest logged = request instanceof CachedBodyHttpServletRequest ? request
            : new ContentCachingRequestWrapper(request, 32768);
        String id = RequestLogContext.id(logged);
        String previous = MDC.get("requestId");
        MDC.put("requestId", id);
        response.setHeader("X-Request-Id", id);
        long start = System.nanoTime();
        boolean statusProbe = "/api/entry/dmGlobalSettings".equals(logged.getRequestURI());
        try {
            (statusProbe ? log.atDebug() : log.atInfo()).log("[HttpRequest] start requestId={}, method={}, path={}, params={}, body={}", id,
                logged.getMethod(), RequestLogContext.text(logged.getRequestURI()),
                RequestLogContext.parameters(logged), RequestLogContext.body(logged));
            chain.doFilter(logged, response);
        } catch (IOException | ServletException | RuntimeException e) {
            logged.setAttribute(RequestLogContext.FAILED, true);
            throw e;
        } finally {
            long costMs = (System.nanoTime() - start) / 1_000_000;
            boolean failed = Boolean.TRUE.equals(logged.getAttribute(RequestLogContext.FAILED));
            var level = statusProbe ? (failed || response.getStatus() >= 400 || costMs > 1500 ? log.atWarn() : log.atDebug()) : log.atInfo();
            level.log("[HttpRequest] end requestId={}, method={}, path={}, status={}, businessError={}, costMs={}, uid={}, params={}, body={}",
                id, logged.getMethod(), RequestLogContext.text(logged.getRequestURI()), response.getStatus(),
                failed, costMs,
                logged.getAttribute(DmUserService.UID), RequestLogContext.parameters(logged), RequestLogContext.body(logged));
            if (previous == null) MDC.remove("requestId");
            else MDC.put("requestId", previous);
        }
    }
}
