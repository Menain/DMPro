package com.clougence.clouddm.worker.component.autoexec;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.console.autoexec.SqlUnitResultRService;
import com.clougence.clouddm.api.sidecar.autoexec.*;
import com.clougence.clouddm.api.sidecar.session.execute.AsyncWaitResult;
import com.clougence.clouddm.sdk.execute.resultset.echo.Result;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultCount;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultMessage;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetMeta;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetRow;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetValue;
import com.clougence.clouddm.sdk.execute.session.MessageLevel;
import com.clougence.clouddm.worker.component.session.SessionAgent;
import com.clougence.utils.ThreadUtils;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/** One connection and one authoritative start grant per execution unit. */
@Slf4j
@Service
@Scope("prototype")
public class SqlUnitJob {
    @Resource
    private SqlUnitResultRService resultService;
    private final AtomicBoolean pauseRequested = new AtomicBoolean();
    private volatile SessionAgent session;

    public void execute(SqlUnitJobDTO job, SessionAgent session, WorkerIdentity identity) {
        this.session = session;
        String finalStatus = "SUCCESS";
        String finalMessage = null;
        log.info("[SqlExecution] stage=worker_started, jobId={}, attemptId={}, worker={}",
            job.getJobId(), job.getAttemptId(), identity.getWorkerSeqNumber());
        try {
            if (!Integer.valueOf(2).equals(job.getModelVersion()) || job.getUnits() == null || job.getUnits().isEmpty()) {
                throw new IllegalArgumentException("Unsupported or empty execution unit plan.");
            }
            // The session is newly created and has not executed applicant SQL yet.
            session.setAutoCommit(true);
            for (SqlUnitTaskDTO task : job.getUnits()) {
                if (this.pauseRequested.get()) {
                    finalStatus = job.isReleaseJob() ? "PAUSED" : "CANCELED";
                    break;
                }
                if (!this.resultService.startUnit(identity, job.getJobId(), task.getUnitId(), task.getUnitVersion(), task.getAttemptId())) {
                    log.warn("[SqlExecution] stage=unit_start_denied, jobId={}, attemptId={}, unitId={}",
                        job.getJobId(), job.getAttemptId(), task.getUnitId());
                    if (job.isReleaseJob()) {
                        this.resultService.finishUnitJob(identity, job.getJobId(), job.getAttemptId(), "PAUSED", null);
                    }
                    return;
                }
                SqlUnitResultDTO result = this.executeUnit(job, task, identity);
                if (!this.resultService.finishUnit(identity, result)) {
                    log.warn("[SqlExecution] stage=unit_result_not_acknowledged, jobId={}, attemptId={}, unitId={}, status={}",
                        job.getJobId(), job.getAttemptId(), task.getUnitId(), result.getStatus());
                    return;
                }
                if (!"SUCCESS".equals(result.getStatus())) {
                    log.warn("[SqlExecution] stage=worker_unit_failed, jobId={}, attemptId={}, unitId={}, status={}, error={}",
                        job.getJobId(), job.getAttemptId(), task.getUnitId(), result.getStatus(), result.getMessage());
                    finalStatus = result.getStatus();
                    finalMessage = result.getMessage();
                    break;
                }
            }
            this.resultService.finishUnitJob(identity, job.getJobId(), job.getAttemptId(), finalStatus, finalMessage);
        } catch (Throwable e) {
            // A missing result acknowledgement must never allow the following unit to execute.
            log.error("Execution unit job stopped, jobId: " + job.getJobId(), e);
            try {
                this.resultService.finishUnitJob(identity, job.getJobId(), job.getAttemptId(), "UNKNOWN", e.getMessage());
            } catch (Exception reportFailure) {
                log.error("Unable to report execution unit outcome, jobId: " + job.getJobId(), reportFailure);
            }
        } finally {
            log.info("[SqlExecution] stage=worker_stopped, jobId={}, attemptId={}, worker={}",
                job.getJobId(), job.getAttemptId(), identity.getWorkerSeqNumber());
            // No setAutoCommit(true) here: that could commit an uncertain transaction.
            try {
                session.close();
            } catch (Exception e) {
                log.error("Unable to close execution unit session, jobId: " + job.getJobId(), e);
            }
        }
    }

