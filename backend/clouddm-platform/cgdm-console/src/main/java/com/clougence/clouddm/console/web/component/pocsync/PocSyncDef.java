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

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Shared status vocabulary of the standalone POC sync feature.
 * <p>
 * A POC release is opened per project group by the first production statement that maps to a POC
 * binding, and keeps collecting that group's statements until it is executed.
 */
public final class PocSyncDef {

    public static final String STATUS_ENABLED          = "ENABLED";
    public static final String STATUS_DISABLED         = "DISABLED";

    public static final String RELEASE_COLLECTING      = "COLLECTING";
    public static final String RELEASE_READY           = "READY";
    public static final String RELEASE_EXECUTING       = "EXECUTING";
    /** Admin pause: the running walk stops after the current unit and can be started again. */
    public static final String RELEASE_PAUSED          = "PAUSED";
    public static final String RELEASE_PARTIAL         = "PARTIAL";
    public static final String RELEASE_DONE            = "DONE";
    public static final String RELEASE_CANCELLED       = "CANCELLED";

    /** Release list grouping used by the console / OpenAPI: in-flight vs finished. */
    public static final String RELEASE_SCOPE_OPEN      = "OPEN";
    public static final String RELEASE_SCOPE_CLOSED    = "CLOSED";

    public static final String STMT_PENDING            = "PENDING";
    public static final String STMT_SUCCESS            = "SUCCESS";
    public static final String STMT_FAILED             = "FAILED";
    /** Manually marked as already applied to the POC target; terminal, never executed again. */
    public static final String STMT_APPLIED            = "APPLIED";
    /** Manually ignored (known divergence, agreed to skip); terminal, never executed again. */
    public static final String STMT_IGNORED            = "IGNORED";

    public static final String UNIT_PENDING            = "PENDING";
    public static final String UNIT_SUCCESS            = "SUCCESS";
    public static final String UNIT_FAILED             = "FAILED";
    public static final String UNIT_SKIPPED            = "SKIPPED";
    /** Admin deleted the unit before it succeeded; kept as a tombstone so re-splitting never revives it. */
    public static final String UNIT_DELETED            = "DELETED";

    public static final String SKIP_DML                = "DML";
    public static final String SKIP_NOT_DDL            = "NOT_DDL";
    public static final String SKIP_MIXED              = "MIXED_STATEMENT";

    public static final String TRIGGER_MANUAL          = "MANUAL";
    public static final String TRIGGER_OPENAPI         = "OPENAPI";
    public static final String TRIGGER_AUTO            = "AUTO";

    public static final String TICKET_TYPE_PRE_DDL     = "PRE_DDL";

    public static final String DIFF_ONLY_PROD          = "ONLY_PROD";
    public static final String DIFF_ONLY_POC           = "ONLY_POC";
    public static final String DIFF_MISMATCH           = "MISMATCH";

    public static final String EXPLAIN_PENDING_SYNC    = "PENDING_SYNC";
    public static final String EXPLAIN_UNEXPLAINED     = "UNEXPLAINED";

    public static final String PATROL_RUNNING          = "RUNNING";
    public static final String PATROL_DONE             = "DONE";
    public static final String PATROL_PARTIAL          = "PARTIAL";
    public static final String PATROL_FAILED           = "FAILED";
    public static final String PATROL_CANCELLED        = "CANCELLED";

    /** System setting: statement timeout (seconds) applied to each replayed POC DDL. */
    public static final String CFG_STATEMENT_TIMEOUT_SECONDS     = "pocSyncStatementTimeoutSeconds";
    /** POC DDL is not an interactive query; it gets a task-sized budget instead of the 30s console one. */
    public static final int    DEFAULT_STATEMENT_TIMEOUT_SECONDS = 1800;
    private static final int   MAX_STATEMENT_TIMEOUT_SECONDS     = 7200;

    private static final DateTimeFormatter RELEASE_NO = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmssSSS");

    private PocSyncDef(){
    }

    public static String releaseNo(Long projectGroupId, LocalDateTime now) {
        return "POC-G" + projectGroupId + "-" + RELEASE_NO.format(now);
    }

    public static String activeKey(String primaryUid, Long projectGroupId) {
        return primaryUid + ":" + projectGroupId;
    }

    /** Statement states that never block a ticket from completing. */
    public static boolean isStmtTerminal(String status) {
        return STMT_SUCCESS.equals(status) || STMT_APPLIED.equals(status) || STMT_IGNORED.equals(status);
    }

    /** Configured value wins when positive; blank / invalid values fall back to the default. */
    public static int statementTimeoutSeconds(Integer configured) {
        if (configured == null || configured <= 0) {
            return DEFAULT_STATEMENT_TIMEOUT_SECONDS;
        }
        return Math.min(configured, MAX_STATEMENT_TIMEOUT_SECONDS);
    }
}