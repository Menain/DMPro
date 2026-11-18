package com.clougence.clouddm.console.web.global.handler;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.fasterxml.jackson.databind.JsonNode;
import com.clougence.utils.JsonUtils;
import com.clougence.rdp.component.openapi.CachedBodyHttpServletRequest;
import com.clougence.rdp.component.openapi.OpenApiSessionManager;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.ContentCachingRequestWrapper;

/** Bounded, allow-listed diagnostics; never log raw headers, query strings or bodies. */
public final class RequestLogContext {
    public static final String FAILED = RequestLogContext.class.getName() + ".failed";
    private static final Set<String> VISIBLE = Set.of("projectName", "projectGroupName", "involvesDatabaseChange",
        "projectId", "projectGroupId", "ticketId", "ticketIds", "releaseId", "stmtId", "groupId", "planId",
        "jobId", "unitId", "revision", "expectedRevision", "ticketType", "promoted", "unassignedOnly",
        "pageNum", "pageSize", "page", "size", "status", "skipOutbound", "approvalRound");

    private RequestLogContext() {}

    public static String id(HttpServletRequest request) {
        Object id = request.getAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID);
        if (id == null) {
            id = UUID.randomUUID().toString();
            request.setAttribute(OpenApiSessionManager.OPEN_API_REQUEST_ID, id);
        }
        return id.toString();
    }

    public static String text(Object value) {
        String result = String.valueOf(value).replaceAll("[\\p{Cntrl}\\u2028\\u2029]", " ");
        return result.length() > 256 ? result.substring(0, 256) + "[truncated]" : result;
    }

    public static String parameters(HttpServletRequest request) {
        Map<String, Object> safe = new LinkedHashMap<>();
        request.getParameterMap().entrySet().stream().limit(40).forEach(entry -> {
            String key = entry.getKey();
            safe.put(text(key), VISIBLE.contains(key)
                ? java.util.Arrays.stream(entry.getValue()).limit(20).map(RequestLogContext::text).toList() : "[redacted]");
        });
        return JsonUtils.toJson(safe);
    }

    public static String body(HttpServletRequest request) {
        byte[] bytes = request instanceof CachedBodyHttpServletRequest cached ? cached.getCachedBody()
            : request instanceof ContentCachingRequestWrapper cached ? cached.getContentAsByteArray() : new byte[0];
        if (bytes.length == 0) return "[empty/unread]";
        if (bytes.length >= 32768) return "[omitted: body too large]";
        String contentType = request.getContentType();
        if (contentType == null || !contentType.contains("json")) return "[omitted: non-json]";
        try {
            JsonNode root = JsonUtils.defaultObjectMapper().readTree(new String(bytes, StandardCharsets.UTF_8));
            if (root == null || !root.isObject()) return "[omitted: non-object]";
            Map<String, Object> safe = new LinkedHashMap<>();
            var fields = root.fields();
            while (fields.hasNext() && safe.size() < 40) {
                var field = fields.next();
                JsonNode value = field.getValue();
                safe.put(text(field.getKey()), VISIBLE.contains(field.getKey()) && (value.isValueNode()
                    || (value.isArray() && value.size() <= 20 && java.util.stream.StreamSupport
                        .stream(value.spliterator(), false).allMatch(JsonNode::isValueNode)))
                    ? text(value) : "[redacted]");
            }
            return JsonUtils.toJson(safe);
        } catch (Exception ignored) {
            return "[omitted: invalid json]";
        }
    }
}
