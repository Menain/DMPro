/*
 * Copyright 2026 杭州城北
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
package com.clougence.clouddm.console.web.component.publiclink;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import com.clougence.clouddm.console.web.component.config.ConsoleConfig;
import com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.utils.StringUtils;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Renders anonymous read-only pages into self-contained HTML files.
 * <p>
 * The public host only serves these files (no SPA, no API): the page must not load any external
 * resource, and every dynamic value is escaped by Thymeleaf. Writes use temp-file + rename so a
 * reader never sees a half-written page, and failures never propagate into the business path.
 */
@Slf4j
@Component
public class PublicSnapshotWriter {

    private static final DateTimeFormatter          TIME_FORMAT        = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern                    RELEASE_TOKEN      = Pattern.compile("[A-Za-z0-9]{16}");
    private static final String                     RELEASE_TEMPLATE   = "public-release";
    private static final String                     SELECTION_TEMPLATE = "public-tickets";

    private static final Map<String, String>        RELEASE_STATUS     = labels("APPROVING", "审批中", "APPROVED", "待执行",
        "EXECUTING", "执行中", "PAUSING", "暂停中", "PAUSED", "已暂停", "PARTIAL_FAILED", "部分失败", "REVISING", "修订中",
        "DONE", "已完成", "RETURNED", "已退回", "CANCELLED", "已撤销", "REJECTED", "已拒绝");
    private static final Map<String, String>        EXEC_STATUS        = labels("PENDING", "待执行", "RUNNING", "执行中",
        "EXECUTING", "执行中", "SUCCESS", "已执行", "FAILED", "失败", "SKIPPED", "已跳过");
    private static final Map<String, String>        TICKET_STATUS      = labels("WAIT_RELEASE", "待发布", "RELEASED", "已发布",
        "CLOSED", "已关闭", "APPROVAL_PASS", "审批通过", "CANCELLED", "已撤销", "REJECTED", "已拒绝");

    private final TemplateEngine                    engine             = new TemplateEngine();
    private ExecutorService                         executor;
    @Resource
    private ConsoleConfig                           config;

