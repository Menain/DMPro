package com.clougence.clouddm.console.web.provider;

import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.clougence.clouddm.api.console.autoexec.SqlUnitResultRService;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.comm.RSocketApiClass;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.clouddm.platform.dal.model.execution.*;
import jakarta.annotation.Resource;

@Service
@RSocketApiClass
public class SqlUnitResultRServiceProvider extends AbstractBasicProvider implements SqlUnitResultRService {
    @Resource private SqlExecutionStateService states;
    @Resource private ExecutionDal executionDal;
    @Resource private AutoExecService autoExecService;
    @Resource private com.clougence.clouddm.platform.dal.access.ApprovalDal approvalDal;
    @Resource private com.clougence.clouddm.platform.dal.access.TicketDbStmtDal ticketDal;
    @Resource private com.clougence.clouddm.platform.dal.access.ProdReleaseDal releaseDal;
    @Resource private com.clougence.clouddm.console.web.component.governance.ReleaseRuleCheckService releaseRuleCheck;
    @Resource private com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService releaseUnitRoute;

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public boolean startUnit(WorkerIdentity identity, Long jobId, String unitId, Integer revision, String attemptId) {
        if (jobId == null || !checkAccessKey(identity)) return false;
        DmExecAutoJobDO locked = lockJob(jobId);
        if (!ownsJob(identity, locked)) return false;
        if (locked.getStatus() == AutoExecJobStatus.PAUSING || releasePausing(locked)) return false;
        if (locked.getDependOnReleaseStmtId() != null) {
            String denial = releaseRuleDenial(locked, unitId);
            if (denial != null) {
                states.rejectUnit(identity, jobId, unitId, revision, attemptId, denial);
                return false;
            }
            // Large ALTER / UPDATE / DELETE units are decided against production now and handed to gh-ost / batches.
            var decision = releaseRouteDecision(locked, unitId);
            if (decision != null && decision.rejection() != null) {
                states.rejectUnit(identity, jobId, unitId, revision, attemptId, decision.rejection());
                return false;
            }
            if (decision != null && decision.route() != null) {
                states.routeUnit(identity, jobId, unitId, revision, attemptId, decision.route());
                return false;
            }
        }
        if (!states.startUnit(identity, jobId, unitId, revision, attemptId)) return false;
        if (locked.getStatus() == AutoExecJobStatus.WAIT_EXEC
            && executionDal.autoJobMapper().startJob(jobId, identity.getWorkerSeqNumber()) != 1) {
            // Roll back the unit claim together with a failed job transition; never grant orphan SQL execution.
            throw new IllegalStateException("Execution unit job start was rejected.");
        }
        autoExecService.markJobExecutionRunning(jobId);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public boolean progressUnit(WorkerIdentity identity, SqlUnitResultDTO result) {
        return owns(identity, result.getJobId()) && states.progressUnit(identity, result);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public boolean finishUnit(WorkerIdentity identity, SqlUnitResultDTO result) {
        return owns(identity, result.getJobId()) && states.reportUnit(identity, result);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public boolean finishUnitJob(WorkerIdentity identity, Long jobId, String attemptId, String status, String message) {
        if (!owns(identity, jobId)) return false;
        var plan = states.finishAttempt(identity, jobId, attemptId, status, message);
        if (plan == null) return false;
        boolean success = "SUCCESS".equals(plan.getStatus());
        DmExecAutoJobDO job = executionDal.autoJobMapper().queryById(jobId);
        if ("ROUTED".equals(plan.getStatus())) {
            // the attempt handed its current unit to gh-ost / DML batches; their terminal hook continues the statement
            releaseUnitRoute.launchUnderLock(job, plan);
            return true;
        }
        int changed;
        if ("PAUSED".equals(plan.getStatus())) {
            changed = executionDal.autoJobMapper().pauseJobIfActive(jobId);
            if (changed == 1 && job.getDependOnReleaseStmtId() != null) autoExecService.handleReleaseJobPaused(jobId);
            return true;
        }
        if (success) changed = executionDal.autoJobMapper().finishJobIfActive(jobId);
        else changed = executionDal.autoJobMapper().markJobFailedIfActive(jobId);
        if (!success && message == null) message = states.failureMessage(plan);
        if (changed == 1) {
            String safeMessage = com.clougence.clouddm.console.web.util.DbErrorSanitizer.sanitize(message);
            if (job.getDependOnReleaseStmtId() != null) autoExecService.handleReleaseJobCompletion(jobId, success, safeMessage);
            else autoExecService.handleV2JobCompletion(jobId, success, safeMessage);
        }
        return true;
    }

    /** Production units pass the security rules right before they run; schema state is left to the database itself. */
    private String releaseRuleDenial(DmExecAutoJobDO job, String unitId) {
        var stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        var plan = states.getPlanForJob(job.getId());
        var unit = stmt == null || plan == null ? null : states.unitOf(plan, unitId);
        if (unit == null) return null;
        String sql = unit.getStatements().stream().map(statement -> statement.getSql().trim())
            .map(text -> text.endsWith(";") ? text : text + "\n;").collect(java.util.stream.Collectors.joining("\n"));
        return releaseRuleCheck.check(stmt.getProdDsId(), stmt.getProdDbName(), job.getUid(), sql);
    }

    private com.clougence.clouddm.console.web.component.governance.ReleaseUnitRouteService.Decision releaseRouteDecision(
        DmExecAutoJobDO job, String unitId) {
        var stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        var plan = states.getPlanForJob(job.getId());
        var unit = stmt == null || plan == null ? null : states.unitOf(plan, unitId);
        return unit == null ? null : releaseUnitRoute.decide(stmt, unit, job.getUid());
    }

    private boolean releasePausing(DmExecAutoJobDO job) {
        if (job.getDependOnReleaseStmtId() == null) return false;
        var stmt = releaseDal.stmtMapper().queryById(job.getDependOnReleaseStmtId());
        var release = stmt == null ? null : releaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId());
        return release == null || !"EXECUTING".equals(release.getStatus());
    }

    private boolean owns(WorkerIdentity identity, Long jobId) {
        if (!checkAccessKey(identity) || jobId == null) return false;
        DmExecAutoJobDO job = lockJob(jobId);
        return ownsJob(identity, job);
    }

    private DmExecAutoJobDO lockJob(Long jobId) {
        DmExecAutoJobDO hint = executionDal.autoJobMapper().queryById(jobId);
        if (hint == null) return null;
        // Match revision/return paths: business coordinator precedes job, plan and attempt locks.
        if (hint.getDependOnReleaseStmtId() != null) {
            var stmt = releaseDal.stmtMapper().queryById(hint.getDependOnReleaseStmtId());
            if (stmt == null || releaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId()) == null) return null;
        } else if (hint.getDependOnGroupId() != null) {
            var group = ticketDal.stmtMapper().queryById(hint.getDependOnGroupId());
            if (group == null || approvalDal.approvalMapper().selectByIdForUpdate(group.getTicketId()) == null) return null;
        } else return null;
        return executionDal.autoJobMapper().queryByIdForUpdate(jobId);
    }

    private boolean ownsJob(WorkerIdentity identity, DmExecAutoJobDO job) {
        return job != null && job.getConfig() != null
            && Integer.valueOf(2).equals(job.getConfig().getExecutionModelVersion())
            && Objects.equals(job.getWorkerSeqNumber(), identity.getWorkerSeqNumber())
            && (job.getStatus() == AutoExecJobStatus.WAIT_EXEC || job.getStatus() == AutoExecJobStatus.EXECUTING
                || job.getStatus() == AutoExecJobStatus.PAUSING);
    }
}
