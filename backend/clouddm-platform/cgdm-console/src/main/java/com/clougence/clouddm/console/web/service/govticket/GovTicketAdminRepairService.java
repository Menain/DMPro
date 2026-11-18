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
package com.clougence.clouddm.console.web.service.govticket;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitJobAdapter;
import com.clougence.clouddm.console.web.component.governance.TicketSegmentService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbchange.GovEventType;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;

/**
 * Administrator forced repair of a stuck governance ticket — the ticket-side twin of the release
 * repair. The operator only changes database GROUPS; the ticket status is always derived through
 * the normal execution aggregation. A FINISHED ticket is locked and never repaired, and groups
 * already merged into a production release belong to that release.
 */
@Service
public class GovTicketAdminRepairService {

    private static final Set<ApprovalStatus> REPAIRABLE = Set.of(ApprovalStatus.WAIT_EXEC, ApprovalStatus.RUNNING,
        ApprovalStatus.EXEC_FAIL, ApprovalStatus.EXEC_PAUSE, ApprovalStatus.REVISION);

    @Resource private AuthDal                  authDal;
    @Resource private ApprovalDal              approvalDal;
    @Resource private TicketDbStmtDal          ticketDbStmtDal;
    @Resource private ProdReleaseDal           prodReleaseDal;
    @Resource private ExecutionDal             execDal;
    @Resource private DbChangeEventDal         dbChangeEventDal;
    @Resource private SqlUnitJobAdapter        sqlUnitJobAdapter;
    @Resource private SqlExecutionStateService sqlExecutionStates;
    @Resource private ApprovalStateService     approvalStateService;
    @Resource private TicketSegmentService     ticketSegmentService;
    @Resource private AutoExecService          autoExecService;
    @Resource private GovTicketV2Service       govTicketV2Service;

