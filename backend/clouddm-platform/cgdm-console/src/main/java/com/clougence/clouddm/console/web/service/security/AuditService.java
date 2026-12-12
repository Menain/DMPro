package com.clougence.clouddm.console.web.service.security;

import com.clougence.clouddm.api.console.sqlaudit.SqlExecNotifyDTO;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;

/**
 * @author mode 2020-01-20 21:04
 * @since 1.1.3
 */
public interface AuditService {

    void prepareAudit(Long dsId, String auditUid, QueryRequest request);

    void recordAudit(SqlExecNotifyDTO audit, String wsn);

    /**
     * A rejected SQL never reaches a worker, so no dm_exec_sql_audit row exists to complete.
     * Record the attempt (SQL text + rejection reason) in the dedicated sql-audit log instead.
     * Never throws: a log failure must not change the rejection the caller is returning.
     */
    void logRejectedQuery(Long dsId, String auditUid, String sessionId, String sql, String reason);
}