    private SqlUnitResultDTO executeUnit(SqlUnitJobDTO job, SqlUnitTaskDTO task, WorkerIdentity identity) {
        SqlUnitResultDTO result = new SqlUnitResultDTO();
        result.setJobId(job.getJobId());
        result.setUnitId(task.getUnitId());
        result.setAttemptId(task.getAttemptId());
        result.setUnitVersion(task.getUnitVersion());
        result.setStartedAt(System.currentTimeMillis());
        result.setStartedAtMicros(epochMicros());
        List<SqlUnitStatementResultDTO> statements = new ArrayList<>();
        for (SqlUnitStatementDTO source : task.getStatements()) {
            SqlUnitStatementResultDTO row = new SqlUnitStatementResultDTO();
            row.setStatementOrder(source.getStatementOrder());
            row.setStatus("PENDING");
            statements.add(row);
        }
        result.setStatements(statements);
        result.setStatus("RUNNING");
        boolean transaction = "TRANSACTION".equals(task.getKind());
        boolean started = false;
        boolean commitAttempted = false;
        boolean rollbackAttempted = false;
        boolean rollbackReliable = false;
        boolean persistenceUncertain = false;
        SqlUnitStatementResultDTO current = null;
        try {
            if (transaction) {
                rollbackReliable = this.checkTransactionalTables(task.getTransactionalTables(), true);
            }
            for (int index = 0; index < task.getStatements().size(); index++) {
                SqlUnitStatementDTO statement = task.getStatements().get(index);
                current = statements.get(index);
                if (this.pauseRequested.get() && !job.isReleaseJob()) {
                    throw new IllegalStateException("Execution was paused; verify database state before retrying.");
                }
                current.setStartedAt(System.currentTimeMillis());
                current.setStartedAtMicros(epochMicros());
                current.setStatus("RUNNING");
                if ("COMMIT".equals(statement.getControl())) {
                    commitAttempted = true;
                    this.session.commit();
                    current.setStatus("SUCCESS");
                    current.setFinishedAt(System.currentTimeMillis());
                    current.setFinishedAtMicros(epochMicros());
                    for (SqlUnitStatementResultDTO row : statements) {
                        if ("WAIT_COMMIT".equals(row.getStatus())) {
                            row.setStatus("SUCCESS");
                        }
                    }
                    result.setStatus("SUCCESS");
                    return result;
                }
                if ("ROLLBACK".equals(statement.getControl())) {
                    rollbackAttempted = true;
                    this.session.rollback();
                    result.setRollbackConfirmed(true);
                    current.setStatus("SUCCESS");
                    current.setFinishedAt(System.currentTimeMillis());
                    current.setFinishedAtMicros(epochMicros());
                    this.markRolledBack(statements);
                    if (rollbackReliable) {
                        result.setStatus("USER_ROLLED_BACK");
                        result.setMessage("Applicant explicitly rolled back the transaction; no committed verification result.");
                    } else {
                        result.setStatus("UNKNOWN");
                        result.setMessage("Rollback completed, but trigger side effects require database verification.");
                    }
                    return result;
                }
                if ("BEGIN".equals(statement.getControl())) {
                    this.session.beginExplicitTransaction();
                    started = true;
                }
                this.executeStatement(task, statement, current, job.isReleaseJob());
                if (transaction) {
                    current.setStatus("WAIT_COMMIT");
                } else {
                    current.setStatus("SUCCESS");
                }
                try {
                    if (!this.resultService.progressUnit(identity, result)) {
                        throw new IllegalStateException("Execution unit progress acknowledgement was rejected.");
                    }
                } catch (Throwable reportFailure) {
                    persistenceUncertain = true;
                    throw reportFailure;
                }
            }
            if (transaction) {
                throw new IllegalStateException("Transaction unit has no terminal boundary.");
            }
            result.setStatus("SUCCESS");
        } catch (Throwable e) {
            int failedStatementOrder = current == null ? -1 : current.getStatementOrder();
            String failedSql = current == null ? null : task.getStatements().stream()
                .filter(statement -> statement.getStatementOrder() == failedStatementOrder)
                .map(statement -> statement.getRequest() == null ? null : statement.getRequest().getQueryBody())
                .findFirst().orElse(null);
            log.error("[SqlExecution] stage=statement_failed, jobId={}, attemptId={}, unitId={}, statementOrder={}, sql={}, error={}",
                job.getJobId(), job.getAttemptId(), task.getUnitId(),
                current == null ? null : current.getStatementOrder(), failedSql, e.getMessage(), e);
            if (current != null && !"PENDING".equals(current.getStatus())) {
                current.setStatus("FAILED");
                current.setMessage(e.getMessage());
                current.setFinishedAt(System.currentTimeMillis());
                current.setFinishedAtMicros(epochMicros());
            }
            result.setMessage(e.getMessage());
            result.setStatus("UNKNOWN");
            if (transaction && !started) {
                // Metadata/plan validation failed before any applicant statement was submitted.
                result.setStatus("FAILED");
            } else if (transaction && !commitAttempted && !rollbackAttempted) {
                try {
                    this.session.rollback();
                    result.setRollbackConfirmed(true);
                    if (rollbackReliable && !persistenceUncertain && !this.isConnectionFailure(e)) {
                        this.markRolledBack(statements);
                        result.setStatus("ROLLED_BACK");
                    }
                } catch (Throwable rollbackFailure) {
                    log.error("Execution unit rollback outcome is unknown, unitId: " + task.getUnitId(), rollbackFailure);
                    result.setMessage(e.getMessage() + "; rollback failed: " + rollbackFailure.getMessage());
                }
            } else if (!transaction && task.getStatements().size() == 1 && this.isDefiniteStatementRejection(e)) {
                try {
                    // A rejected statement whose target tables do not exist cannot have changed anything.
                    if ((this.isDmlTask(task) && this.checkTransactionalTables(task.getTransactionalTables(), false))
                        || this.targetTablesMissing(task.getTransactionalTables())) {
                        result.setStatus("FAILED");
                    }
                } catch (Exception probeFailure) {
                    log.warn("Cannot establish failed statement rollback guarantees, unitId: " + task.getUnitId(), probeFailure);
                }
            }
            if ("UNKNOWN".equals(result.getStatus()) && current != null) {
                current.setStatus("UNKNOWN");
            }
        } finally {
            result.setFinishedAt(System.currentTimeMillis());
            result.setFinishedAtMicros(epochMicros());
        }
        return result;
    }