    /** Group action SUCCESS (applied manually) / FAILED / RETRY. */
    @Transactional(rollbackFor = Throwable.class)
    public void repairGroup(String puid, String uid, long groupId, String action, String reason) {
        DmTicketDbStmtDO hint = ticketDbStmtDal.stmtMapper().queryById(groupId);
        if (hint == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_GROUP_NOT_FOUND.name(), groupId));
        }
        DmApprovalDO ticket = requireRepairable(puid, uid, hint.getTicketId(), reason);
        requireNotMerged(List.of(hint));
        DmTicketDbStmtDO group = ticketDbStmtDal.stmtMapper().queryById(groupId);
        if ("SUCCESS".equals(group.getExecStatus())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_ADMIN_GROUP_SUCCEEDED.name()));
        }
        String from = group.getExecStatus();
        switch (action) {
            case "SUCCESS" -> settleGroup(ticket, group, true, uid, reason);
            case "FAILED" -> settleGroup(ticket, group, false, uid, reason);
            case "RETRY" -> resetGroup(ticket, group, uid, reason);
            default -> throw new ErrorMessageException("Unsupported repair action: " + action);
        }
        appendEvent(ticket.getId(), uid, from, "RETRY".equals(action) ? "PENDING" : action,
            Map.of("action", "GROUP_" + action, "groupId", groupId, "reason", reason));
        if ("RETRY".equals(action)) {
            govTicketV2Service.retryGroup(puid, uid, groupId);
        } else {
            aggregate(ticket);
        }
    }

    /** Ticket action RETRY (every unsucceeded group) / DONE (remaining work confirmed applied) / CANCELLED. */
    @Transactional(rollbackFor = Throwable.class)
    public void repairTicket(String puid, String uid, long ticketId, String action, String reason) {
        DmApprovalDO ticket = requireRepairable(puid, uid, ticketId, reason);
        List<DmTicketDbStmtDO> groups = ticketDbStmtDal.stmtMapper().queryByTicketId(ticketId);
        // A ticket wrongly reopened by an old release return may already be merged: restoring it to
        // FINISHED touches only the ticket's own groups, every other action belongs to the release.
        if (!"DONE".equals(action)) requireNotMerged(groups);
        String from = ticket.getTicketStatus().name();
        List<DmTicketDbStmtDO> open = groups.stream().filter(g -> !"SUCCESS".equals(g.getExecStatus())).toList();
        switch (action) {
            case "RETRY" -> open.forEach(group -> resetGroup(ticket, group, uid, reason));
            case "DONE" -> open.forEach(group -> settleGroup(ticket, group, true, uid, reason));
            case "CANCELLED" -> groups.forEach(group -> stopGroup(ticket, group, uid, reason));
            default -> throw new ErrorMessageException("Unsupported repair action: " + action);
        }
        appendEvent(ticketId, uid, from, "RETRY".equals(action) ? ApprovalStatus.RUNNING.name() : action,
            Map.of("action", "TICKET_" + action, "reason", reason));
        switch (action) {
            case "RETRY" -> open.forEach(group -> govTicketV2Service.retryGroup(puid, uid, group.getId()));
            case "DONE" -> approvalStateService.completeExecution(ticket.getBizId());
            default -> {
                approvalStateService.cancelExecution(ticket.getBizId());
                approvalStateService.finalizeApproval(ticketId, ApprovalStatus.CANCELED, reason);
            }
        }
    }

    private DmApprovalDO requireRepairable(String puid, String uid, long ticketId, String reason) {
        DmApprovalDO ticket = approvalDal.approvalMapper().selectByIdForUpdate(ticketId);
        if (ticket == null || !puid.equals(ticket.getPrimaryUid()) || ticket.getApproBiz() != ApprovalBiz.DM_CHANGE) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_TICKET_NOT_FOUND.name(), ticketId));
        }
        var operator = authDal.userMapper().queryByUid(uid);
        if (!uid.equals(puid) && (operator == null || !operator.isMaintainer())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_ADMIN_ONLY.name()));
        }
        if (StringUtils.isBlank(reason)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_ADMIN_REASON_REQUIRED.name()));
        }
        if (ticket.getTicketStatus() == ApprovalStatus.FINISHED) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_FINISHED_LOCKED.name(), ticketId));
        }
        if (!REPAIRABLE.contains(ticket.getTicketStatus())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_ADMIN_STATUS_INVALID.name(), ticket.getTicketStatus()));
        }
        return ticket;
    }

    private void requireNotMerged(List<DmTicketDbStmtDO> groups) {
        if (prodReleaseDal.stmtMapper().countBySourceStmtIds(groups.stream().map(DmTicketDbStmtDO::getId).toList()) > 0) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_ADMIN_MERGED.name()));
        }
    }

    /** Force-voids whatever still runs for the group; later worker / gh-ost reports find no live attempt or job. */
    private void stopGroup(DmApprovalDO ticket, DmTicketDbStmtDO group, String uid, String reason) {
        var plan = groupPlan(group);
        if (plan != null) sqlExecutionStates.adminStopAttempt(plan.getId(), uid, reason);
        var job = execDal.autoJobMapper().queryByDependOnGroupId(group.getId());
        if (job != null) autoExecService.deleteJob(job.getBizId());
    }

    private void settleGroup(DmApprovalDO ticket, DmTicketDbStmtDO group, boolean applied, String uid, String reason) {
        stopGroup(ticket, group, uid, reason);
        var plan = groupPlan(group);
        if (plan != null) {
            var settled = sqlExecutionStates.adminSettle(plan.getId(), applied ? "APPLIED" : "FAILED", reason, uid);
            if (!applied && "SUCCESS".equals(settled.getStatus())) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_ADMIN_GROUP_SUCCEEDED.name()));
            }
        }
        ticketSegmentService.adminSettleGroupUnderLock(ticket, group, applied ? "APPLIED" : "FAILED", reason);
        ticketDbStmtDal.stmtMapper().updateExecStatus(group.getId(), applied ? "SUCCESS" : "FAILED", applied ? null : reason);
    }

    /** Leaves the group FAILED and stopped, the state the normal retry entry resumes from. */
    private void resetGroup(DmApprovalDO ticket, DmTicketDbStmtDO group, String uid, String reason) {
        stopGroup(ticket, group, uid, reason);
        var plan = groupPlan(group);
        if (plan != null) sqlExecutionStates.adminSettle(plan.getId(), "RETRY", reason, uid);
        ticketSegmentService.adminSettleGroupUnderLock(ticket, group, "RETRY", reason);
        ticketDbStmtDal.stmtMapper().updateExecStatus(group.getId(), "FAILED", reason);
    }

    private com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO groupPlan(DmTicketDbStmtDO group) {
        if (!Integer.valueOf(2).equals(group.getExecutionModelVersion())) return null;
        return sqlUnitJobAdapter.forGroup(group);
    }

    /** The normal completion tail: all groups terminal → FINISHED or EXEC_FAIL. */
    private void aggregate(DmApprovalDO ticket) {
        List<DmTicketDbStmtDO> groups = ticketDbStmtDal.stmtMapper().queryByTicketId(ticket.getId());
        if (!groups.stream().allMatch(g -> Set.of("SUCCESS", "FAILED").contains(g.getExecStatus()))) return;
        if (groups.stream().anyMatch(g -> "FAILED".equals(g.getExecStatus()))) {
            if (ticket.getTicketStatus() != ApprovalStatus.EXEC_FAIL && ticket.getTicketStatus() != ApprovalStatus.REVISION) {
                approvalStateService.failExecution(ticket.getBizId(), "Administrator marked a database group failed");
            }
        } else {
            approvalStateService.completeExecution(ticket.getBizId());
        }
    }

    private void appendEvent(long ticketId, String uid, String from, String to, Map<String, Object> data) {
        DmDbChangeEventDO event = new DmDbChangeEventDO();
        event.setTicketId(ticketId);
        event.setEventType(GovEventType.TICKET_ADMIN_REPAIR.name());
        event.setFromStatus(from);
        event.setToStatus(to);
        event.setOperatorUid(uid);
        event.setEventData(JsonUtils.toJson(data));
        dbChangeEventDal.eventMapper().insert(event);
    }
}