    @PostConstruct
    public void init() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resolver.setCacheable(true);
        this.engine.setTemplateResolver(resolver);

        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(500), runnable -> {
            Thread thread = new Thread(runnable, "public-snapshot-writer");
            thread.setDaemon(true);
            return thread;
        }, (runnable, pool) -> log.warn("[PublicSnapshot] writer queue full, snapshot write skipped"));

        purgeLegacyTicketSelectionSnapshots();
    }

    /** Older builds served 43-char selection links from public/tickets; those links are retired. */
    private void purgeLegacyTicketSelectionSnapshots() {
        Path dir = snapshotDir("public/tickets");
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    log.warn("[PublicSnapshot] delete legacy selection snapshot failed: {}", path, e);
                }
            });
        } catch (IOException e) {
            log.warn("[PublicSnapshot] purge legacy selection snapshots failed", e);
        }
    }

    @PreDestroy
    public void stop() {
        if (this.executor != null) {
            this.executor.shutdown();
            this.executor = null;
        }
    }

    /** Best-effort async submission: rendering must never block the caller's transaction. */
    public boolean submit(Runnable task) {
        ExecutorService pool = this.executor;
        if (pool == null) {
            return false;
        }
        try {
            pool.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            log.warn("[PublicSnapshot] writer rejected task: {}", e.getMessage());
            return false;
        }
    }

    public void writeRelease(String token, ProdReleaseDetailVO detail) {
        if (!valid(RELEASE_TOKEN, token) || detail == null) {
            return;
        }
        Map<String, Object> model = new HashMap<>();
        model.put("detail", detail);
        model.put("status", label(RELEASE_STATUS, detail.getStatus()));
        model.put("execStatusLabels", EXEC_STATUS);
        model.put("ticketStatusLabels", TICKET_STATUS);
        model.put("generatedAt", now());
        write("public/release", token, RELEASE_TEMPLATE, model);
    }

    /**
     * Selection page served at the same 16-char URL that later becomes the release page. The
     * DingTalk form keeps one link from ticket selection through approval and execution.
     */
    public void writeSelectionAtReleasePath(String token, PublicTicketSelectionVO selection) {
        if (!valid(RELEASE_TOKEN, token) || selection == null) {
            return;
        }
        write("public/release", token, SELECTION_TEMPLATE, selectionModel(selection));
    }

    private Map<String, Object> selectionModel(PublicTicketSelectionVO selection) {
        List<Map<String, Object>> tickets = new ArrayList<>();
        for (PublicTicketSelectionVO.Ticket ticket : selection.tickets()) {
            Map<String, Object> row = new HashMap<>();
            row.put("ticketId", ticket.ticketId());
            row.put("title", ticket.title());
            row.put("ticketType", ticket.ticketType());
            row.put("status", label(TICKET_STATUS, ticket.status()));
            row.put("projectName", ticket.projectName());
            row.put("projectGroupName", ticket.projectGroupName());
            row.put("riskLevel", ticket.riskLevel());
            List<Map<String, Object>> groups = new ArrayList<>();
            for (PublicTicketSelectionVO.Group group : ticket.groups()) {
                Map<String, Object> g = new HashMap<>();
                g.put("dbName", group.dbName());
                g.put("sqlContent", group.sqlContent());
                g.put("execStatus", label(EXEC_STATUS, group.execStatus()));
                groups.add(g);
            }
            row.put("groups", groups);
            tickets.add(row);
        }
        Map<String, Object> model = new HashMap<>();
        model.put("riskLevel", selection.riskLevel());
        model.put("expiresAt", TIME_FORMAT.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(selection.expiresAt()),
            java.time.ZoneId.systemDefault())));
        model.put("tickets", tickets);
        model.put("generatedAt", now());
        return model;
    }

    public void deleteRelease(String token) {
        if (valid(RELEASE_TOKEN, token)) {
            delete("public/release", token);
        }
    }

    
    private void write(String kind, String token, String template, Map<String, Object> model) {
        try {
            Context context = new Context(java.util.Locale.SIMPLIFIED_CHINESE, model);
            String html = this.engine.process(template, context);
            Path dir = snapshotDir(kind);
            Files.createDirectories(dir);
            Path target = dir.resolve(token + ".html");
            Path temp = Files.createTempFile(dir, token + "-", ".tmp");
            try {
                Files.writeString(temp, html, StandardCharsets.UTF_8);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (Exception e) {
            log.warn("[PublicSnapshot] write {} failed for token {}", kind, mask(token), e);
            // Callers deciding whether a link is safe to hand out must be able to fail the
            // request; the async release refresh already catches and logs this.
            throw new IllegalStateException("Cannot render public snapshot", e);
        }
    }

    private void delete(String kind, String token) {
        try {
            Files.deleteIfExists(snapshotDir(kind).resolve(token + ".html"));
        } catch (IOException e) {
            log.warn("[PublicSnapshot] delete {} failed for token {}", kind, mask(token), e);
        }
    }

    private Path snapshotDir(String kind) {
        String configured = this.config == null ? null : this.config.getReleasePublicSnapshotDir();
        String base = StringUtils.isBlank(configured) ? "data/public-release" : configured.trim();
        return Paths.get(base).resolve(kind);
    }

    private static Map<String, String> labels(String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static boolean valid(Pattern pattern, String token) {
        return token != null && pattern.matcher(token).matches();
    }

    private static String label(Map<String, String> labels, String value) {
        if (value == null) {
            return "";
        }
        return labels.getOrDefault(value, value);
    }

    private static String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    private static String mask(String token) {
        return token == null || token.length() < 6 ? "***" : token.substring(0, 4) + "***";
    }
}