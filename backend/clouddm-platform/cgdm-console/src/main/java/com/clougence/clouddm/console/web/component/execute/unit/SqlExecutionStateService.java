package com.clougence.clouddm.console.web.component.execute.unit;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.util.DbErrorSanitizer;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.platform.dal.mapper.execution.DmExecAsyncTaskMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionAttemptMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionPlanMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionRevisionMapper;
import com.clougence.clouddm.platform.dal.mapper.executionunit.DmSqlExecutionVerificationMapper;
import com.clougence.clouddm.platform.dal.model.execution.AsyncTaskProcessType;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAsyncTaskDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionAttemptDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionRevisionDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionVerificationDO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionStatement;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;

import jakarta.annotation.Resource;

/** Durable execution facts outlive disposable autoexec jobs. All writes lock plan before attempt. */
@Service
@lombok.extern.slf4j.Slf4j
@Transactional(rollbackFor = Throwable.class)
public class SqlExecutionStateService {
    @Resource
    private DmSqlExecutionPlanMapper planMapper;
    @Resource
    private DmSqlExecutionRevisionMapper revisionMapper;
    @Resource
    private DmSqlExecutionAttemptMapper attemptMapper;
    @Resource
    private DmSqlExecutionVerificationMapper verificationMapper;
    @Resource
    private DmExecAsyncTaskMapper asyncTaskMapper;

    public DmSqlExecutionPlanDO ensurePlan(String scopeKey, String scope, long sourceGroupId,
                                         long dsId, String dbName, String fullSql,
                                         SqlExecutionUnitPlan sourcePlan, String operator) {
        DmSqlExecutionPlanDO existing = planMapper.queryByScopeKey(scopeKey);
        if (existing != null) {
            existing = planMapper.queryForUpdate(existing.getId());
            require(Objects.equals(existing.getFullSql(), fullSql)
                && Objects.equals(existing.getDsId(), dsId)
                && Objects.equals(existing.getDbName(), dbName)
                && Objects.equals(existing.getSourceGroupId(), sourceGroupId)
                && Objects.equals(existing.getExecutionScope(), scope));
            return existing;
        }
        SqlExecutionUnitPlan plan = copy(sourcePlan, SqlExecutionUnitPlan.class);
        require(plan != null && Integer.valueOf(2).equals(plan.getModelVersion())
            && plan.getUnits() != null && !plan.getUnits().isEmpty());
        assignIdentities(plan.getUnits(), 1);
        DmSqlExecutionPlanDO row = new DmSqlExecutionPlanDO();
        row.setScopeKey(scopeKey);
        row.setExecutionScope(scope);
        row.setSourceGroupId(sourceGroupId);
        row.setDsId(dsId);
        row.setDbName(dbName);
        row.setRevision(1);
        row.setPlanJson(JsonUtils.toJson(plan));
        row.setStateJson("[]");
        row.setStatus("PENDING");
        row.setSqlHash(GovSqlHashUtils.hash(fullSql));
        row.setFullSql(fullSql);
        require(planMapper.insert(row) == 1);
        insertRevision(row, operator, "INITIAL");
        return row;
    }