    private static long epochMicros() {
        java.time.Instant now = java.time.Instant.now();
        return now.getEpochSecond() * 1_000_000L + now.getNano() / 1_000;
    }

    private void executeStatement(SqlUnitTaskDTO task, SqlUnitStatementDTO statement,
                                  SqlUnitStatementResultDTO result, boolean releaseJob) throws Throwable {
        AsyncWaitResult submitted = this.session.submitQueries(
            "unit-" + task.getAttemptId() + "-" + statement.getStatementOrder(), Collections.singletonList(statement.getRequest()));
        if (!submitted.isSuccess()) {
            throw new IllegalStateException(submitted.getMessage());
        }
        Long affectedRows = null;
        boolean unknownCount = false;
        String error = null;
        do {
            for (Result item : this.session.popList()) {
                if (item instanceof ResultCount count) {
                    if (count.getUpdateCount() < 0) {
                        unknownCount = true;
                    } else if (affectedRows == null) {
                        affectedRows = count.getUpdateCount();
                    } else {
                        affectedRows += count.getUpdateCount();
                    }
                } else if (item instanceof ResultMessage message && message.getLevel() == MessageLevel.Error) {
                    error = message.getMessage();
                } else if (item instanceof ResultSetMeta meta) {
                    result.setColumns(meta.getColumnList());
                } else if (item instanceof com.clougence.clouddm.sdk.execute.resultset.echo.ResultSet set) {
                    this.captureRows(result, set);
                }
            }
            if (this.pauseRequested.get() && !releaseJob && this.session.isExecuting()) {
                this.session.cancel();
            }
            if (this.session.isExecuting()) {
                ThreadUtils.safeSleep(20);
            }
        } while (this.session.isExecuting() || this.session.hasMore());
        result.setFinishedAt(System.currentTimeMillis());
        result.setFinishedAtMicros(epochMicros());
        if (!unknownCount) {
            result.setAffectedRows(affectedRows);
        }
        Throwable failure = this.session.getLastExecutionFailure();
        if (failure != null) {
            throw failure;
        }
        if (error != null) {
            // A database ResultMessage/Error is a definite statement rejection. Preserve that
            // classification across the worker boundary so a failed DML unit can be returned
            // for correction instead of being downgraded to UNKNOWN merely because the driver
            // reported the error through the result stream rather than as SQLException.
            throw new SqlStatementRejectedException(error);
        }
        if (this.pauseRequested.get() && !releaseJob) {
            throw new IllegalStateException("Execution was paused; verify database state before retrying.");
        }
    }

