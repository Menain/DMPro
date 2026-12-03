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
package com.clougence.clouddm.console.web.component.approval.handler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.console.web.component.approval.ApprovalHandler;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.cicd.ImMessageType;
import com.clougence.clouddm.console.web.component.cicd.ImSenderService;
import com.clougence.clouddm.console.web.component.cicd.model.ChangeTicketInfo;
import com.clougence.clouddm.console.web.component.governance.GovTicketV2FormAssembler;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.vo.PrimaryUserVO;
import com.clougence.clouddm.console.web.service.cicd.ChangeCascadeService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.ChangeFlowDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.auth.RsAuthPersonObj;
import com.clougence.clouddm.platform.dal.model.cicd.*;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.plugin.PluginManager;
import com.clougence.clouddm.sdk.approval.ApprovalActivityInfo;
import com.clougence.clouddm.sdk.approval.ApprovalCreateInstanceResult;
import com.clougence.clouddm.sdk.approval.ApprovalProviderSpi;
import com.clougence.clouddm.sdk.approval.form.ChangeForm;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel;
import com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel;
import com.clougence.utils.CollectionUtils;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.i18n.I18nUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ChangeApprovalHandler implements ApprovalHandler {
    @Resource
    private ChangeFlowDal        changeFlowDal;
    @Resource
    private ExecutionDal         execDal;
    @Resource
    private AuthDal              authDal;
    @Resource
    private ApprovalDal          approvalDal;
    @Resource
    private ApprovalStateService approvalStateService;
    @Resource
    private TicketDbStmtDal      ticketDbStmtDal;
    @Resource
    private ChangeCascadeService changeCascadeService;
    @Resource
    private GovTicketV2FormAssembler govTicketV2FormAssembler;
    // @Lazy: B6 M1 ghost sweep probe — governance component layer, safe-side proxy injection (iron rule)
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.GhostGroupCompletionService ghostGroupCompletionService;
    // @Lazy: B6 M2 segment sweep repair (advance+aggregate dual duty) — safe-side proxy injection (iron rule)
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.TicketSegmentService ticketSegmentService;

    @Override
    public ApprovalBiz handleType() {
        return ApprovalBiz.DM_CHANGE;
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void executeTicket(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(approvalId);
        DmExecAutoJobDO jobDO = this.execDal.autoJobMapper().queryByDependOnBizId(ticketDO.getBizId());
        if (jobDO == null) {
            this.recoverV2CompletionIfDue(ticketDO);
            return;
        }

        this.updateExecutionStatus(approvalId, jobDO.getStatus(), sender);
    }

    /**
     * v2 group jobs carry depend_on_group_id, so the legacy lookup in executeTicket never sees
     * them: when every group of such a ticket already reached a terminal state but the
     * completion aggregation was lost (concurrent callbacks racing on RR snapshots), finish or
     * fail the ticket here on the WAIT_EXEC scheduler sweep. Aggregation semantics mirror
     * AutoExecServiceImpl.handleV2JobCompletion.
     * <p>
     * Takes the same ticket row lock ({@code selectByIdForUpdate}) as the callback path so a
     * concurrent {@code handleV2JobCompletion} that already drove the ticket to a terminal
     * status is visible here — without it the sweep and callback could both invoke
     * completeExecution/failExecution and duplicate the terminal transition.
     */
    private void recoverV2CompletionIfDue(DmApprovalDO ticketDO) {
        DmApprovalDO locked = this.approvalDal.approvalMapper().selectByIdForUpdate(ticketDO.getId());
        if (locked == null || ApprovalStatus.isEndStatus(locked.getTicketStatus())) {
            return; // already completed/failed by the concurrent callback (or ticket gone)
        }
        // B6 M1 (R2, design §6.3): ghost liveness probe under the SAME row lock — an EXECUTING
        // group whose GHOST AsyncTask died (host-affinity orphan / lost session / lost writeback)
        // is judged FAILED here so the aggregation tail below can still finish the ticket. The
        // scan set stays unchanged (still the WAIT_EXEC sweep — zero new statuses in the IN set).
        this.probeGhostGroupsIfDue(locked);
        List<DmTicketDbStmtDO> groups = this.ticketDbStmtDal.stmtMapper().queryByTicketId(locked.getId());
        if (groups.isEmpty()) {
            return; // legacy ticket without groups: nothing to recover
        }
        boolean allTerminal = groups.stream().allMatch(g ->
            "SUCCESS".equals(g.getExecStatus()) || "FAILED".equals(g.getExecStatus()));
        if (!allTerminal) {
            return;
        }
        if (groups.stream().anyMatch(g -> "FAILED".equals(g.getExecStatus()))) {
            this.approvalStateService.failExecution(locked.getBizId(),
                "One or more database groups failed execution");
        } else {
            this.approvalStateService.completeExecution(locked.getBizId());
        }
    }

    /**
     * Ghost-only sweep extension (B6 M1, extended by M2): probes the EXECUTING groups of a
     * ghost-marked ticket for task/session liveness and judges dead ones FAILED (no aggregation
     * here — the caller's tail does it uniformly). Pure-autoexec tickets (no ghost flags) return
     * immediately with ZERO behavior change; probe failures are caught per group and retried on
     * the next cycle.
     * <p>
     * B6 M2 dual-duty extension: a group carrying a segment runtime (exec_segments) is routed to
     * the segment orchestrator's repair instead — "组 EXECUTING ∧ 当前段终态/作业终态 ∧ 下段未派发
     * → 补推进" + "全段终态 → 组终态补写" (the contractual WAIT_EXEC safety net, hybrid ruling —
     * the scan set stays unchanged, still no new statuses in the IN set). The M1 positional-flag
     * probe below serves ONLY unsegmented ghost groups (segmented groups always carry the flags
     * too — the runtime check must precede the flag check to avoid double-judging).
     */
    private void probeGhostGroupsIfDue(DmApprovalDO locked) {
        ApprovalMO mo;
        try {
            mo = JsonUtils.toObj(locked.getTicketInfo(), ApprovalMO.class);
        } catch (Exception e) {
            // JsonUtils sneaky-throws the CHECKED JsonProcessingException — catch Exception, not
            // RuntimeException (same fix shape as GhostServiceImpl.parseTaskConfig); an unparsable
            // ticketInfo must skip the ghost probe, never break the sweep's aggregation tail.
            return; // unparsable ticketInfo — nothing ghost-related can be trusted
        }
        if (!com.clougence.clouddm.console.web.component.governance.GhostRouteFlags.anyRouted(mo)) {
            return;
        }
        List<DmTicketDbStmtDO> groups = this.ticketDbStmtDal.stmtMapper().queryByTicketId(locked.getId());
        for (int i = 0; i < groups.size(); i++) {
            DmTicketDbStmtDO group = groups.get(i);
            if (!"EXECUTING".equals(group.getExecStatus())) {
                continue;
            }
            // B6 M2: segmented groups → the orchestrator's advance+aggregate repair (the ghost
            // liveness probe for a GHOST segment lives inside, keyed by segmentIndex — it never
            // depends on autoexec task rows, which die with the segment job replacement, 前瞻④)
            if (StringUtils.isNotBlank(group.getExecSegments())) {
                try {
                    this.ticketSegmentService.repairGroupUnderLock(locked, group);
                } catch (Exception e) {
                    log.warn("[ChangeApproval] segment repair failed for ticket {} group {} (next sweep retries)",
                        locked.getId(), group.getId(), e);
                }
                continue;
            }
            if (!com.clougence.clouddm.console.web.component.governance.GhostRouteFlags.isRouted(mo, i)) {
                continue;
            }
            try {
                this.ghostGroupCompletionService.probeGhostGroupUnderLock(locked, group);
            } catch (Exception e) {
                log.warn("[ChangeApproval] ghost liveness probe failed for ticket {} group {} (next sweep retries)",
                    locked.getId(), group.getId(), e);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void runningCheck(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(approvalId);
        if (ticketDO == null) {
            log.warn("[ChangeApproval] runningCheck skipped: ticket {} no longer exists", approvalId);
            return;
        }
        DmExecAutoJobDO jobDO = this.execDal.autoJobMapper().queryByDependOnBizId(ticketDO.getBizId());
        if (jobDO == null) {
            // V2 group jobs do not carry dependOnBizId, so a missing legacy job is expected for
            // those tickets; their terminal state is aggregated from the group jobs instead.
            log.warn("[ChangeApproval] runningCheck skipped: no legacy dependOnBizId job for ticket {} ({})",
                approvalId, ticketDO.getBizId());
            return;
        }
        this.updateExecutionStatus(approvalId, jobDO.getStatus(), sender);
    }

    private void updateExecutionStatus(long approvalId, AutoExecJobStatus status, ImSenderService sender) {
        switch (status) {
            case FINISH -> {
                this.approvalStateService.updateProcessStatus(approvalId, ApprovalStage.EXECUTION, ApprovalProcessStatus.FINISH, null);
                this.approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.FINISHED, null);
                this.approvalCompleted(approvalId, ApprovalBiz.DM_CHANGE, sender);
            }
            case FAILED -> {
                this.approvalStateService.updateProcessStatus(approvalId, ApprovalStage.EXECUTION, ApprovalProcessStatus.FAIL, null);
                this.approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.EXEC_FAIL, null);
            }
            case PAUSE -> {
                this.approvalStateService.updateProcessStatus(approvalId, ApprovalStage.EXECUTION, ApprovalProcessStatus.PAUSE, null);
                this.approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.EXEC_PAUSE, null);
            }
            default -> {
                // Execution progress states are synchronized by execution callbacks.
            }
        }
    }

    @Override
    public List<PrimaryUserVO> queryPerson(long approvalId) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(approvalId);
        List<PrimaryUserVO> userVOS = new ArrayList<>();

        // add primary account
        DmAuthUserDO parentUserDO = this.authDal.userMapper().queryByUid(ticketDO.getPrimaryUid());
        PrimaryUserVO primaryUserVO = new PrimaryUserVO();
        primaryUserVO.setUid(ticketDO.getPrimaryUid());
        primaryUserVO.setUsername(parentUserDO.getUsername());
        userVOS.add(primaryUserVO);

        // add sub account who have auth to approval ticket and manger datasource
        List<RsAuthPersonObj> personDOS = this.authDal.userMapper().queryApproPerson(//
                AccountType.SUB_ACCOUNT, parentUserDO.getId(), ticketDO.getBindDsId(), ticketDO.getLevelPath());
        for (RsAuthPersonObj personDO : personDOS) {
            List<String> roleAuthLabels = personDO.getRoleAuthLabels();
            List<String> resAuthLabel = personDO.getResAuthLabel();
            if (CollectionUtils.isNotEmpty(roleAuthLabels) //
                && CollectionUtils.isNotEmpty(resAuthLabel) //
                && roleAuthLabels.contains(SecRoleAuthLabel.RDP_WORKER_ORDER_APPROVE) //
                && resAuthLabel.contains(SecDataAuthLabel.DM_DAUTH_TICKET)) //
            {
                PrimaryUserVO primaryUserVO2 = new PrimaryUserVO();
                primaryUserVO2.setUid(personDO.getUid());
                primaryUserVO2.setUsername(personDO.getUsername());
                userVOS.add(primaryUserVO2);
            }
        }

        return userVOS;
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void createApproval(long approvalId, ImSenderService sender) {
        DmApprovalDO ticketDO = approvalDal.approvalMapper().selectByIdForUpdate(approvalId);
        if (ticketDO.getApproType() == ApprovalType.Internal
            || ticketDO.getApproType() == ApprovalType.External) {
            return; // only external approval need to create approval instance.
        }

        ChangeForm form = convertToChangeForm(ticketDO, ticketDO.getApproTemplateIdentity());

        ApprovalCreateInstanceResult createInstance;
        try {
            ApprovalProviderSpi approvalSdkService = PluginManager.findSpi(ApprovalProviderSpi.class, ticketDO.getApproType().name());
            createInstance = approvalSdkService.createApprovalInstance(ticketDO.getPrimaryUid(), form);
        } catch (ThirdPartyApiException e) {
            this.approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.FAILED, e.getMessage());
            this.approvalFailed(approvalId, ticketDO.getApproBiz(), sender);
            return;
        }

        for (ApprovalActivityInfo activity : createInstance.getActivityList()) {
            this.approvalStateService
                .initializeActivity(ticketDO.getId(), ApprovalStage.APPROVAL, activity.getActivityId(), activity.getActivityName(), activity.getOrder(), null, null);
        }

        String url = null;
        if (createInstance.getApprovalUrl() != null) {
            url = JsonUtils.toJson(createInstance.getApprovalUrl());
        }
        approvalDal.approvalMapper().updateThirdApprovalInfo(ticketDO.getId(), createInstance.getApprovalIdentity(), url);
    }

    @Override
    public void approvalCompleted(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        this.updateChange(approvalId, ChangeStep.FINISH, ChangeStatus.READY, sender, (ticket, change, locale) -> {
            return DmI18nUtils.getMessage(I18nDmMsgKeys.CICD_CHANGE_TICKET_FINISH_MESSAGE.name(), locale, change.getChangeName());
        });
    }

    @Override
    public void approvalApproved(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        this.approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.WAIT_CONFIRM, null);
    }

    @Override
    public void approvalRejected(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        this.updateChange(approvalId, ChangeStep.APPROVAL, ChangeStatus.FAILED, sender, (ticket, change, locale) -> {
            return DmI18nUtils.getMessage(I18nDmMsgKeys.CICD_CHANGE_TICKET_REFUSE_MESSAGE.name(), locale, change.getChangeName());
        });
    }

    @Override
    public void approvalFailed(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        this.updateChange(approvalId, ChangeStep.APPROVAL, ChangeStatus.FAILED, sender, (ticket, change, locale) -> {
            return DmI18nUtils.getMessage(I18nDmMsgKeys.CICD_CHANGE_TICKET_FAILED_MESSAGE.name(), locale, change.getChangeName());
        });
    }

    @Override
    public void approvalCanceled(long approvalId, ApprovalBiz bizType, ImSenderService sender) {
        this.updateChange(approvalId, ChangeStep.APPROVAL, ChangeStatus.FAILED, sender, (ticket, change, locale) -> {
            return DmI18nUtils.getMessage(I18nDmMsgKeys.CICD_CHANGE_TICKET_CANCELED_MESSAGE.name(), locale, change.getChangeName());
        });
    }

    private void updateChange(long approvalId, ChangeStep changeStep, ChangeStatus changeStatus, ImSenderService sender, ChangeMessageFunction changeMessage) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(approvalId);
        ApprovalMO info = JsonUtils.toObj(ticketDO.getTicketInfo(), ApprovalMO.class);
        if (info == null || info.getChangeOwnerUid() == null || info.getChangeId() == null) {
            return;
        }

        DmChangeDO changeDO = this.changeFlowDal.changeMapper().queryChangeById(info.getChangeId());
        List<DmChangeItemDO> changeItems = this.changeFlowDal.changeItemMapper().queryChangeItemByChangeId(info.getChangeOwnerUid(), info.getChangeId(), ChangeItemType.TICKET);
        DmChangeItemDO item = changeItems.isEmpty() ? null : changeItems.get(0);
        if (item == null || StringUtils.isBlank(item.getContent())) {
            return;
        }
        ChangeTicketInfo ticketInfo = JsonUtils.toObj(item.getContent(), ChangeTicketInfo.class);
        if (ticketInfo == null || approvalId != ticketInfo.getTicketId()) {
            return; // maybe restart flow.
        }

        //
        String language = sender.getFlowLanguage(changeDO.getOwnerUid(), changeDO.getRefFlowId());
        Locale locale = I18nUtils.getLocale(language);
        String changeMessageStr = changeMessage.apply(ticketDO, changeDO, locale);

        // send message
        ImMessageType sendMessageAndType = null;
        int version = changeDO.getVersion();
        if (changeDO.getCurrentStep() != changeStep) {
            if (this.changeFlowDal.changeMapper().updateStepTo(changeDO.getId(), version, changeStep, changeMessageStr) != 1) {
                throw new IllegalStateException("change state changed while applying approval step");
            }
            version++;
            sendMessageAndType = ImMessageType.ChangeLife;
        }
        if (changeDO.getCurrentStatus() != changeStatus) {
            if (this.changeFlowDal.changeMapper().updateStatusTo(changeDO.getId(), version, changeStatus, changeMessageStr) != 1) {
                throw new IllegalStateException("change state changed while applying approval status");
            }
            sendMessageAndType = ImMessageType.ChangeNotice;
        }

        if (changeStatus == ChangeStatus.FAILED) {
            DmChangeDO updated = this.changeFlowDal.changeMapper().queryChangeById(changeDO.getId());
            if (this.changeFlowDal.changeMapper().lockChangeById(updated.getId(), updated.getVersion()) != 1) {
                throw new IllegalStateException("change state changed while locking terminal approval change");
            }
            this.changeCascadeService.onChangeTerminal(updated);
        }
        if (sendMessageAndType != null) {
            sender.sendMessage(changeDO.getOwnerUid(), changeDO.getRefFlowId(), sendMessageAndType, changeMessageStr);
        }
    }

    private ChangeForm convertToChangeForm(DmApprovalDO ticketDO, String templateId) {
        ApprovalMO info;
        try {
            info = JsonUtils.toObj(ticketDO.getTicketInfo(), ApprovalMO.class);
        } catch (Exception e) {
            // D8: parse failure → fallback to CI/CD path (never let governance detection become a CI/CD failure mode)
            info = null;
        }
        // P4: v2 governance ticket branch (PRE_DDL / PROD_DML) — ticketType is set; legacy role is not
        if (info != null && info.getTicketType() != null) {
            return govTicketV2FormAssembler.build(ticketDO, info, templateId);
        }
        // —— CI/CD original logic (zero change) ——
        if (info == null || info.getChangeOwnerUid() == null || info.getChangeId() == null) {
            throw new IllegalArgumentException("ticket info is null");
        }

        DmChangeDO changeDO = this.changeFlowDal.changeMapper().queryChangeById(info.getChangeId());
        DmChangeFlowDO flowDO = this.changeFlowDal.flowMapper().queryByOwnerAndId(changeDO.getOwnerUid(), changeDO.getRefFlowId());
        DmAuthUserDO userDO = this.authDal.userMapper().queryByUid(ticketDO.getOwnerUid());

        ChangeForm form = new ChangeForm();
        form.setTicketUserPhone(userDO.getPhone());
        form.setTicketDesc(ticketDO.getDescription());
        form.setTicketTitle(ticketDO.getTicketTitle());
        form.setTemplateIdentity(templateId);

        form.setTargetDs(ticketDO.getTargetInfo());
        form.setExecuteSql(ticketDO.getRawSql());
        form.setFlowName(flowDO.getFlowName());
        form.setChangeName(changeDO.getChangeName());
        form.setBranch(changeDO.getChangeBranch());
        // Risk level + impact scope (design D5: v1 CI/CD form fields)
        form.setRiskLevel(info.getRiskLevel());
        form.setImpactScopeText(info.getImpactScopeText());
        return form;
    }

    private interface ChangeMessageFunction {

        String apply(DmApprovalDO ticket, DmChangeDO change, Locale locale);
    }
}