    public DmSqlExecutionAttemptDO beginAttempt(long planId, long jobId, String uid) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getActiveAttemptId() == null && !hasUnknown(readState(plan))
            && readState(plan).stream().noneMatch(r -> "RUNNING".equals(r.getStatus())));
        require(attemptMapper.queryByJobId(jobId) == null);
        require(readPlan(plan).getUnits().stream().anyMatch(u -> !locked(resultMap(plan).get(u.getUnitId()))));
        String attemptId = UUID.randomUUID().toString();
        require(planMapper.beginAttempt(planId, plan.getRevision(), attemptId) == 1);
        DmSqlExecutionAttemptDO attempt = new DmSqlExecutionAttemptDO();
        attempt.setAttemptId(attemptId);
        attempt.setPlanId(planId);
        attempt.setRevision(plan.getRevision());
        attempt.setJobId(jobId);
        attempt.setStatus("WAIT_EXEC");
        attempt.setUnitResultsJson("[]");
        attempt.setOperatorUid(uid);
        require(attemptMapper.insert(attempt) == 1);
        log.info("[SqlExecution] requestId={}, stage=attempt_created, planId={}, sourceGroupId={}, jobId={}, attemptId={}, revision={}, uid={}",
            org.slf4j.MDC.get("requestId"), planId, plan.getSourceGroupId(), jobId, attemptId, plan.getRevision(), uid);
        return attempt;
    }

    public boolean startUnit(WorkerIdentity worker, long jobId, String unitId, int revision, String attemptId) {
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByAttemptId(attemptId);
        if (hint == null) {
            return false;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(attemptId);
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        if (!nextUnit(plan, attempt, states, worker, jobId, unitId, revision, attemptId)) {
            return false;
        }
        if (attemptMapper.claimUnit(attemptId, revision, worker.getWorkerSeqNumber(), unitId, revision) != 1) {
            return false;
        }
        SqlUnitResultDTO running = new SqlUnitResultDTO();
        running.setJobId(jobId);
        running.setUnitId(unitId);
        running.setUnitVersion(revision);
        running.setAttemptId(attemptId);
        running.setStatus("RUNNING");
        running.setStartedAt(System.currentTimeMillis());
        states.put(unitId, running);
        require(planMapper.updateState(plan.getId(), revision, attemptId,
            JsonUtils.toJson(new ArrayList<>(states.values())), "RUNNING") == 1);
        log.info("[SqlExecution] stage=unit_started, planId={}, jobId={}, attemptId={}, unitId={}, revision={}, worker={}",
            plan.getId(), jobId, attemptId, unitId, revision, worker.getWorkerSeqNumber());
        return true;
    }

    private boolean nextUnit(DmSqlExecutionPlanDO plan, DmSqlExecutionAttemptDO attempt, Map<String, SqlUnitResultDTO> states,
                             WorkerIdentity worker, long jobId, String unitId, int revision, String attemptId) {
        if (!active(plan, attempt, worker, jobId, revision) || "UNKNOWN".equals(plan.getStatus())
            || attempt.getCurrentUnitId() != null) {
            return false;
        }
        SqlExecutionUnit next = readPlan(plan).getUnits().stream()
            .filter(u -> !locked(states.get(u.getUnitId()))).findFirst().orElse(null);
        return next != null && Objects.equals(next.getUnitId(), unitId)
            && !hasUnknown(new ArrayList<>(states.values()))
            && (states.get(unitId) == null || !Objects.equals(states.get(unitId).getAttemptId(), attemptId));
    }

    /**
     * Hands the worker's next unit to a console executor (gh-ost / DML batch). The unit stays RUNNING
     * without a worker claim, so the worker stops at this boundary and its attempt ends as ROUTED.
     */
    public boolean routeUnit(WorkerIdentity worker, long jobId, String unitId, int revision, String attemptId,
                             com.clougence.clouddm.api.sidecar.autoexec.SqlUnitRouteDTO route) {
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByAttemptId(attemptId);
        if (hint == null) {
            return false;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(attemptId);
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        if (!nextUnit(plan, attempt, states, worker, jobId, unitId, revision, attemptId)) {
            return false;
        }
        SqlUnitResultDTO routed = new SqlUnitResultDTO();
        routed.setJobId(jobId);
        routed.setUnitId(unitId);
        routed.setUnitVersion(revision);
        routed.setAttemptId(attemptId);
        routed.setStatus("RUNNING");
        routed.setRoute(route);
        routed.setStartedAt(System.currentTimeMillis());
        states.put(unitId, routed);
        require(planMapper.updateState(plan.getId(), revision, attemptId,
            JsonUtils.toJson(new ArrayList<>(states.values())), "RUNNING") == 1);
        log.info("[SqlExecution] stage=unit_routed, planId={}, jobId={}, attemptId={}, unitId={}, revision={}, route={}",
            plan.getId(), jobId, attemptId, unitId, revision, route.getType());
        return true;
    }

    /** The routed unit still waiting for its console executor, or null. */
    @Transactional(readOnly = true)
    public SqlUnitResultDTO routedUnit(DmSqlExecutionPlanDO plan) {
        return plan == null ? null : readState(plan).stream()
            .filter(r -> r.getRoute() != null && "RUNNING".equals(r.getStatus())).findFirst().orElse(null);
    }

    /** A routed unit whose executor was never launched goes back to pending (it never touched the database). */
    public DmSqlExecutionPlanDO withdrawRoutedUnit(long planId, String unitId, String planStatus) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getActiveAttemptId() == null);
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO routed = states.get(unitId);
        require(routed != null && routed.getRoute() != null && routed.getRoute().getTaskId() == null
            && "RUNNING".equals(routed.getStatus()));
        states.remove(unitId);
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.adminState(planId, plan.getRevision(), stateJson, planStatus) == 1);
        plan.setStateJson(stateJson);
        plan.setStatus(planStatus);
        return plan;
    }

    /** Records the async task (and gh-ost session) executing a routed unit. */
    public void bindRouteTask(long planId, String unitId, Long taskId, String sessionId) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getActiveAttemptId() == null);
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO routed = states.get(unitId);
        require(routed != null && routed.getRoute() != null && "RUNNING".equals(routed.getStatus()));
        routed.getRoute().setTaskId(taskId);
        routed.getRoute().setSessionId(sessionId);
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.adminState(planId, plan.getRevision(), stateJson, plan.getStatus()) == 1);
        plan.setStateJson(stateJson);
    }

    /**
     * Terminal result of a routed unit. Returns the updated plan, or null when the unit is no longer the
     * running routed unit (a replayed or stale executor callback).
     */
    public DmSqlExecutionPlanDO completeRoutedUnit(long planId, String unitId, Long taskId, String status, String message) {
        require(Set.of("SUCCESS", "FAILED", "UNKNOWN").contains(status));
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        if (plan == null || plan.getActiveAttemptId() != null) {
            return null;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO routed = states.get(unitId);
        if (routed == null || routed.getRoute() == null || !"RUNNING".equals(routed.getStatus())
            || (taskId != null && routed.getRoute().getTaskId() != null && !taskId.equals(routed.getRoute().getTaskId()))) {
            return null;
        }
        routed.setStatus(status);
        routed.setMessage(DbErrorSanitizer.sanitize(message));
        routed.setFinishedAt(System.currentTimeMillis());
        String planStatus = "PENDING";
        if (readPlan(plan).getUnits().stream().allMatch(u -> locked(states.get(u.getUnitId())))) {
            planStatus = "SUCCESS";
        } else if (!"SUCCESS".equals(status)) {
            planStatus = status;
        }
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.adminState(planId, plan.getRevision(), stateJson, planStatus) == 1);
        plan.setStateJson(stateJson);
        plan.setStatus(planStatus);
        log.info("[SqlExecution] stage=routed_unit_finished, planId={}, unitId={}, route={}, taskId={}, status={}",
            planId, unitId, routed.getRoute().getType(), taskId, status);
        return plan;
    }

    public boolean reportUnit(WorkerIdentity worker, SqlUnitResultDTO source) {
        if (source == null || source.getUnitVersion() == null || source.getJobId() == null) {
            return false;
        }
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByAttemptId(source.getAttemptId());
        if (hint == null) {
            return false;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(source.getAttemptId());
        if (!active(plan, attempt, worker, source.getJobId(), source.getUnitVersion())) {
            return false;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO previous = states.get(source.getUnitId());
        if (previous == null || !Objects.equals(previous.getAttemptId(), source.getAttemptId())) {
            return false;
        }
        if (!Set.of("RUNNING", "UNKNOWN").contains(previous.getStatus())) {
            return Objects.equals(previous.getStatus(), source.getStatus());
        }
        if (!Objects.equals(attempt.getCurrentUnitId(), source.getUnitId())
            || !Objects.equals(attempt.getCurrentUnitVersion(), source.getUnitVersion())) {
            return false;
        }
        require(Set.of("SUCCESS", "FAILED", "ROLLED_BACK", "UNKNOWN", "USER_ROLLED_BACK").contains(source.getStatus()));
        SqlExecutionUnit unit = readPlan(plan).getUnits().stream()
            .filter(u -> Objects.equals(u.getUnitId(), source.getUnitId())).findFirst().orElse(null);
        require(unit != null);
        if ("ROLLED_BACK".equals(source.getStatus()) || "USER_ROLLED_BACK".equals(source.getStatus())) {
            require("TRANSACTION".equals(unit.getKind()) && source.isRollbackConfirmed());
        }
        SqlUnitResultDTO result = sanitize(source);
        states.put(result.getUnitId(), result);
        List<SqlUnitResultDTO> results = readResults(attempt.getUnitResultsJson());
        results.removeIf(r -> Objects.equals(r.getUnitId(), result.getUnitId()));
        results.add(result);
        require(attemptMapper.reportUnit(result.getAttemptId(), result.getUnitVersion(), worker.getWorkerSeqNumber(),
            result.getUnitId(), result.getUnitVersion(), JsonUtils.toJson(results)) == 1);
        require(planMapper.updateState(plan.getId(), plan.getRevision(), result.getAttemptId(),
            JsonUtils.toJson(new ArrayList<>(states.values())), "RUNNING") == 1);
        log.info("[SqlExecution] stage=unit_result, planId={}, jobId={}, attemptId={}, unitId={}, revision={}, status={}, worker={}",
            plan.getId(), result.getJobId(), result.getAttemptId(), result.getUnitId(), result.getUnitVersion(),
            result.getStatus(), worker.getWorkerSeqNumber());
        return true;
    }

    /** A release unit denied by the pre-execution rule check is recorded as failed without ever reaching the database. */
    public boolean rejectUnit(WorkerIdentity worker, long jobId, String unitId, int revision, String attemptId, String reason) {
        if (!startUnit(worker, jobId, unitId, revision, attemptId)) {
            return false;
        }
        SqlUnitResultDTO rejected = new SqlUnitResultDTO();
        rejected.setJobId(jobId);
        rejected.setUnitId(unitId);
        rejected.setUnitVersion(revision);
        rejected.setAttemptId(attemptId);
        rejected.setStatus("FAILED");
        rejected.setMessage(reason);
        rejected.setStartedAt(System.currentTimeMillis());
        rejected.setFinishedAt(rejected.getStartedAt());
        require(reportUnit(worker, rejected));
        return true;
    }

    public boolean progressUnit(WorkerIdentity worker, SqlUnitResultDTO source) {
        if (source == null || source.getJobId() == null || source.getUnitVersion() == null
            || !"RUNNING".equals(source.getStatus())) {
            return false;
        }
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByAttemptId(source.getAttemptId());
        if (hint == null) {
            return false;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(source.getAttemptId());
        if (!active(plan, attempt, worker, source.getJobId(), source.getUnitVersion())
            || !Objects.equals(attempt.getCurrentUnitId(), source.getUnitId())
            || !Objects.equals(attempt.getCurrentUnitVersion(), source.getUnitVersion())) {
            return false;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO previous = states.get(source.getUnitId());
        if (previous == null || !"RUNNING".equals(previous.getStatus())) {
            return false;
        }
        source.setSchemaCheckpoints(null);
        SqlUnitResultDTO progress = sanitize(source);
        states.put(progress.getUnitId(), progress);
        List<SqlUnitResultDTO> results = readResults(attempt.getUnitResultsJson());
        results.removeIf(r -> Objects.equals(r.getUnitId(), progress.getUnitId()));
        results.add(progress);
        require(attemptMapper.progressUnit(progress.getAttemptId(), progress.getUnitVersion(), worker.getWorkerSeqNumber(),
            progress.getUnitId(), progress.getUnitVersion(), JsonUtils.toJson(results)) == 1);
        require(planMapper.updateState(plan.getId(), plan.getRevision(), progress.getAttemptId(),
            JsonUtils.toJson(new ArrayList<>(states.values())), "RUNNING") == 1);
        return true;
    }

    public DmSqlExecutionPlanDO finishAttempt(WorkerIdentity worker, long jobId, String attemptId,
                                             String requestedStatus, String message) {
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByAttemptId(attemptId);
        if (hint == null) {
            return null;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(attemptId);
        if (!active(plan, attempt, worker, jobId, hint.getRevision())) {
            return null;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        String finalStatus = requestedStatus;
        // A concurrent duplicate worker may fail during preparation while the original is
        // still executing. Its final callback cannot release the original unit's claim.
        if (attempt.getCurrentUnitId() != null) {
            return null;
        }
        if (states.values().stream().anyMatch(r -> attemptId.equals(r.getAttemptId()) && r.getRoute() != null
            && "RUNNING".equals(r.getStatus()))) {
            // The worker stopped in front of a unit the console executes itself.
            finalStatus = "ROUTED";
        } else if (hasUnknown(new ArrayList<>(states.values()))) {
            finalStatus = "UNKNOWN";
        } else if (readPlan(plan).getUnits().stream().allMatch(u -> locked(states.get(u.getUnitId())))) {
            // A lost acknowledgement cannot erase the durable terminal unit results.
            finalStatus = "SUCCESS";
        } else {
            require(!"SUCCESS".equals(requestedStatus));
            require(Set.of("FAILED", "ROLLED_BACK", "USER_ROLLED_BACK", "UNKNOWN", "CANCELED", "PAUSED").contains(requestedStatus));
            if ("UNKNOWN".equals(requestedStatus)) {
                // No claimed/unknown unit means there is no unresolved database attempt.
                finalStatus = "FAILED";
            }
            // A rule-rejected unit stops the worker like a pause, but the attempt itself has failed.
            if (states.values().stream().anyMatch(r -> attemptId.equals(r.getAttemptId()) && "FAILED".equals(r.getStatus()))) {
                finalStatus = "FAILED";
            }
        }
        require(attemptMapper.finish(attemptId, plan.getRevision(), worker.getWorkerSeqNumber(), finalStatus,
            attempt.getUnitResultsJson(), new Date()) == 1);
        require(planMapper.finishAttempt(plan.getId(), plan.getRevision(), attemptId,
            JsonUtils.toJson(new ArrayList<>(states.values())), finalStatus) == 1);
        plan.setActiveAttemptId(null);
        plan.setStatus(finalStatus);
        plan.setStateJson(JsonUtils.toJson(new ArrayList<>(states.values())));
        log.info("[SqlExecution] stage=attempt_finished, planId={}, jobId={}, attemptId={}, revision={}, requestedStatus={}, status={}",
            plan.getId(), jobId, attemptId, plan.getRevision(), requestedStatus, finalStatus);
        return plan;
    }

    /** An offline heartbeat is evidence of missing results, never proof that SQL stopped. */
    public DmSqlExecutionPlanDO markLostAttempt(long jobId, String reason) {        DmSqlExecutionAttemptDO hint = attemptMapper.queryByJobId(jobId);
        if (hint == null) {
            return null;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(hint.getAttemptId());
        if (plan == null || !Objects.equals(plan.getActiveAttemptId(), attempt.getAttemptId())) {
            return plan;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        if (attempt.getCurrentUnitId() != null) {
            SqlUnitResultDTO unit = states.get(attempt.getCurrentUnitId());
            require(unit != null);
            unit.setStatus("UNKNOWN");
            unit.setMessage(DbErrorSanitizer.sanitize(reason));
        }
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.updateState(plan.getId(), plan.getRevision(), attempt.getAttemptId(), stateJson, "UNKNOWN") == 1);
        plan.setStateJson(stateJson);
        plan.setStatus("UNKNOWN");
        return plan;
    }

    /** Only call after an authoritative worker quiescence/identity check; not an applicant claim. */
    public DmSqlExecutionPlanDO confirmAttemptStopped(long jobId, String attemptId, String operator, String proof) {        DmSqlExecutionAttemptDO hint = attemptMapper.queryByJobId(jobId);
        require(hint != null && Objects.equals(hint.getAttemptId(), attemptId) && StringUtils.isNotBlank(proof));
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(attemptId);
        require(plan != null && Objects.equals(plan.getActiveAttemptId(), attemptId));
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        // A unit routed by this attempt is launched only after the attempt ends, so it never ran.
        states.values().removeIf(r -> attemptId.equals(r.getAttemptId()) && r.getRoute() != null
            && "RUNNING".equals(r.getStatus()));
        List<SqlUnitResultDTO> outcomes = readResults(attempt.getUnitResultsJson());
        if (attempt.getCurrentUnitId() != null) {
            SqlUnitResultDTO unit = states.get(attempt.getCurrentUnitId());
            require(unit != null);
            unit.setStatus("UNKNOWN");
            unit.setMessage(DbErrorSanitizer.sanitize(proof));
            unit.setFinishedAt(System.currentTimeMillis());
            outcomes.removeIf(r -> Objects.equals(r.getUnitId(), unit.getUnitId()));
            outcomes.add(unit);
            DmSqlExecutionVerificationDO audit = new DmSqlExecutionVerificationDO();
            audit.setPlanId(plan.getId());
            audit.setRevision(plan.getRevision());
            audit.setAttemptId(attemptId);
            audit.setUnitId(unit.getUnitId());
            audit.setDecision("EXECUTOR_STOPPED");
            audit.setOperatorUid(operator);
            audit.setReason(proof);
            require(verificationMapper.insert(audit) == 1);
        }
        String status = "FAILED";
        if (hasUnknown(new ArrayList<>(states.values()))) {
            status = "UNKNOWN";
        } else if (readPlan(plan).getUnits().stream().allMatch(u -> locked(states.get(u.getUnitId())))) {
            status = "SUCCESS";
        }
        require(attemptMapper.finish(attemptId, plan.getRevision(), attempt.getWorkerSeqNumber(), status,
            JsonUtils.toJson(outcomes), new Date()) == 1);
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.finishAttempt(plan.getId(), plan.getRevision(), attemptId, stateJson, status) == 1);
        plan.setActiveAttemptId(null);
        plan.setStateJson(stateJson);
        plan.setStatus(status);
        return plan;
    }

    /**
     * A dispatch-time preparation failure belongs to ONE unit, not to the whole attempt: the unit never
     * reached the database, so recording it FAILED both stops the plan at the right statement and lets
     * the applicant see which statement was rejected. Without this the attempt was closed with every
     * unit still PENDING and the detail page named no statement at all.
     * <p>
     * Callable only while the attempt is still unassigned (no worker sequence number): once a worker
     * could have received it, the outcome must stay UNKNOWN until fenced.
     */
    public DmSqlExecutionPlanDO failUndispatchedUnit(long jobId, String unitId, String reason) {
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByJobId(jobId);
        if (hint == null) {
            return null;
        }
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(hint.getAttemptId());
        if (plan == null || !Objects.equals(plan.getActiveAttemptId(), attempt.getAttemptId())
            || attempt.getWorkerSeqNumber() != null) {
            return plan;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO failed = new SqlUnitResultDTO();
        failed.setJobId(jobId);
        failed.setUnitId(unitId);
        failed.setUnitVersion(plan.getRevision());
        failed.setAttemptId(attempt.getAttemptId());
        failed.setStatus("FAILED");
        failed.setMessage(DbErrorSanitizer.sanitize(reason));
        failed.setStartedAt(System.currentTimeMillis());
        failed.setFinishedAt(failed.getStartedAt());
        states.put(unitId, failed);

        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(attemptMapper.finish(attempt.getAttemptId(), plan.getRevision(), null, "FAILED",
            JsonUtils.toJson(List.of(failed)), new Date()) == 1);
        require(planMapper.finishAttempt(plan.getId(), plan.getRevision(), attempt.getAttemptId(), stateJson, "FAILED") == 1);
        plan.setActiveAttemptId(null);
        plan.setStateJson(stateJson);
        plan.setStatus("FAILED");
        log.info("[SqlExecution] stage=unit_preparation_failed, planId={}, jobId={}, attemptId={}, unitId={}",
            plan.getId(), jobId, attempt.getAttemptId(), unitId);
        return plan;
    }

    /** Administrator force-stop: the active attempt ends regardless of the worker; later worker reports are rejected. */
    public void adminStopAttempt(long planId, String uid, String reason) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        if (plan == null || plan.getActiveAttemptId() == null) {
            return;
        }
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryByAttemptId(plan.getActiveAttemptId());
        require(attempt != null);
        confirmAttemptStopped(attempt.getJobId(), attempt.getAttemptId(), uid, reason);
    }

    /**
     * Administrator correction of a stopped production plan. APPLIED marks every unfinished unit
     * SKIPPED_VERIFIED (counted apart from automatic success); FAILED turns UNKNOWN units — or the
     * first unfinished unit when none failed — into FAILED so the statement becomes revisable;
     * RETRY clears UNKNOWN units back to pending. Every changed unit leaves a verification record.
     */
    public DmSqlExecutionPlanDO adminSettle(long planId, String outcome, String reason, String uid) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getActiveAttemptId() == null && StringUtils.isNotBlank(reason));
        require(Set.of("APPLIED", "FAILED", "RETRY").contains(outcome));
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        List<SqlExecutionUnit> unfinished = readPlan(plan).getUnits().stream()
            .filter(u -> !locked(states.get(u.getUnitId()))).collect(Collectors.toList());
        boolean hasFailure = unfinished.stream().anyMatch(u -> states.get(u.getUnitId()) != null
            && Set.of("FAILED", "ROLLED_BACK", "USER_ROLLED_BACK").contains(states.get(u.getUnitId()).getStatus()));
        for (SqlExecutionUnit unit : unfinished) {
            SqlUnitResultDTO current = states.get(unit.getUnitId());
            String target = null;
            if ("APPLIED".equals(outcome)) {
                target = "SKIPPED_VERIFIED";
            } else if (current != null && Set.of("UNKNOWN", "RUNNING").contains(current.getStatus())) {
                // A RUNNING unit here is a routed unit whose executor the caller has already stopped.
                target = "FAILED".equals(outcome) ? "FAILED" : "PENDING";
            } else if ("FAILED".equals(outcome) && !hasFailure) {
                target = "FAILED";
            }
            if (target == null) {
                continue;
            }
            hasFailure = hasFailure || "FAILED".equals(target);
            if ("PENDING".equals(target)) {
                states.remove(unit.getUnitId());
            } else {
                SqlUnitResultDTO result = current == null ? new SqlUnitResultDTO() : copy(current, SqlUnitResultDTO.class);
                result.setUnitId(unit.getUnitId());
                result.setUnitVersion(plan.getRevision());
                result.setStatus(target);
                result.setMessage(DbErrorSanitizer.sanitize(reason));
                states.put(unit.getUnitId(), result);
            }
            DmSqlExecutionVerificationDO audit = new DmSqlExecutionVerificationDO();
            audit.setPlanId(planId);
            audit.setRevision(plan.getRevision());
            audit.setAttemptId(current == null || current.getAttemptId() == null ? "ADMIN" : current.getAttemptId());
            audit.setUnitId(unit.getUnitId());
            audit.setDecision("ADMIN_" + outcome);
            audit.setOperatorUid(uid);
            audit.setReason(reason);
            require(verificationMapper.insert(audit) == 1);
        }
        String status = "PENDING";
        if (readPlan(plan).getUnits().stream().allMatch(u -> locked(states.get(u.getUnitId())))) {
            status = "SUCCESS";
        } else if (hasFailure) {
            status = "FAILED";
        }
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.adminState(planId, plan.getRevision(), stateJson, status) == 1);
        plan.setStateJson(stateJson);
        plan.setStatus(status);
        return plan;
    }

    /**
     * Replaces the unexecuted suffix with the applicant's new units. An empty replacement drops the
     * suffix: the applicant confirmed those statements no longer need to run, so the plan keeps only
     * its locked prefix and, when that prefix is the whole plan, finishes as SUCCESS right away.
     */
    public DmSqlExecutionPlanDO revise(long planId, int expectedRevision, String resumeFromUnitId,
                                      SqlExecutionUnitPlan replacementPlan, String reason, String uid) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getRevision() == expectedRevision && plan.getActiveAttemptId() == null);
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        require(states.values().stream().noneMatch(r -> "RUNNING".equals(r.getStatus())));
        List<SqlExecutionUnit> oldUnits = readPlan(plan).getUnits();
        int boundary = 0;
        while (boundary < oldUnits.size() && locked(states.get(oldUnits.get(boundary).getUnitId()))) {
            boundary++;
        }
        require(boundary < oldUnits.size() && Objects.equals(oldUnits.get(boundary).getUnitId(), resumeFromUnitId));
        SqlExecutionUnitPlan merged = copy(replacementPlan, SqlExecutionUnitPlan.class);
        require(merged != null && Integer.valueOf(2).equals(merged.getModelVersion()) && merged.getUnits() != null);
        assignIdentities(merged.getUnits(), boundary + 1);
        // Statement orders restart at 1 inside assignIdentities; re-base them onto the text that the
        // executed prefix actually left behind, so the rewritten full_sql keeps one continuous
        // numbering even when the prefix is empty.
        int statementOrder = oldUnits.subList(0, boundary).stream()
            .flatMap(u -> u.getStatements().stream()).mapToInt(SqlExecutionStatement::getStatementOrder)
            .max().orElse(0) + 1;
        for (SqlExecutionUnit replacement : merged.getUnits()) {
            for (SqlExecutionStatement statement : replacement.getStatements()) {
                statement.setStatementOrder(statementOrder++);
            }
        }
        if (!merged.getUnits().isEmpty()) {
            merged.getUnits().get(0).setUnitId(resumeFromUnitId);
        }
        List<SqlExecutionUnit> units = new ArrayList<>(oldUnits.subList(0, boundary));
        units.addAll(merged.getUnits());
        merged.setUnits(units);
        List<SqlUnitResultDTO> prefix = oldUnits.subList(0, boundary).stream()
            .map(u -> states.get(u.getUnitId())).collect(Collectors.toList());
        String fullSql = sqlText(units);
        String planJson = JsonUtils.toJson(merged);
        String stateJson = JsonUtils.toJson(prefix);
        String sqlHash = GovSqlHashUtils.hash(fullSql);
        // Deleting every remaining unit leaves nothing to execute: the plan is finished by the
        // revision itself, and the owning group is closed on the same facts.
        boolean finished = units.stream().allMatch(u -> locked(states.get(u.getUnitId())));
        String status = finished ? "SUCCESS" : "PENDING";
        require(planMapper.replaceRevision(planId, expectedRevision, planJson, stateJson, fullSql, sqlHash, status) == 1);
        plan.setRevision(expectedRevision + 1);
        plan.setPlanJson(planJson);
        plan.setStateJson(stateJson);
        plan.setFullSql(fullSql);
        plan.setSqlHash(sqlHash);
        plan.setStatus(status);
        insertRevision(plan, uid, reason);
        return plan;
    }

    /** Production correction changes only failed units; pending and successful units retain their identities and text. */
    public DmSqlExecutionPlanDO reviseFailedUnits(long planId, int expectedRevision,
            Map<String, SqlExecutionUnit> changes, String reason, String uid) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getRevision() == expectedRevision && plan.getActiveAttemptId() == null
            && "PROD".equals(plan.getExecutionScope()) && !changes.isEmpty());
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        require(states.values().stream().noneMatch(r -> "RUNNING".equals(r.getStatus())));
        SqlExecutionUnitPlan definition = readPlan(plan);
        Set<String> remaining = new java.util.HashSet<>(changes.keySet());
        List<SqlExecutionUnit> units = new ArrayList<>();
        int nextStatementOrder = definition.getUnits().stream().flatMap(unit -> unit.getStatements().stream())
            .mapToInt(SqlExecutionStatement::getStatementOrder).max().orElse(0) + 1;
        for (SqlExecutionUnit original : definition.getUnits()) {
            if (!changes.containsKey(original.getUnitId())) {
                units.add(original);
                continue;
            }
            SqlUnitResultDTO result = states.get(original.getUnitId());
            require(result != null && Set.of("FAILED", "ROLLED_BACK", "USER_ROLLED_BACK", "UNKNOWN").contains(result.getStatus()));
            SqlExecutionUnit replacement = changes.get(original.getUnitId());
            if (replacement != null) {
                replacement = copy(replacement, SqlExecutionUnit.class);
                replacement.setUnitId(original.getUnitId());
                replacement.setUnitOrder(original.getUnitOrder());
                for (SqlExecutionStatement statement : replacement.getStatements()) statement.setStatementOrder(nextStatementOrder++);
                units.add(replacement);
            }
            states.remove(original.getUnitId());
            remaining.remove(original.getUnitId());
        }
        require(remaining.isEmpty() && !hasUnknown(new ArrayList<>(states.values())));
        definition.setUnits(units);
        String sql = sqlText(units);
        String planJson = JsonUtils.toJson(definition);
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        String hash = GovSqlHashUtils.hash(sql);
        require(planMapper.replaceRevision(planId, expectedRevision, planJson, stateJson, sql, hash, "PENDING") == 1);
        plan.setRevision(expectedRevision + 1); plan.setPlanJson(planJson); plan.setStateJson(stateJson);
        plan.setFullSql(sql); plan.setSqlHash(hash); plan.setStatus("PENDING");
        insertRevision(plan, uid, reason);
        return plan;
    }

    /** Only an unassigned attempt can be paused locally; assigned workers must acknowledge their boundary. */
    public void pauseUndispatched(long jobId) {
        DmSqlExecutionAttemptDO hint = attemptMapper.queryByJobId(jobId);
        if (hint == null) return;
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(hint.getPlanId());
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryForUpdate(hint.getAttemptId());
        require(plan != null && Objects.equals(plan.getActiveAttemptId(), attempt.getAttemptId())
            && attempt.getWorkerSeqNumber() == null && attempt.getCurrentUnitId() == null);
        require(attemptMapper.finish(attempt.getAttemptId(), plan.getRevision(), null, "PAUSED", attempt.getUnitResultsJson(), new Date()) == 1);
        require(planMapper.finishAttempt(plan.getId(), plan.getRevision(), attempt.getAttemptId(), plan.getStateJson(), "PAUSED") == 1);
    }

    /**
     * Applicant confirms a unit whose outcome the executor could not report (UNKNOWN) or reported as
     * failed although the statement may have taken effect (FAILED). APPLIED locks the unit as
     * SKIPPED_VERIFIED, which can turn a fully locked plan into SUCCESS and finish its job.
     */
    public DmSqlExecutionPlanDO verify(long planId, int expectedRevision, String unitId,
                                      String decision, String reason, String uid) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getRevision() == expectedRevision && plan.getActiveAttemptId() == null
            && Set.of("UNKNOWN", "FAILED").contains(plan.getStatus()) && StringUtils.isNotBlank(reason));
        require(Set.of("APPLIED", "NOT_APPLIED", "PARTIAL").contains(decision));
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        SqlUnitResultDTO original = states.get(unitId);
        require(original != null && ("UNKNOWN".equals(original.getStatus()) || "FAILED".equals(original.getStatus())));
        DmSqlExecutionVerificationDO audit = new DmSqlExecutionVerificationDO();
        audit.setPlanId(planId);
        audit.setRevision(expectedRevision);
        audit.setAttemptId(original.getAttemptId());
        audit.setUnitId(unitId);
        audit.setDecision(decision);
        audit.setOperatorUid(uid);
        audit.setReason(reason);
        require(verificationMapper.insert(audit) == 1);
        if (!"PARTIAL".equals(decision)) {
            SqlUnitResultDTO verified = copy(original, SqlUnitResultDTO.class);
            if ("APPLIED".equals(decision)) {
                verified.setStatus("SKIPPED_VERIFIED");
            } else {
                verified.setStatus("FAILED");
            }
            states.put(unitId, verified);
        }
        String status = "FAILED";
        if (hasUnknown(new ArrayList<>(states.values()))) {
            status = "UNKNOWN";
        } else if (readPlan(plan).getUnits().stream().allMatch(u -> locked(states.get(u.getUnitId())))) {
            status = "SUCCESS";
        }
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.verifyState(planId, expectedRevision, stateJson, status) == 1);
        plan.setStateJson(stateJson);
        plan.setStatus(status);
        return plan;
    }

    @Transactional(readOnly = true)
    public SqlExecutionViewVO view(long planId) {
        DmSqlExecutionPlanDO plan = planMapper.selectById(planId);
        require(plan != null);
        return view(plan);
    }

    /** Units of a release statement that has not been dispatched yet; nothing is persisted. */
    @Transactional(readOnly = true)
    public SqlExecutionViewVO preview(String scope, String fullSql, SqlExecutionUnitPlan sourcePlan) {
        SqlExecutionUnitPlan definition = copy(sourcePlan, SqlExecutionUnitPlan.class);
        assignIdentities(definition.getUnits(), 1);
        DmSqlExecutionPlanDO plan = new DmSqlExecutionPlanDO();
        plan.setExecutionScope(scope);
        plan.setRevision(1);
        plan.setPlanJson(JsonUtils.toJson(definition));
        plan.setStateJson("[]");
        plan.setStatus("PENDING");
        plan.setFullSql(fullSql);
        SqlExecutionViewVO view = view(plan);
        view.getUnits().forEach(row -> row.setEditable(false));
        return view;
    }

    public SqlExecutionUnit unitOf(DmSqlExecutionPlanDO plan, String unitId) {
        return readPlan(plan).getUnits().stream().filter(u -> Objects.equals(u.getUnitId(), unitId)).findFirst().orElse(null);
    }

    public String failureMessage(DmSqlExecutionPlanDO plan) {
        return readState(plan).stream().filter(r -> "FAILED".equals(r.getStatus()))
            .map(SqlUnitResultDTO::getMessage).findFirst().orElse(null);
    }

    @Transactional(readOnly = true)
    public SqlExecutionViewVO view(DmSqlExecutionPlanDO plan) {
        return view(plan, true);
    }

    /**
     * Detail-page variant. {@code includeSql=false} omits the derived SQL aggregates
     * ({@code fullSql}/{@code lockedSql}/{@code editableSql}) — polling only needs status and
     * progress — while each unit's statement SQL stays available to the unit table renderer.
     */
    @Transactional(readOnly = true)
    public SqlExecutionViewVO view(DmSqlExecutionPlanDO plan, boolean includeSql) {
        SqlExecutionViewVO view = new SqlExecutionViewVO();
        view.setPlanId(plan.getId());
        view.setRevision(plan.getRevision());
        view.setExecutionScope(plan.getExecutionScope());
        view.setStatus(plan.getStatus());
        if (includeSql) {
            view.setFullSql(plan.getFullSql());
        }
        // Both a lost outcome and a reported failure may need the applicant's manual confirmation.
        view.setVerificationAllowed(Set.of("UNKNOWN", "FAILED").contains(plan.getStatus()));
        view.setActiveAttemptId(plan.getActiveAttemptId());
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        List<SqlExecutionUnit> units = readPlan(plan).getUnits();
        List<SqlExecutionUnitViewVO> rows = new ArrayList<>();
        boolean canEdit = plan.getActiveAttemptId() == null;
        boolean suffix = false;
        List<SqlExecutionUnit> lockedUnits = new ArrayList<>();
        List<SqlExecutionUnit> editableUnits = new ArrayList<>();
        int successful = 0;
        int verified = 0;
        for (SqlExecutionUnit unit : units) {
            SqlUnitResultDTO result = states.get(unit.getUnitId());
            String state = status(result);
            if ("SUCCESS".equals(state)) {
                successful++;
            } else if ("SKIPPED_VERIFIED".equals(state)) {
                verified++;
            }
            if (!locked(result)) {
                suffix = true;
            }
            if (suffix) {
                editableUnits.add(unit);
                if (view.getResumeFromUnitId() == null) {
                    view.setResumeFromUnitId(unit.getUnitId());
                }
            } else {
                lockedUnits.add(unit);
            }
            SqlExecutionUnitViewVO row = new SqlExecutionUnitViewVO();
            row.setUnit(unit);
            row.setStatus(state);
            row.setResult(result);
            row.setEditable(suffix && canEdit && !"RUNNING".equals(state));
            row.setRouteProgress(routeProgress(result));
            rows.add(row);
        }
        view.setUnits(rows);
        view.setSuccessfulUnits(successful);
        view.setVerifiedUnits(verified);
        view.setTotalUnits(units.size());
        view.setExecutionUnitProgress(successful + "/" + units.size());
        if (includeSql) {
            view.setLockedSql(sqlText(lockedUnits));
            view.setEditableSql(sqlText(editableUnits));
        }
        if (plan.getId() == null) {
            view.setAttempts(List.of());
            view.setVerifications(List.of());
            view.setRevisions(List.of());
            return view;
        }
        List<DmSqlExecutionAttemptDO> attempts = attemptMapper.queryByPlanId(plan.getId());
        for (DmSqlExecutionAttemptDO attempt : attempts) {
            attempt.setUnitResultsJson(JsonUtils.toJson(readResults(attempt.getUnitResultsJson()).stream()
                .map(this::sanitize).collect(Collectors.toList())));
        }
        view.setAttempts(attempts);
        view.setVerifications(verificationMapper.queryByPlanId(plan.getId()));
        view.setRevisions(revisionMapper.queryByPlanId(plan.getId()));
        return view;
    }

    /**
     * The routed executor (gh-ost / DML batch) persists its own progress on the async task row; the plan
     * only knows the unit is RUNNING. Read it here so every surface of {@link #view} — ticket, release,
     * anonymous link — shows the same live percentage instead of a frozen "running" chip.
     */
    private SqlUnitRouteProgressVO routeProgress(SqlUnitResultDTO result) {
        if (result == null || result.getRoute() == null || result.getRoute().getTaskId() == null) {
            return null;
        }
        DmExecAsyncTaskDO task = asyncTaskMapper.queryById(result.getRoute().getTaskId());
        if (task == null) {
            return null;
        }
        SqlUnitRouteProgressVO progress = new SqlUnitRouteProgressVO();
        progress.setStatus(task.getStatus() == null ? null : task.getStatus().name());
        if (task.getProcessType() == AsyncTaskProcessType.PROGRESS && StringUtils.isNotBlank(task.getProcessValue())) {
            try {
                progress.setPercent(Integer.valueOf(task.getProcessValue().trim()));
            } catch (NumberFormatException ignored) {
                // a malformed value only costs the bar; the unit status stays the source of truth
            }
        }
        return progress;
    }

    @Transactional(readOnly = true)
    public DmSqlExecutionPlanDO getPlan(long planId) {
        return planMapper.selectById(planId);
    }

    @Transactional(readOnly = true)
    public DmSqlExecutionPlanDO getPlanByScopeKey(String scopeKey) {
        return planMapper.queryByScopeKey(scopeKey);
    }

    @Transactional(readOnly = true)
    public DmSqlExecutionAttemptDO getAttemptForJob(long jobId) {
        return attemptMapper.queryByJobId(jobId);
    }

    @Transactional(readOnly = true)
    public DmSqlExecutionPlanDO getPlanForJob(long jobId) {
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryByJobId(jobId);
        if (attempt == null) {
            return null;
        }
        return planMapper.selectById(attempt.getPlanId());
    }

    @Transactional(readOnly = true)
    public DmSqlExecutionPlanDO findRevisionPlanForGroup(long groupId) {
        List<DmSqlExecutionPlanDO> plans = planMapper.queryBySourceGroupId(groupId);
        DmSqlExecutionPlanDO latestPre = plans.stream().filter(p -> "PRE".equals(p.getExecutionScope()))
            .max(java.util.Comparator.comparing(DmSqlExecutionPlanDO::getId)).orElse(null);
        // PROD-only tickets retain an initial PRE placeholder that has never been executed.
        boolean unusedInitialPre = latestPre != null && "PENDING".equals(latestPre.getStatus())
            && !StringUtils.contains(latestPre.getScopeKey(), ":PRODREV:")
            && latestPre.getActiveAttemptId() == null
            && attemptMapper.queryByPlanId(latestPre.getId()).isEmpty();
        if (latestPre != null && !"SUCCESS".equals(latestPre.getStatus()) && !unusedInitialPre) {
            return latestPre;
        }
        List<DmSqlExecutionPlanDO> production = plans.stream()
            .filter(p -> "PROD".equals(p.getExecutionScope()) && !"SUCCESS".equals(p.getStatus()))
            .collect(Collectors.toList());
        require(production.size() <= 1);
        if (!production.isEmpty()) {
            return production.get(0);
        }
        if (unusedInitialPre) {
            return plans.stream().filter(p -> "PROD".equals(p.getExecutionScope()))
                .max(java.util.Comparator.comparing(DmSqlExecutionPlanDO::getId)).orElse(latestPre);
        }
        return latestPre;
    }

    /**
     * Statement count of the locked prefix (SUCCESS / SKIPPED_VERIFIED units from the start).
     * A segmented group's revision only re-runs the suffix, so the new segment plan is built from
     * the replacement text and shifted by this count into the full-script exec_order domain.
     */
    @Transactional(readOnly = true)
    public int lockedStatementCount(DmSqlExecutionPlanDO plan) {
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        int count = 0;
        for (SqlExecutionUnit unit : readPlan(plan).getUnits()) {
            if (!locked(states.get(unit.getUnitId()))) {
                break;
            }
            count += unit.getStatements().size();
        }
        return count;
    }

    /**
     * Read-model seed for a segmented group's DML_BATCH failure. Such a group normally has no
     * execution plan (the segment chain executes it), which left the failure with no revision
     * boundary at all. The seed writes exactly the facts the segment runtime already knows:
     * units covering statements of already-SUCCESS segments are locked SUCCESS, the unit holding
     * the failed statement is FAILED. Every later statement stays PENDING, so
     * {@link #view} exposes the failed unit as {@code resumeFromUnitId} and
     * {@link #revise} can replace the suffix.
     *
     * @param executedOrders statement exec_order positions covered by SUCCESS segments
     * @param failedOrder    the failed batch statement's exec_order position
     */
    public void seedSegmentedBatchFailure(long planId, Set<Integer> executedOrders, int failedOrder, String message) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        require(plan != null && plan.getActiveAttemptId() == null && !"SUCCESS".equals(plan.getStatus()));
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        require(states.isEmpty()); // first failure only — a replay must not overwrite the boundary
        List<SqlExecutionUnit> units = readPlan(plan).getUnits();
        List<Integer> orders = units.stream()
            .flatMap(u -> u.getStatements().stream())
            .map(SqlExecutionStatement::getStatementOrder)
            .sorted()
            .collect(Collectors.toList());
        int failedIndex = orders.indexOf(failedOrder);
        require(failedIndex >= 0);
        // the runtime must describe a clean prefix: everything before the failed statement ran,
        // nothing after it did. A mismatch means the segment trail and the plan disagree — refuse
        // to invent a revision boundary from it.
        for (int i = 0; i < orders.size(); i++) {
            boolean executed = executedOrders.contains(orders.get(i));
            require(i < failedIndex ? executed : !executed);
        }
        long now = System.currentTimeMillis();
        for (SqlExecutionUnit unit : units) {
            boolean prefix = unit.getStatements().stream()
                .allMatch(s -> executedOrders.contains(s.getStatementOrder()));
            boolean failed = unit.getStatements().stream()
                .anyMatch(s -> s.getStatementOrder() == failedOrder);
            if (!prefix && !failed) {
                continue;
            }
            SqlUnitResultDTO result = new SqlUnitResultDTO();
            result.setUnitId(unit.getUnitId());
            result.setUnitVersion(plan.getRevision());
            result.setStatus(prefix ? "SUCCESS" : "FAILED");
            result.setStartedAt(now);
            result.setFinishedAt(now);
            if (!prefix) {
                // the failed statement's unit is the batch statement; a unit spanning it and
                // later statements cannot exist (routed statements are single-statement units).
                require(unit.getStatements().size() == 1);
                result.setMessage(DbErrorSanitizer.sanitize(message));
            }
            states.put(unit.getUnitId(), result);
        }
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.seedState(planId, plan.getRevision(), stateJson, "FAILED") == 1);
        plan.setStateJson(stateJson);
        plan.setStatus("FAILED");
    }

    /**
     * Advances a seeded boundary after successful segment progress: units whose statements are
     * all covered by SUCCESS segments become SUCCESS; {@code finished} closes the whole plan
     * (the group's segment chain completed). Without this a retried batch that later succeeded
     * would leave a stale FAILED plan behind the group's SUCCESS status.
     */
    public void advanceSegmentedExecution(long planId, Set<Integer> executedOrders, boolean finished) {
        DmSqlExecutionPlanDO plan = planMapper.queryForUpdate(planId);
        if (plan == null || "SUCCESS".equals(plan.getStatus())) {
            return;
        }
        Map<String, SqlUnitResultDTO> states = resultMap(plan);
        if (states.isEmpty()) {
            return; // never seeded — nothing to advance
        }
        long now = System.currentTimeMillis();
        boolean anyFailed = false;
        for (SqlExecutionUnit unit : readPlan(plan).getUnits()) {
            SqlUnitResultDTO existing = states.get(unit.getUnitId());
            boolean done = finished || unit.getStatements().stream()
                .allMatch(s -> executedOrders.contains(s.getStatementOrder()));
            if (done && (existing == null || !"SUCCESS".equals(existing.getStatus()))) {
                SqlUnitResultDTO result = new SqlUnitResultDTO();
                result.setUnitId(unit.getUnitId());
                result.setUnitVersion(plan.getRevision());
                result.setStatus("SUCCESS");
                result.setStartedAt(now);
                result.setFinishedAt(now);
                states.put(unit.getUnitId(), result);
                existing = result;
            }
            if (existing != null && "FAILED".equals(existing.getStatus())) {
                anyFailed = true;
            }
        }
        boolean allSuccess = readPlan(plan).getUnits().stream()
            .allMatch(u -> locked(states.get(u.getUnitId())));
        String status = allSuccess ? "SUCCESS" : (anyFailed ? "FAILED" : "PENDING");
        String stateJson = JsonUtils.toJson(new ArrayList<>(states.values()));
        require(planMapper.seedState(planId, plan.getRevision(), stateJson, status) == 1);
        plan.setStateJson(stateJson);
        plan.setStatus(status);
    }

    public DmSqlExecutionPlanDO forkPreValidation(DmSqlExecutionPlanDO production,
                                                 DmSqlExecutionPlanDO previousPre,
                                                 String operator, String reason) {
        DmSqlExecutionPlanDO prod = planMapper.queryForUpdate(production.getId());
        DmSqlExecutionPlanDO pre = planMapper.queryForUpdate(previousPre.getId());
        require(prod != null && pre != null && "PROD".equals(prod.getExecutionScope())
            && "PRE".equals(pre.getExecutionScope()) && Objects.equals(prod.getSourceGroupId(), pre.getSourceGroupId())
            && prod.getActiveAttemptId() == null && pre.getActiveAttemptId() == null && "SUCCESS".equals(pre.getStatus()));
        String scopeKey = "PRE:" + prod.getSourceGroupId() + ":PRODREV:" + prod.getRevision();
        DmSqlExecutionPlanDO existing = planMapper.queryByScopeKey(scopeKey);
        if (existing != null) {
            require(Objects.equals(existing.getFullSql(), prod.getFullSql()));
            return existing;
        }
        SqlExecutionUnitPlan definition = copy(readPlan(prod), SqlExecutionUnitPlan.class);
        List<SqlExecutionUnit> oldUnits = readPlan(pre).getUnits();
        Map<String, SqlUnitResultDTO> oldStates = resultMap(pre);
        Map<String, SqlUnitResultDTO> prodStates = resultMap(prod);
        List<SqlUnitResultDTO> retained = new ArrayList<>();
        int lockedPrefix = 0;
        for (SqlExecutionUnit unit : definition.getUnits()) {
            if (!locked(prodStates.get(unit.getUnitId()))) {
                break;
            }
            require(lockedPrefix < oldUnits.size());
            SqlExecutionUnit oldUnit = oldUnits.get(lockedPrefix);
            require(sameUnitText(oldUnit, unit) && locked(oldStates.get(oldUnit.getUnitId())));
            SqlUnitResultDTO priorResult = copy(oldStates.get(oldUnit.getUnitId()), SqlUnitResultDTO.class);
            priorResult.setUnitId(unit.getUnitId());
            retained.add(priorResult);
            lockedPrefix++;
        }
        DmSqlExecutionPlanDO fork = new DmSqlExecutionPlanDO();
        fork.setScopeKey(scopeKey);
        fork.setExecutionScope("PRE");
        fork.setSourceGroupId(prod.getSourceGroupId());
        fork.setDsId(pre.getDsId());
        fork.setDbName(pre.getDbName());
        fork.setRevision(1);
        fork.setPlanJson(JsonUtils.toJson(definition));
        fork.setStateJson(JsonUtils.toJson(retained));
        fork.setStatus("PENDING");
        fork.setSqlHash(prod.getSqlHash());
        fork.setFullSql(prod.getFullSql());
        require(planMapper.insert(fork) == 1);
        insertRevision(fork, operator, reason);
        return fork;
    }

    public void syncPendingProduction(DmSqlExecutionPlanDO preRevised, String operator, String reason) {
        DmSqlExecutionPlanDO pre = planMapper.queryForUpdate(preRevised.getId());
        require(pre != null && "PRE".equals(pre.getExecutionScope()));
        List<SqlExecutionUnit> freshUnits = readPlan(pre).getUnits();
        for (DmSqlExecutionPlanDO hint : planMapper.queryBySourceGroupId(pre.getSourceGroupId())) {
            if (!"PROD".equals(hint.getExecutionScope()) || Objects.equals(hint.getFullSql(), pre.getFullSql())) {
                continue;
            }
            DmSqlExecutionPlanDO prod = planMapper.queryForUpdate(hint.getId());
            require(prod != null && "PENDING".equals(prod.getStatus()) && prod.getActiveAttemptId() == null);
            Map<String, SqlUnitResultDTO> prodStates = resultMap(prod);
            List<SqlExecutionUnit> prodUnits = readPlan(prod).getUnits();
            int boundary = 0;
            while (boundary < prodUnits.size() && locked(prodStates.get(prodUnits.get(boundary).getUnitId()))) {
                require(boundary < freshUnits.size() && sameUnitText(prodUnits.get(boundary), freshUnits.get(boundary)));
                boundary++;
            }
            // A PRE revision may now drop its whole unexecuted suffix (the applicant confirmed those
            // statements need not run). The production copy then keeps only its locked prefix, which
            // finishes the plan exactly like an emptied suffix on any other scope.
            require(boundary < prodUnits.size());
            SqlExecutionUnitPlan replacement = new SqlExecutionUnitPlan();
            replacement.setUnits(new ArrayList<>(freshUnits.subList(boundary, freshUnits.size())));
            revise(prod.getId(), prod.getRevision(), prodUnits.get(boundary).getUnitId(), replacement, reason, operator);
        }
    }

    private boolean sameUnitText(SqlExecutionUnit left, SqlExecutionUnit right) {
        if (!Objects.equals(left.getKind(), right.getKind()) || left.getStatements().size() != right.getStatements().size()) {
            return false;
        }
        for (int i = 0; i < left.getStatements().size(); i++) {
            if (!Objects.equals(left.getStatements().get(i).getSql(), right.getStatements().get(i).getSql())
                || !Objects.equals(left.getStatements().get(i).getControl(), right.getStatements().get(i).getControl())) {
                return false;
            }
        }
        return true;
    }

    private boolean active(DmSqlExecutionPlanDO plan, DmSqlExecutionAttemptDO attempt, WorkerIdentity worker,
                           long jobId, int revision) {
        return plan != null && attempt != null && worker != null && StringUtils.isNotBlank(worker.getWorkerSeqNumber())
            && Objects.equals(plan.getRevision(), revision)
            && Objects.equals(attempt.getRevision(), revision)
            && Objects.equals(attempt.getJobId(), jobId)
            && Objects.equals(plan.getActiveAttemptId(), attempt.getAttemptId())
            && Set.of("WAIT_EXEC", "RUNNING").contains(attempt.getStatus())
            && (attempt.getWorkerSeqNumber() == null
                || Objects.equals(attempt.getWorkerSeqNumber(), worker.getWorkerSeqNumber()));
    }

    private void insertRevision(DmSqlExecutionPlanDO plan, String uid, String reason) {
        DmSqlExecutionRevisionDO revision = new DmSqlExecutionRevisionDO();
        revision.setPlanId(plan.getId());
        revision.setRevision(plan.getRevision());
        revision.setPlanJson(plan.getPlanJson());
        revision.setFullSql(plan.getFullSql());
        revision.setSqlHash(plan.getSqlHash());
        revision.setOperatorUid(uid);
        revision.setReason(reason);
        require(revisionMapper.insert(revision) == 1);
    }

    private void assignIdentities(List<SqlExecutionUnit> units, int startOrder) {
        int order = startOrder;
        int statementOrder = 1;
        for (SqlExecutionUnit unit : units) {
            require(unit.getStatements() != null && !unit.getStatements().isEmpty());
            unit.setUnitId(UUID.randomUUID().toString());
            unit.setUnitOrder(order++);
            for (SqlExecutionStatement statement : unit.getStatements()) {
                statement.setStatementOrder(statementOrder++);
            }
        }
    }

    private SqlExecutionUnitPlan readPlan(DmSqlExecutionPlanDO plan) {
        return JsonUtils.toObj(plan.getPlanJson(), SqlExecutionUnitPlan.class);
    }

    private List<SqlUnitResultDTO> readState(DmSqlExecutionPlanDO plan) {
        return readResults(plan.getStateJson());
    }

    private List<SqlUnitResultDTO> readResults(String json) {
        if (StringUtils.isBlank(json)) {
            return new ArrayList<>();
        }
        return new ArrayList<>(java.util.Arrays.asList(JsonUtils.toObj(json, SqlUnitResultDTO[].class)));
    }

    private Map<String, SqlUnitResultDTO> resultMap(DmSqlExecutionPlanDO plan) {
        Map<String, SqlUnitResultDTO> map = new java.util.LinkedHashMap<>();
        for (SqlUnitResultDTO result : readState(plan)) {
            map.put(result.getUnitId(), result);
        }
        return map;
    }

    private boolean hasUnknown(List<SqlUnitResultDTO> results) {
        return results.stream().anyMatch(r -> "UNKNOWN".equals(r.getStatus()));
    }

    private boolean locked(SqlUnitResultDTO result) {
        return result != null && Set.of("SUCCESS", "SKIPPED_VERIFIED").contains(result.getStatus());
    }

    private String status(SqlUnitResultDTO result) {
        if (result == null) {
            return "PENDING";
        }
        return result.getStatus();
    }

    private SqlUnitResultDTO sanitize(SqlUnitResultDTO source) {
        SqlUnitResultDTO result = copy(source, SqlUnitResultDTO.class);
        result.setMessage(DbErrorSanitizer.sanitize(result.getMessage()));
        if (result.getStatements() != null) {
            result.getStatements().forEach(statement -> statement.setMessage(DbErrorSanitizer.sanitize(statement.getMessage())));
        }
        return result;
    }

    private <T> T copy(T value, Class<T> type) {
        return JsonUtils.toObj(JsonUtils.toJson(value), type);
    }

    private String sqlText(List<SqlExecutionUnit> units) {
        return units.stream().flatMap(u -> u.getStatements().stream())
            .map(SqlExecutionStatement::getSql).map(String::strip)
            // Place a missing delimiter on its own line so a trailing -- comment
            // cannot swallow it. Parser-provided delimiters must not be duplicated.
            .map(sql -> sql.endsWith(";") ? sql : sql + "\n;")
            .collect(Collectors.joining("\n"));
    }

    private void require(boolean condition) {
        if (!condition) {
            throw new ErrorMessageException(DmI18nUtils.getMessage("GOV_EXECUTION_STATE_INVALID"));
        }
    }
}
