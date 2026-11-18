package com.clougence.clouddm.console.web.component.execute.unit;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitExecRService;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionRecoverFO;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionRetryFO;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.utils.JsonUtils;
import com.clougence.clouddm.console.web.model.fo.govticket.SqlExecutionVerifyFO;
import com.clougence.clouddm.console.web.util.CallUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionAttemptDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;

/** Same recovery rules for the applicant console and tenant-authenticated Open API commands. */
@Service
@Transactional(rollbackFor = Throwable.class)
public class SqlExecutionRecoveryService {
    @Resource private SqlExecutionStateService states;
    @Resource private ApprovalStateService approvalStateService;
    @Resource private TicketDbStmtDal ticketDal;
    @Resource private ApprovalDal approvalDal;
    @Resource private ExecutionDal executionDal;
    @Resource private ProdReleaseDal releaseDal;
    @Resource private SqlUnitExecRService worker;
    @Resource private AutoExecService autoExecService;
    @Resource private ProdReleaseStateMachine releaseStateMachine;

    /** Applicant explicitly retries the unchanged failed PRE unit and its unexecuted suffix. */
    public void retryPre(String puid, String uid, SqlExecutionRetryFO fo) {
        DmSqlExecutionPlanDO plan = authorize(puid, uid, fo.getPlanId(), fo.getExpectedRevision(), false);
        var group = ticketDal.stmtMapper().queryById(plan.getSourceGroupId());
        var ticket = approvalDal.approvalMapper().selectByIdForUpdate(group.getTicketId());
        var info = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        require("PRE".equals(plan.getExecutionScope()) && info != null && "PRE_DDL".equals(info.getTicketType())
            && Set.of(ApprovalStatus.EXEC_FAIL, ApprovalStatus.RUNNING).contains(ticket.getTicketStatus())
            && "FAILED".equals(group.getExecStatus()) && Integer.valueOf(2).equals(group.getExecutionModelVersion())
            && plan.getActiveAttemptId() == null && Set.of("FAILED", "ROLLED_BACK", "USER_ROLLED_BACK").contains(plan.getStatus())
            && Objects.equals(plan.getFullSql(), group.getSqlContent())
            && Objects.equals(plan.getSqlHash(), GovSqlHashUtils.hash(group.getSqlContent())));
        var view = states.view(plan);
        require(view.getUnits().stream().noneMatch(row -> Set.of("UNKNOWN", "RUNNING").contains(row.getStatus())));
        var boundary = view.getUnits().stream()
            .filter(row -> !Set.of("SUCCESS", "SKIPPED_VERIFIED").contains(row.getStatus())).findFirst().orElseThrow(() -> invalid());
        // A boundary that never ran is a legitimate resume point: confirming the failed unit as APPLIED
        // locks it as SKIPPED_VERIFIED, which moves the boundary onto the untouched suffix. Requiring a
        // failure there made exactly that confirmation a dead end — nothing left to execute, no retry.
        require(Objects.equals(fo.getUnitId(), boundary.getUnit().getUnitId())
            && Set.of("FAILED", "ROLLED_BACK", "USER_ROLLED_BACK", "PENDING").contains(boundary.getStatus()));
        var oldJob = executionDal.autoJobMapper().queryByDependOnGroupId(group.getId());
        require(oldJob != null && Set.of(AutoExecJobStatus.FAILED, AutoExecJobStatus.TERMINATION).contains(oldJob.getStatus()));
        approvalStateService.updateProcessStatus(ticket.getId(), ApprovalStage.EXECUTION, ApprovalProcessStatus.INIT, null);
        approvalStateService.resetExecutionProgress(ticket.getId());
        approvalStateService.updateApprovalStatus(ticket.getId(), ApprovalStatus.RUNNING, null);
        String jobBizId = com.clougence.clouddm.console.web.util.DmTeamUtils.nextExecJobBizId();
        autoExecService.createGroupJob(group, jobBizId, false,
            com.clougence.clouddm.api.console.autoexec.ErrorStrategy.NONE, DmI18nUtils.getLocale().toLanguageTag(), uid);
        autoExecService.startJob(jobBizId, uid);
        approvalStateService.markExecutionDispatched(ticket.getBizId());
    }

