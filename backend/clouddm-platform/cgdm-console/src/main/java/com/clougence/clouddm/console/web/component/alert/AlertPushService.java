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
package com.clougence.clouddm.console.web.component.alert;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.clougence.clouddm.console.web.component.cicd.ImSenderConfig;
import com.clougence.clouddm.console.web.component.cicd.ImSenderService;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysMessengerDO;
import com.clougence.clouddm.sdk.messenger.MsgContent;
import com.clougence.clouddm.sdk.messenger.MsgSendResult;
import com.clougence.clouddm.sdk.messenger.MsgSendType;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * B6 M1 (R15, design §6.2 方案 A): the generic scene-based alert push channel. Structure is a
 * segment-by-segment copy of the {@code GovReturnNotifyService} template — afterCommit
 * registration → tenant messenger lookup → enable-filtered direct send → three-stage try-catch
 * FULL degradation (never throws, never blocks the business flow).
 * <p>
 * Channel = the platform's existing IM group-robot framework ({@code dm_sys_messenger} +
 * {@code ImSenderService} direct-send path, zero new infrastructure): every ENABLED robot of the
 * tenant receives the text (ops group + applicant group = two rows = double push). Real
 * per-person @ addressing is a cross-plugin SPI enhancement left to phase 2 — this phase notes
 * the applicant inside the copy.
 * <p>
 * Switch: {@code alertPushEnable} (RootUserConfig KV, fail-safe read mirroring the
 * govTicketFullWidthLintBlock pattern) — off or read failure → silent skip; it doubles as the
 * test-environment misfire gate together with the "no messenger configured → silent" behavior.
 */
@Slf4j
@Service
public class AlertPushService {

    /** fail-safe default of the alertPushEnable switch (mirrors the @UserConfigDef defaultValue — drift-pinned by test) */
    public static final boolean DEFAULT_ALERT_PUSH_ENABLE = true;

    /** per-messenger send attempts; unset → 1 (no retry), capped at 3. */
    private static final String  CFG_MAX_ATTEMPTS           = "alertPushMaxAttempts";

    @Resource
    private SystemDal       systemDal;
    @Resource
    private ImSenderService imSenderService;
    @Resource
    private AuthDal         authDal;