    /**
     * 只保留弹窗里能看的那几行：回显结果会随工单状态 JSON 一起落库，整份结果集会撑爆长文本。
     * 超出上限的语句只标记 rowsTruncated，前端据此提示只显示了部分结果。
     */
    private void captureRows(SqlUnitStatementResultDTO result, com.clougence.clouddm.sdk.execute.resultset.echo.ResultSet set) {
        List<List<String>> rows = result.getRows() == null ? new ArrayList<>() : result.getRows();
        int chars = 0;
        for (List<String> kept : rows) {
            for (String cell : kept) {
                chars += cell == null ? 0 : cell.length();
            }
        }
        if (set.getRowSet() != null) {
            for (ResultSetRow row : set.getRowSet()) {
                if (rows.size() >= SqlUnitStatementResultDTO.RESULT_ROW_LIMIT || chars >= SqlUnitStatementResultDTO.RESULT_CHAR_LIMIT) {
                    break;
                }
                List<String> values = new ArrayList<>();
                for (ResultSetValue value : row.getData()) {
                    String cell = value.getValue();
                    chars += cell == null ? 0 : cell.length();
                    values.add(cell);
                }
                rows.add(values);
            }
            result.setRows(rows);
        }
        // fetchCount 是驱动实际取回的行数（含分页与静默批次），比已保留的行多就说明有内容没进弹窗。
        // 行数上限、字符预算与字节上限都会走到这里，只看行数上限会漏掉另两种提前收尾的情况。
        if (set.getFetchCount() > rows.size() || chars > SqlUnitStatementResultDTO.RESULT_CHAR_LIMIT) {
            result.setRowsTruncated(true);
        }
    }

    private boolean checkTransactionalTables(List<SqlUnitTableDTO> tables, boolean requireTables) throws Exception {        if (tables == null || tables.isEmpty()) {
            if (requireTables) {
                throw new IllegalStateException("Transaction target tables cannot be verified.");
            }
            return false;
        }
        return this.session.executeQuery(connection -> {
            boolean reliable = true;
            for (SqlUnitTableDTO table : tables) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?")) {
                    statement.setString(1, table.getSchemaName());
                    statement.setString(2, table.getTableName());
                    try (ResultSet rows = statement.executeQuery()) {
                        if (!rows.next() || !"InnoDB".equalsIgnoreCase(rows.getString(1))) {
                            if (requireTables) {
                                throw new IllegalStateException("Transaction requires verifiable InnoDB target tables.");
                            }
                            return false;
                        }
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE EVENT_OBJECT_SCHEMA = ? AND EVENT_OBJECT_TABLE = ?")) {
                    statement.setString(1, table.getSchemaName());
                    statement.setString(2, table.getTableName());
                    try (ResultSet rows = statement.executeQuery()) {
                        if (!rows.next() || rows.getLong(1) > 0) {
                            // Trigger side effects may touch nontransactional tables: rollback alone cannot prove no effects.
                            reliable = false;
                        }
                    }
                }
            }
            return reliable;
        });
    }

    private boolean targetTablesMissing(List<SqlUnitTableDTO> tables) throws Exception {
        if (tables == null || tables.isEmpty()) {
            return false;
        }
        return this.session.executeQuery(connection -> {
            for (SqlUnitTableDTO table : tables) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?")) {
                    statement.setString(1, table.getSchemaName());
                    statement.setString(2, table.getTableName());
                    try (ResultSet rows = statement.executeQuery()) {
                        if (rows.next()) {
                            return false;
                        }
                    }
                }
            }
            return true;
        });
    }

    private void markRolledBack(List<SqlUnitStatementResultDTO> statements) {
        for (SqlUnitStatementResultDTO statement : statements) {
            if ("WAIT_COMMIT".equals(statement.getStatus())) {
                statement.setStatus("ROLLED_BACK");
            }
        }
    }

    private boolean isDmlTask(SqlUnitTaskDTO task) {
        if (task.getStatements().size() != 1) {
            return false;
        }
        var types = task.getStatements().get(0).getRequest().getQueryTypes();
        if (types == null || types.isEmpty()) {
            return false;
        }
        return types.stream().allMatch(type -> type.name().equals("INSERT") || type.name().equals("UPDATE")
            || type.name().equals("DELETE") || type.name().equals("REPLACE"));
    }

    private boolean isConnectionFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08")) {
                return true;
            }
        }
        return false;
    }

    private boolean isDefiniteStatementRejection(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                return state.startsWith("22") || state.startsWith("23") || state.startsWith("42");
            }
        }
        return false;
    }

    private static final class SqlStatementRejectedException extends SQLException {
        private static final long serialVersionUID = 1L;

        private SqlStatementRejectedException(String message) {
            super(message, "42000");
        }
    }

    public void pause() {
        this.pauseRequested.set(true);
        SessionAgent current = this.session;
        if (current != null && current.isExecuting()) {
            current.cancel();
        }
    }
}