    public SqlExecutionViewVO recover(String puid, String uid, SqlExecutionRecoverFO fo, boolean openCommand) {
        DmSqlExecutionPlanDO plan = authorize(puid, uid, fo.getPlanId(), fo.getExpectedRevision(), openCommand);
        require(plan.getActiveAttemptId() != null && "UNKNOWN".equals(plan.getStatus()) && StringUtils.isNotBlank(fo.getReason()));
        DmExecAutoJobDO job = fenceActive(plan, uid, fo.getReason());
        DmSqlExecutionPlanDO recovered = states.getPlan(plan.getId());
        completeStoppedJob(job, recovered, fo.getReason());
        return states.view(recovered);
    }

    /** The caller has already locked and authorized the ticket return command. */
    public void prepareRevision(DmSqlExecutionPlanDO plan, String uid, String reason) {
        if (plan.getActiveAttemptId() == null) return;
        require("UNKNOWN".equals(plan.getStatus()));
        DmExecAutoJobDO currentJob = lastJob(plan);
        require(currentJob != null && executionDal.autoJobMapper().queryByIdForUpdate(currentJob.getId()) != null);
        String explanation = StringUtils.isNotBlank(reason) ? reason : "RETURN_FOR_REVISION";
        DmExecAutoJobDO job = fenceActive(plan, uid, explanation);
        completeStoppedJob(job, states.getPlan(plan.getId()), explanation);
    }

    public SqlExecutionViewVO verify(String puid, String uid, SqlExecutionVerifyFO fo, boolean openCommand) {
        DmSqlExecutionPlanDO plan = authorize(puid, uid, fo.getPlanId(), fo.getExpectedRevision(), openCommand);
        require(StringUtils.isNotBlank(fo.getReason()) && StringUtils.isNotBlank(fo.getUnitId())
            && List.of("APPLIED", "NOT_APPLIED", "PARTIAL").contains(fo.getDecision()));
        // Check the revision and unit before any remote fencing side effect.
        SqlExecutionViewVO current = states.view(plan);
        // FAILED is accepted next to UNKNOWN: a statement whose result came back as an error may still
        // have taken effect, and only the applicant can confirm that it did.
        require(current.getUnits().stream().anyMatch(u -> fo.getUnitId().equals(u.getUnit().getUnitId())
            && ("UNKNOWN".equals(u.getStatus()) || "RUNNING".equals(u.getStatus()) || "FAILED".equals(u.getStatus()))));
        DmExecAutoJobDO job = null;
        if (plan.getActiveAttemptId() != null) {
            job = fenceActive(plan, uid, fo.getReason());
            completeStoppedJob(job, states.getPlan(plan.getId()), fo.getReason());
        }
        DmSqlExecutionPlanDO verified = states.verify(fo.getPlanId(), fo.getExpectedRevision(), fo.getUnitId(),
            fo.getDecision(), fo.getReason(), uid);
        if ("SUCCESS".equals(verified.getStatus())) {
            if (job == null) job = lastJob(verified);
            require(job != null);
            completeVerifiedJob(job, fo.getReason());
        }
        return states.view(verified);
    }

