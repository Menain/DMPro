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
package com.clougence.clouddm.console.web.service.governance.impl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.console.autoexec.ErrorStrategy;
import com.clougence.clouddm.console.web.component.approval.ApprovalHandler;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalStageMO;
import com.clougence.clouddm.console.web.component.cicd.ImSenderService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.model.fo.ticket.DmAutoExecConfigFO;
import com.clougence.clouddm.console.web.service.approval.ApprovalControlService;
import com.clougence.clouddm.console.web.service.governance.GovAutoAdvanceService;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalProcessStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStage;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbchange.ChangeType;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbchange.GovEventType;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecType;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class GovAutoAdvanceServiceImpl implements GovAutoAdvanceService {

    private static final String SYSTEM_OPERATOR = "SYSTEM";

    @Resource
    private ApprovalDal                approvalDal;
    @Resource
    private DbChangeEventDal         dbChangeEventDal;
    @Resource
    private ApprovalStateService      approvalStateService;
    @Resource
    private ApprovalControlService    approvalControlService;
    @Resource
    private ImSenderService           imSenderService;
    @Resource
    private TicketDbStmtDal           ticketDbStmtDal;
    @Resource
    private AutoExecService           autoExecService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService schemaSnapshotService;
    // @Lazy: B6 M1 ghost dispatch site — safe-side proxy injection between governance services (iron rule)
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.service.govticket.GovTicketV2Service govTicketV2Service;
    // @Lazy: B6 M2 segment orchestration (first-segment dispatch) — the orchestrator lazy-reaches
    //   GovTicketV2Service/AutoExecService back; safe-side proxy injection (iron rule)
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.TicketSegmentService ticketSegmentService;

    private final Map<ApprovalBiz, ApprovalHandler> approvalHandlers;

    public GovAutoAdvanceServiceImpl(List<ApprovalHandler> handlers) {
        this.approvalHandlers = new EnumMap<>(ApprovalBiz.class);
        for (ApprovalHandler handler : handlers) {
            this.approvalHandlers.putIfAbsent(handler.handleType(), handler);
        }
    }

    @Override
    public void advancePreTickets() {
        DmApprovalMapper mapper = this.approvalDal.approvalMapper();
        List<Long> ticketIds = mapper.listPreDdlWaitApprovalTicketIdList();
        for (Long ticketId : ticketIds) {
            try {
                this.advanceOneTicket(ticketId);
            } catch (Exception e) {
                log.error("[GovAutoAdvance] error advancing ticket {}", ticketId, e);
            }
        }

        // Compensation: SYSTEM auto-approve and auto-confirm are separate transactions. If the
        // confirm step failed after the approve committed, the ticket sits in WAIT_CONFIRM and
        // the WAIT_APPROVAL scan above never sees it again. Only tickets already marked by
        // SYSTEM_APPROVE (and without SYSTEM_CONFIRM) are eligible; an external approve that
        // intentionally stops at WAIT_CONFIRM has no SYSTEM_APPROVE event and stays untouched.
        List<Long> confirmIds = mapper.listPreDdlWaitConfirmTicketIdList();
        for (Long ticketId : confirmIds) {
            try {
                this.advanceConfirmOne(ticketId);
            } catch (Exception e) {
                log.error("[GovAutoAdvance] error compensating confirm for ticket {}", ticketId, e);
            }
        }
    }

    private void advanceConfirmOne(long ticketId) {
        DmApprovalDO ticket = this.approvalDal.approvalMapper().queryById(ticketId);
        if (ticket == null || ticket.getApproBiz() != ApprovalBiz.DM_CHANGE
            || ticket.getTicketStatus() != ApprovalStatus.WAIT_CONFIRM) {
            return;
        }
        ApprovalMO mo = parseTicketInfo(ticket.getTicketInfo());
        if (mo == null || !"PRE_DDL".equals(mo.getTicketType())) {
            return;
        }

        List<DmDbChangeEventDO> events = this.dbChangeEventDal.eventMapper().queryByTicketId(ticketId);
        boolean systemApproved = false;
        for (DmDbChangeEventDO event : events) {
            if (GovEventType.SYSTEM_CONFIRM.name().equals(event.getEventType())) {
                return;
            }
            if (GovEventType.SYSTEM_APPROVE.name().equals(event.getEventType())) {
                systemApproved = true;
            }
        }
        if (!systemApproved) {
            return;
        }

        // Push gmt_modified before retrying so a repeatedly failing confirm does not spin
        // every scheduler tick.
        this.approvalDal.approvalMapper().updateModified(ticketId);
        this.systemAutoConfirmForV2(ticket, this.resolveChangeType(ticketId));
    }

    private void advanceOneTicket(long ticketId) {
        DmApprovalDO ticket = this.approvalDal.approvalMapper().queryById(ticketId);
        if (ticket == null) {
            return;
        }

        // Filter 1: approBiz == DM_CHANGE
        if (ticket.getApproBiz() != ApprovalBiz.DM_CHANGE) {
            return;
        }

        // Filter 2: ticketInfo.ticketType == "PRE_DDL" (v2 only — old tickets without ticketType are skipped)
        ApprovalMO mo = parseTicketInfo(ticket.getTicketInfo());
        if (mo == null || mo.getTicketType() == null) {
            return;
        }
        if (!"PRE_DDL".equals(mo.getTicketType())) {
            return;
        }

        // Filter 3: status == WAIT_APPROVAL
        if (ticket.getTicketStatus() != ApprovalStatus.WAIT_APPROVAL) {
            return;
        }

        // All conditions met — do SYSTEM auto-approve + auto-confirm + per-group createGroupJob
        ChangeType changeType = this.resolveChangeType(ticketId);
        this.systemAutoApprove(ticket, changeType);
        this.systemAutoConfirmForV2(ticket, changeType);
    }

    // ------- SYSTEM auto-approve (WAIT_APPROVAL → WAIT_CONFIRM) -------

    private void systemAutoApprove(DmApprovalDO ticket, ChangeType changeType) {
        long ticketId = ticket.getId();

        // step1: APPROVAL stage → FINISH with SYSTEM operator context
        ApprovalStageMO stageMO = new ApprovalStageMO();
        stageMO.setExecUserName(Collections.singletonList(SYSTEM_OPERATOR));
        stageMO.setExecMsg("SYSTEM auto-approve (governance promoter)");
        this.approvalStateService.updateProcessStatus(
            ticketId, ApprovalStage.APPROVAL, ApprovalProcessStatus.FINISH, JsonUtils.toJson(stageMO));

        // step2: handler.approvalApproved → WAIT_CONFIRM
        ApprovalHandler handler = this.approvalHandlers.get(ApprovalBiz.DM_CHANGE);
        if (handler == null) {
            throw new IllegalStateException("ApprovalHandler for DM_CHANGE not found");
        }
        handler.approvalApproved(ticketId, ApprovalBiz.DM_CHANGE, this.imSenderService);

        // event
        this.appendEvent(ticketId, GovEventType.SYSTEM_APPROVE,
            ApprovalStatus.WAIT_APPROVAL.name(), ApprovalStatus.WAIT_CONFIRM.name(), changeType);
    }

    // ------- V2 SYSTEM auto-confirm (WAIT_CONFIRM → WAIT_EXEC, no old-style job, then per-group createGroupJob) -------

    private void systemAutoConfirmForV2(DmApprovalDO ticket, ChangeType changeType) {
        long ticketId = ticket.getId();
        DmAutoExecConfigFO config = buildAutoExecConfig(changeType);

        // State transition only (no old-style single job creation)
        this.approvalControlService.confirmTicketBySystemForV2(ticketId, config);
        this.appendEvent(ticketId, GovEventType.SYSTEM_CONFIRM,
            ApprovalStatus.WAIT_CONFIRM.name(), ApprovalStatus.WAIT_EXEC.name(), changeType);

        // Per-group createGroupJob
        List<DmTicketDbStmtDO> groups = this.ticketDbStmtDal.stmtMapper().queryByTicketId(ticketId);
        Locale locale = DmI18nUtils.getLocale();
        String languageTag = locale.toLanguageTag();
        // B6 M1: ghost-route flags (execution-time authority, positional with the id-ASC group
        // order — the GhostRouteFlags contract). null on legacy/unrouted tickets → every group
        // keeps the original autoexec path byte-for-byte (regression pin).
        ApprovalMO ticketMO = parseTicketInfo(ticket.getTicketInfo());

        int position = 0;
        List<Map<String, Object>> dispatchFailures = new ArrayList<>();
        for (DmTicketDbStmtDO group : groups) {
            final int groupPosition = position++;
            String execStatus = group.getExecStatus();
            if (!"PENDING".equals(execStatus) && !"FAILED".equals(execStatus)) {
                continue; // skip non-eligible groups
            }
            try {
                // B7 N1b (design §2.3): the per-group decision order (segments → flags → legacy)
                // is SINGLE-POINTED in V2GroupDispatch — this loop, the human-confirm chain and
                // its SYSTEM copy all converge there (B6 kept three mirrored copies; the
                // DML_BATCH segment type on the confirm chain made the drift risk real).
                // Semantics stay byte-identical here: the segment PLAN wins (the orchestrator
                // owns the whole dispatch); EXISTING M1 tickets (flags only, no plan) keep the
                // single-session ghost path; unmarked groups keep the legacy autoexec path with
                // the SYSTEM-chain 6-arg createGroupJob projection (IMMEDIATE by construction —
                // the pin-verified signature, carried by the launcher below).
                com.clougence.clouddm.console.web.component.governance.V2GroupDispatch.dispatch(
                    ticket, group, groupPosition, ticketMO,
                    config.isEnableTransactional(), config.getErrorStrategy(), languageTag, SYSTEM_OPERATOR,
                    com.clougence.clouddm.console.web.service.govticket.GovTicketV2Service.GHOST_VIA_AUTO_ROUTE,
                    this.ticketSegmentService, this.govTicketV2Service, this.schemaSnapshotService,
                    (g, jobBizId, uid) -> {
                        this.autoExecService.createGroupJob(g, jobBizId,
                            config.isEnableTransactional(), config.getErrorStrategy(), languageTag, uid);
                        this.autoExecService.startJob(jobBizId, uid);
                    });
            } catch (Exception e) {
                log.error("[GovAutoAdvance] Failed to create group job for ticket {}, group {}", ticketId, group.getId(), e);
                String message = StringUtils.defaultIfBlank(e.getMessage(), e.getClass().getSimpleName());
                if (message.length() > 500) {
                    message = message.substring(0, 500);
                }
                this.ticketDbStmtDal.stmtMapper().updateExecStatus(group.getId(), "FAILED", message);
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("groupId", group.getId());
                failure.put("message", message);
                dispatchFailures.add(failure);
            }
        }

        if (!dispatchFailures.isEmpty()) {
            DmDbChangeEventDO eventDO = new DmDbChangeEventDO();
            eventDO.setTicketId(ticketId);
            eventDO.setEventType(GovEventType.SYSTEM_DISPATCH_FAILED.name());
            eventDO.setFromStatus(ApprovalStatus.WAIT_EXEC.name());
            eventDO.setToStatus(ApprovalStatus.WAIT_EXEC.name());
            eventDO.setOperatorUid(SYSTEM_OPERATOR);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("changeType", changeType.name());
            data.put("failures", dispatchFailures);
            eventDO.setEventData(JsonUtils.toJson(data));
            this.dbChangeEventDal.eventMapper().insert(eventDO);
        }

        // Step-times fix (2026-09-12): v2 group jobs carry no dependOnBizId, so the legacy
        // preparation hook never fires — close PREPARATION at the real dispatch moment so
        // each execution step keeps its own finish time (DISPATCH/RUNNING follow via the
        // worker-start hook and the terminal aggregation).
        this.approvalStateService.markExecutionDispatched(ticket.getBizId());
    }

    // ------- D15 execution config routing (design D8 / B4) -------

    private static DmAutoExecConfigFO buildAutoExecConfig(ChangeType changeType) {
        DmAutoExecConfigFO config = new DmAutoExecConfigFO();
        config.setAutoExecType(AutoExecType.IMMEDIATE);
        config.setErrorStrategy(ErrorStrategy.NONE);
        if (changeType == ChangeType.DML) {
            config.setEnableTransactional(true);
        } else {
            config.setEnableTransactional(false);
        }
        config.setRetryWaitTime(null);
        config.setRetryCount(null);
        config.setExecTime(null);
        config.setSnapshot(false);
        return config;
    }

    // ------- helpers -------

    private ChangeType resolveChangeType(long ticketId) {
        List<DmDbChangeEventDO> events = this.dbChangeEventDal.eventMapper().queryByTicketId(ticketId);
        // Latest-first: a resubmit appends a new SUBMIT event with the recomputed changeType.
        // The original (first) SUBMIT event is kept for audit; the latest reflects the current
        // SQL content and drives the correct execution config (e.g. DDL -> autocommit=false).
        // Legacy fallback: if no SUBMIT event carries changeType, derive from per-group precheck.
        DmDbChangeEventDO latestSubmit = null;
        for (int i = events.size() - 1; i >= 0; i--) {
            DmDbChangeEventDO event = events.get(i);
            if (GovEventType.SUBMIT.name().equals(event.getEventType())) {
                latestSubmit = event;
                break;
            }
        }
        if (latestSubmit != null) {
            Map<String, Object> data = JsonUtils.toObj(latestSubmit.getEventData(), HashMap.class);
            Object ct = data == null ? null : data.get("changeType");
            if (ct != null) {
                return ChangeType.valueOf(String.valueOf(ct));
            }
        }
        // Legacy fallback: SUBMIT events written before the changeType contract — derive from precheck results.
        List<ChangeType> groupTypes = new ArrayList<>();
        for (DmTicketDbStmtDO stmt : this.ticketDbStmtDal.stmtMapper().queryByTicketId(ticketId)) {
            Map<String, Object> precheck = JsonUtils.toObj(stmt.getPrecheckResult(), HashMap.class);
            Object ct = precheck == null ? null : precheck.get("changeType");
            if (ct != null) {
                groupTypes.add(ChangeType.valueOf(String.valueOf(ct)));
            }
        }
        if (groupTypes.isEmpty()) {
            throw new ErrorMessageException("No changeType available for ticket " + ticketId
                                            + ": SUBMIT event lacks it and no statement group precheck carries it");
        }
        return ChangeType.merge(groupTypes);
    }

    private void appendEvent(long ticketId, GovEventType eventType, String fromStatus, String toStatus, ChangeType changeType) {
        DmDbChangeEventDO eventDO = new DmDbChangeEventDO();
        eventDO.setTicketId(ticketId);
        eventDO.setEventType(eventType.name());
        eventDO.setFromStatus(fromStatus);
        eventDO.setToStatus(toStatus);
        eventDO.setOperatorUid(SYSTEM_OPERATOR);

        Map<String, Object> data = new HashMap<>();
        data.put("changeType", changeType.name());
        eventDO.setEventData(JsonUtils.toJson(data));

        this.dbChangeEventDal.eventMapper().insert(eventDO);
    }

    private static ApprovalMO parseTicketInfo(String ticketInfo) {
        if (StringUtils.isEmpty(ticketInfo)) {
            return null;
        }
        return JsonUtils.toObj(ticketInfo, ApprovalMO.class);
    }
}
