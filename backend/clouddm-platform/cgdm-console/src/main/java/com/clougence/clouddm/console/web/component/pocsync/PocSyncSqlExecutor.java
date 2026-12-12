/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.pocsync;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.console.web.model.fo.editor.query.WsQueryFO;
import com.clougence.clouddm.console.web.model.fo.editor.query.WsQueryType;
import com.clougence.clouddm.console.web.model.vo.editor.query.MessageLevel;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsInfoEntity;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsInfoResMsg;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsQueryResult;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsRuleResMsg;
import com.clougence.clouddm.console.web.service.editor.DsQueryEditorService;
import com.clougence.clouddm.console.web.service.editor.query.ConsoleQueryService;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.secrule.WarnLevel;
import com.clougence.clouddm.sdk.execute.resultset.echo.ReceiveMode;
import com.clougence.clouddm.sdk.execute.session.rdb.RdbIsolation;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Executes one already-approved DDL statement on the POC datasource.
 * <p>
 * The statement goes through the same console query pipeline as a human execution (parsing, object
 * authorization, environment read-only switch, audit), but it cannot open a ticket: a failure is
 * surfaced to the sync task instead of falling back to an approval flow. POC DDL is a background
 * replay, not an interactive query, so it overrides the 30s console statement timeout with
 * {@code pocSyncStatementTimeoutSeconds} (default 1800s) and waits that long plus a margin.
 */
@Slf4j
@Service
public class PocSyncSqlExecutor {

    /** Console-side wait over the statement timeout, so the driver's own cancel wins the race. */
    private static final long WAIT_MARGIN_SECONDS = 60L;

    @Resource
    private DsQueryEditorService queryEditorService;
    @Resource
    private ConsoleQueryService  consoleQueryService;
    @Resource
    private SystemDal            systemDal;

    /**
     * @param puid     tenant primary uid — the execution is attributed to the primary account
     * @param ds       target datasource
     * @param dbName   target database/schema name
     * @param sql      one single DDL statement
     */
    public void execute(String puid, DmDsDO ds, String dbName, String sql) {
        int timeoutSec = resolveStatementTimeout();
        List<String> levels = List.of(String.valueOf(ds.getDsEnvId()), String.valueOf(ds.getId()), dbName);
        String sessionId = this.queryEditorService.createSession(puid, levels, true, RdbIsolation.DEFAULT);

        WsQueryFO fo = new WsQueryFO();
        fo.setLevels(levels);
        fo.setQueryType(WsQueryType.RequestQuery);
        fo.setQueryString(sql);
        fo.setForce(true);
        fo.setReceiveMode(ReceiveMode.PAGE_FULL);
        fo.setRdbAutoCommit(true);
        fo.setRdbReadOnly(false);
        fo.setRdbIsolation(RdbIsolation.DEFAULT);
        fo.setQueryTimeoutSec(timeoutSec);
        fo.setPrimaryUserId(puid);
        fo.setCurrentUserId(puid);
        fo.setRequestTime(System.currentTimeMillis());
        fo.setClientIp("poc-sync");
        fo.setSessionId(sessionId);

        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> error = new AtomicReference<>();
        this.consoleQueryService.offerQueryRequest(fo, msg -> apply(msg, done, error));

        long waitSeconds = timeoutSec + WAIT_MARGIN_SECONDS;
        try {
            if (!done.await(waitSeconds, TimeUnit.SECONDS)) {
                throw new IllegalStateException("POC sync statement timed out after " + waitSeconds + "s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("POC sync statement interrupted", e);
        }

        if (error.get() != null) {
            throw new IllegalStateException(error.get());
        }
    }

    private int resolveStatementTimeout() {
        try {
            return PocSyncDef.statementTimeoutSeconds(
                this.systemDal.fetchSystemConf(PocSyncDef.CFG_STATEMENT_TIMEOUT_SECONDS, Integer.class));
        } catch (Throwable e) {
            log.warn("[PocSync] invalid {}: {}", PocSyncDef.CFG_STATEMENT_TIMEOUT_SECONDS, e.getMessage());
            return PocSyncDef.DEFAULT_STATEMENT_TIMEOUT_SECONDS;
        }
    }

    private void apply(WsQueryResult msg, CountDownLatch done, AtomicReference<String> error) {
        switch (msg.getResultType()) {
            case Message -> {
                WsInfoResMsg m = (WsInfoResMsg) msg;
                if (m.getEntities() == null) {
                    return;
                }
                for (WsInfoEntity entity : m.getEntities()) {
                    if (entity.getLevel() == MessageLevel.Error) {
                        error.compareAndSet(null, entity.getMessage());
                    } else if (Boolean.FALSE.equals(entity.getStatementSuccess())) {
                        error.compareAndSet(null, entity.getMessage());
                    }
                }
            }
            case RuleCheck -> {
                WsRuleResMsg m = (WsRuleResMsg) msg;
                if (m.getWarnLevel() == WarnLevel.FAILURE || m.getWarnLevel() == WarnLevel.TICKET) {
                    error.compareAndSet(null, "SQL rules blocked the statement: " + m.getWarnLevel());
                }
            }
            case Done, CancelDone -> done.countDown();
            default -> {
                // result-set and cost messages are irrelevant for DDL
            }
        }
    }
}