    private DmSqlExecutionPlanDO authorize(String puid, String uid, Long planId, Integer revision, boolean openCommand) {
        require(planId != null && revision != null && StringUtils.isNotBlank(puid) && StringUtils.isNotBlank(uid));
        DmSqlExecutionPlanDO plan = states.getPlan(planId);
        var group = plan == null ? null : ticketDal.stmtMapper().queryById(plan.getSourceGroupId());
        var ticket = group == null ? null : approvalDal.approvalMapper().queryById(group.getTicketId());
        require(ticket != null && puid.equals(ticket.getPrimaryUid())
            && (openCommand || uid.equals(ticket.getOwnerUid())) && revision.equals(plan.getRevision()));
        if ("PROD".equals(plan.getExecutionScope())) {
            DmExecAutoJobDO job = lastJob(plan);
            require(job != null && job.getDependOnReleaseStmtId() != null);
            var stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
            require(stmt != null && releaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId()) != null);
        }
        require(approvalDal.approvalMapper().selectByIdForUpdate(ticket.getId()) != null);
        DmExecAutoJobDO currentJob = lastJob(plan);
        if (currentJob != null) require(executionDal.autoJobMapper().queryByIdForUpdate(currentJob.getId()) != null);
        // Re-read after coordinator acquisition; state methods enforce the revision again under plan lock.
        plan = states.getPlan(planId);
        require(plan != null && revision.equals(plan.getRevision()));
        return plan;
    }

    private DmExecAutoJobDO fenceActive(DmSqlExecutionPlanDO plan, String uid, String reason) {
        DmSqlExecutionAttemptDO attempt = states.view(plan).getAttempts().stream()
            .filter(a -> plan.getActiveAttemptId().equals(a.getAttemptId())).findFirst().orElse(null);
        require(attempt != null);
        DmExecAutoJobDO job = executionDal.autoJobMapper().queryById(attempt.getJobId());
        require(job != null && StringUtils.isNotBlank(job.getWorkerSeqNumber()));
        // buildSendDTO requires the assigned worker to be connected. Offline is not proof of termination.
        require(worker.isUnitJobStopped(CallUtils.buildSendDTO(job.getWorkerSeqNumber()), job.getId(), attempt.getAttemptId()));
        states.markLostAttempt(job.getId(), reason);
        states.confirmAttemptStopped(job.getId(), attempt.getAttemptId(), uid,
            "WORKER_FENCE:" + job.getWorkerSeqNumber() + ":" + reason);
        return job;
    }

    private DmExecAutoJobDO lastJob(DmSqlExecutionPlanDO plan) {
        List<DmSqlExecutionAttemptDO> attempts = states.view(plan).getAttempts();
        if (attempts.isEmpty()) return null;
        return executionDal.autoJobMapper().queryById(attempts.get(attempts.size() - 1).getJobId());
    }

    private void completeStoppedJob(DmExecAutoJobDO job, DmSqlExecutionPlanDO recovered, String reason) {
        if ("SUCCESS".equals(recovered.getStatus())) {
            completeVerifiedJob(job, reason);
        } else if (executionDal.autoJobMapper().markJobFailedIfActive(job.getId()) == 1) {
            if (job.getDependOnReleaseStmtId() != null) autoExecService.handleReleaseJobCompletion(job.getId(), false, reason);
            else autoExecService.handleV2JobCompletion(job.getId(), false, reason);
        }
    }

    private void completeVerifiedJob(DmExecAutoJobDO job, String reason) {
        if (job.getDependOnReleaseStmtId() != null) {
            var stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
            require(stmt != null);
            var release = releaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId());
            require(release != null && (ProdReleaseStatus.EXECUTING.name().equals(release.getStatus())
                || ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())));
            // A new revision must never be completed by verifying an older disposed job.
            var current = executionDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
            require(current != null && Objects.equals(current.getId(), job.getId()));
            if (ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())) {
                require(releaseStateMachine.transit(release.getId(), ProdReleaseStatus.PARTIAL_FAILED, ProdReleaseStatus.EXECUTING));
            }
            executionDal.autoJobMapper().updateJobStatus(job.getId(), AutoExecJobStatus.FINISH);
            autoExecService.handleReleaseJobCompletion(job.getId(), true, reason);
        } else {
            require(job.getDependOnGroupId() != null);
            var current = executionDal.autoJobMapper().queryByDependOnGroupId(job.getDependOnGroupId());
            require(current != null && Objects.equals(current.getId(), job.getId()));
            executionDal.autoJobMapper().updateJobStatus(job.getId(), AutoExecJobStatus.FINISH);
            autoExecService.handleV2JobCompletion(job.getId(), true, reason);
        }
    }

    private ErrorMessageException invalid() {
        return new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
    }

    private void require(boolean condition) {
        if (!condition) throw invalid();
    }
}