    /**
     * Push one scene alert to every enabled IM robot of the tenant.
     * <p>
     * Transaction safety (GovReturnNotifyService contract): inside an active transaction the
     * send is deferred to afterCommit (rollback → no spurious alert); without one it fires
     * immediately (defensive branch). NEVER throws — every failure degrades to a warn log.
     *
     * @return true when the alert was accepted for delivery (switch on); false when silently
     *         skipped (switch off / read failure) — the caller writes the ticket event trail
     *         only for accepted alerts.
     */
    public boolean pushAlert(String puid, AlertScene scene, AlertContext ctx) {
        try {
            if (!isAlertPushEnabled()) {
                log.info("[AlertPush] alertPushEnable is off — skipping scene {} (ticket {})",
                        scene, ctx == null ? null : ctx.getTicketId());
                return false;
            }
            if (scene == null || ctx == null) {
                return false;
            }
            String msgText = buildMessage(scene, ctx);
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        doSend(puid, scene, ctx.getTicketId(), msgText, ctx.getAtTarget());
                    }
                });
            } else {
                doSend(puid, scene, ctx.getTicketId(), msgText, ctx.getAtTarget());
            }
            return true;
        } catch (Exception e) {
            // the alert facility must never break the caller (submission flow)
            log.warn("[AlertPush] pushAlert failed for scene {}, degraded", scene, e);
            return false;
        }
    }

    /**
     * Fail-safe switch read — the govTicketFullWidthLintBlock pattern (null/exception → default).
     * Public for the trail-writing caller: the ticket event records the alert FACT, so an
     * alert suppressed by the switch leaves no trail (nothing was triggered).
     */
    public boolean isAlertPushEnabled() {
        try {
            Boolean enable = systemDal.fetchSystemConf(RootUserConfig.Fields.alertPushEnable, Boolean.class);
            return enable == null || enable;
        } catch (Exception e) {
            return DEFAULT_ALERT_PUSH_ENABLE;
        }
    }

    private String buildMessage(AlertScene scene, AlertContext ctx) {
        switch (scene) {
            case GHOST_LARGE_TABLE_NO_PK:
                return buildGhostLargeTableMessage(ctx);
            case DML_LARGE_TABLE_NO_KEY:
                return buildDmlNoKeyMessage(ctx);
            case DML_BATCH_UNRESOLVED:
                return buildDmlUnresolvedMessage(ctx);
            case DING_BRIDGE_OUTBOUND_FAILED:
                return buildDingBridgeMessage(ctx);
            case POC_RELEASE_FAILED:
                return buildPocReleaseFailedMessage(ctx);
            case POC_PATROL_DRIFT:
                return buildPocPatrolDriftMessage(ctx);
            default:
                return DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_GHOST_TITLE.name(), ctx.getTicketId());
        }
    }

    /**
     * DingTalk bridge outbound failure copy (task 10-09-dingtalk-approval-bridge, design §3.3/§4):
     * title (CREATE vs CANCEL flavor) + the approval row deep link + the failure cause + the
     * action guidance (auto-retry scheduled / final verdict / best-effort cancel notice).
     */
    private String buildDingBridgeMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        boolean cancel = AlertContext.BRIDGE_OP_CANCEL.equals(ctx.getBridgeOp());
        I18nDmMsgKeys titleKey = cancel //
                ? I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_CANCEL_TITLE : I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_CREATE_TITLE;
        sb.append(DmI18nUtils.getMessage(titleKey.name(), StringUtils.trimToEmpty(ctx.getBridgeBizNo())));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_TICKET.name(), ctx.getTicketId()));
        sb.append("\n").append(DmI18nUtils.getMessage(
                I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_ERROR.name(), StringUtils.trimToEmpty(ctx.getBridgeError())));
        I18nDmMsgKeys actionKey;
        if (cancel) {
            actionKey = I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_ACTION_CANCEL;
        } else {
            actionKey = ctx.isBridgeFinal() //
                    ? I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_ACTION_FINAL : I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_ACTION_RETRY;
        }
        sb.append("\n").append(DmI18nUtils.getMessage(actionKey.name()));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DING_BRIDGE_LINK.name(), ctx.getTicketId()));
        return sb.toString();
    }

    /**
     * B7 N2 (裁决 #5/#16, design §8.2): the no-key rejection copy — applicant + table + rows +
     * the §9.8.3 violation statement + the SQL summary (truncated to 500 by the caller). NO deep
     * link: the submission was rejected and the ticket never landed (the copy says so).
     */
    private String buildDmlNoKeyMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_TITLE.name()));
        sb.append("\n").append(DmI18nUtils.getMessage(
                I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_APPLICANT.name(), resolveUsername(ctx.getApplicantUid())));
        String table = (StringUtils.isBlank(ctx.getDbName()) ? "" : ctx.getDbName() + ".")
                       + StringUtils.trimToEmpty(ctx.getTableName());
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_TABLE.name(), table));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_STATS.name(),
                display(ctx.getTableRows()), display(ctx.getRowThreshold())));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_VIOLATION.name()));
        if (StringUtils.isNotBlank(ctx.getSqlSummary())) {
            sb.append("\n").append(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.ALERT_PUSH_DML_NO_KEY_SQL.name(), ctx.getSqlSummary()));
        }
        return sb.toString();
    }

    /**
     * B7 N2 (design §8.3): the window-crash copy — deep link + the segment/batch location + the
     * manual-verdict guidance (人工核对后重跑/跳过). The ticket exists here (unlike the NO_KEY scene).
     */
    private String buildDmlUnresolvedMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_TITLE.name(), ctx.getTicketId()));
        sb.append("\n").append(DmI18nUtils.getMessage(
                I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_APPLICANT.name(), resolveUsername(ctx.getApplicantUid())));
        String table = (StringUtils.isBlank(ctx.getDbName()) ? "" : ctx.getDbName() + ".")
                       + StringUtils.trimToEmpty(ctx.getTableName());
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_TABLE.name(), table));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_BATCH.name(),
                display(ctx.getSegmentIndex() == null ? null : ctx.getSegmentIndex().longValue()),
                display(ctx.getIntentSeq())));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_ACTION.name()));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_DML_UNRESOLVED_LINK.name(), ctx.getTicketId()));
        return sb.toString();
    }

    /**
     * POC release stopped on a failed statement: ticket + project group + cause + the manual
     * actions available on the console page (retry / mark applied / ignore).
     */
    private String buildPocReleaseFailedMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_POC_RELEASE_TITLE.name(),
                StringUtils.trimToEmpty(ctx.getPocProjectGroup()), StringUtils.trimToEmpty(ctx.getPocReleaseNo())));
        if (StringUtils.isNotBlank(ctx.getPocDetail())) {
            sb.append("\n").append(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.ALERT_PUSH_POC_RELEASE_DETAIL.name(), ctx.getPocDetail()));
        }
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_POC_RELEASE_ACTION.name()));
        return sb.toString();
    }

    /** PROD→POC patrol finished with unexplained drift: run id + count + where to look. */
    private String buildPocPatrolDriftMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_POC_PATROL_TITLE.name(),
                String.valueOf(ctx.getPocUnexplained() == null ? 0 : ctx.getPocUnexplained())));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_POC_PATROL_DETAIL.name(),
                String.valueOf(ctx.getPocRunId() == null ? "-" : ctx.getPocRunId())));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_POC_PATROL_ACTION.name()));
        return sb.toString();
    }

    private String buildGhostLargeTableMessage(AlertContext ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_GHOST_TITLE.name(), ctx.getTicketId()));
        sb.append("\n").append(DmI18nUtils.getMessage(
                I18nDmMsgKeys.ALERT_PUSH_GHOST_APPLICANT.name(), resolveUsername(ctx.getApplicantUid())));
        String table = (StringUtils.isBlank(ctx.getDbName()) ? "" : ctx.getDbName() + ".")
                       + StringUtils.trimToEmpty(ctx.getTableName());
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_GHOST_TABLE.name(), table));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_GHOST_STATS.name(), //
                display(ctx.getTableRows()), displayMb(ctx.getTotalBytes()), //
                display(ctx.getRowThreshold()), displayMb(ctx.getSizeThresholdBytes())));
        I18nDmMsgKeys riskKey = AlertContext.RISK_TUNNEL.equals(ctx.getRiskCode()) //
                ? I18nDmMsgKeys.ALERT_PUSH_GHOST_RISK_TUNNEL : I18nDmMsgKeys.ALERT_PUSH_GHOST_RISK_NO_UNIQUE_KEY;
        sb.append("\n").append(DmI18nUtils.getMessage(riskKey.name()));
        sb.append("\n").append(DmI18nUtils.getMessage(I18nDmMsgKeys.ALERT_PUSH_GHOST_LINK.name(), ctx.getTicketId()));
        return sb.toString();
    }

    /** applicant username for the copy; any lookup failure degrades to the raw uid (never throws). */
    private String resolveUsername(String uid) {
        if (StringUtils.isBlank(uid)) {
            return "-";
        }
        try {
            DmAuthUserDO user = authDal.userMapper().queryByUid(uid);
            if (user != null && StringUtils.isNotBlank(user.getUsername())) {
                return user.getUsername();
            }
        } catch (RuntimeException e) {
            log.warn("[AlertPush] resolve applicant name failed for uid={}", uid, e);
        }
        return uid;
    }

    private static String display(Long value) {
        return value == null ? "-" : String.valueOf(value);
    }

    private static String displayMb(Long bytes) {
        return bytes == null ? "-" : String.valueOf(bytes / (1024L * 1024L));
    }

    private void doSend(String puid, AlertScene scene, long ticketId, String msgText, List<String> atTarget) {
        List<DmSysMessengerDO> messengers;
        try {
            messengers = systemDal.messengerMapper().queryMessengerByOwner(puid);
        } catch (Exception e) {
            log.warn("[AlertPush] Failed to query messengers for puid={}, scene={}, ticketId={}", puid, scene, ticketId, e);
            return;
        }
        if (messengers == null || messengers.isEmpty()) {
            log.warn("[AlertPush] No IM messenger configured for puid={}, scene={}, ticketId={} — skipping alert",
                    puid, scene, ticketId);
            return;
        }

        MsgContent message = new MsgContent();
        message.setMessageId(UUID.randomUUID().toString());
        message.setType(MsgSendType.Text);
        message.setBody(msgText);
        if (atTarget != null && !atTarget.isEmpty()) {
            message.setAtTarget(atTarget);
        }

        int attempts = maxAttempts();
        for (DmSysMessengerDO messenger : messengers) {
            if (!messenger.isEnable()) {
                continue;
            }
            for (int attempt = 1; attempt <= attempts; attempt++) {
                try {
                    ImSenderConfig imConfig = ImSenderConfig.builder()
                            .imType(messenger.getImType())
                            .webhookUrl(messenger.getWebhook())
                            .secret(messenger.getSecret())
                            .build();
                    MsgSendResult result = imSenderService.sendMessage(puid, imConfig, message);
                    if (result == null || result.isSuccess()) {
                        break;
                    }
                    if (attempt == attempts) {
                        log.warn("[AlertPush] IM send rejected for puid={}, messengerId={}, scene={}, ticketId={}: {}",
                                puid, messenger.getId(), scene, ticketId, result.getMessage());
                    }
                } catch (Exception e) {
                    // Full degradation: an alert failure must never propagate (send result is not persisted)
                    if (attempt == attempts) {
                        log.warn("[AlertPush] IM send failed for puid={}, messengerId={}, scene={}, ticketId={}",
                                puid, messenger.getId(), scene, ticketId, e);
                    }
                }
                if (attempt < attempts) {
                    sleepBeforeRetry(attempt);
                }
            }
        }
    }

    private int maxAttempts() {
        try {
            Integer configured = systemDal.fetchSystemConf(CFG_MAX_ATTEMPTS, Integer.class);
            if (configured == null) {
                return 1;
            }
            return Math.max(1, Math.min(3, configured));
        } catch (Exception e) {
            return 1;
        }
    }

    private static void sleepBeforeRetry(int attempt) {
        try {
            Thread.sleep(200L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
