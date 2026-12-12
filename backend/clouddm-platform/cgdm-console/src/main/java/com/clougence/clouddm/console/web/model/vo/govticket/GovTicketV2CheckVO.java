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
package com.clougence.clouddm.console.web.model.vo.govticket;

import java.util.List;

import lombok.Getter;
import lombok.Setter;

/**
 * VO returned by /dbChangeV2/check — per-group precheck preview.
 */
@Getter
@Setter
public class GovTicketV2CheckVO {

    private String              ticketType;
    private List<GroupResult>   groups;

    @Getter
    @Setter
    public static class GroupResult {
        private Long                pairId;
        private String              dbName;
        private String              changeType;    // DDL | DML | MIXED
        private String              checkStatus;   // PASS | FAIL
        private List<StmtPreview>   statements;
        private RulesCheckSummary   rulesCheck;
        private Integer             executionModelVersion;
        private String              errorMessage;  // populated when checkStatus == FAIL

        // The statement a FAIL can be attributed to, so the submitter knows WHICH SQL to fix
        // instead of only WHY. Additive; null on PASS and on failures that belong to the group
        // shape rather than one statement (parse error, empty SQL, execution-plan rejection).
        // failStmtIndex is 1-based in the exec_order domain (the dmlNoKeyReject.stmtIndex key);
        // failStmtSql is the same ≤500-char preview caliber as StmtPreview.sql.
        private Integer             failStmtIndex;
        private String              failStmtSql;

        // Row estimation (design D3) — additive, null on legacy rows.
        private Long    estimatedRows;    // sum of per-statement EXPLAIN estimates
        private Boolean rowsEstimated;    // false if any statement failed/unsupported

        // 1-based statement indexes whose EXPLAIN validation was skipped because they depend on an
        // object introduced by an earlier statement of this same ticket and therefore absent from
        // the target database at precheck time: a table this ticket creates, or a column an
        // earlier ALTER TABLE adds. Additive; null/empty on legacy results. The skipped statements
        // are NOT validated — the detail UI must show this list so reviewers do not read "no
        // error" as "validated".
        private List<Integer> precheckSkippedStatements;

        // 1-based statement indexes the precheck's row-estimation walk did NOT analyze/EXPLAIN
        // because the submit scale caps were hit: the per-ticket statement cap
        // (approvalDmlExplainMaxStatements) or the per-statement size cap
        // (approvalDmlExplainMaxStatementMegaByte). Additive; null/empty = every DML statement was
        // walked. Distinct from precheckSkippedStatements (new-object dependency): deferred
        // statements were never validated at all — the UI must say so, and the DML batch route
        // never probes them (they stay on the direct execution chain).
        private List<Integer> precheckDeferredStatements;

        // C12 D-06 (task 10-25-risk-recovery-signal-integrity, design D3): the PROVABLE change
        // target table objects (dot-joined qualified names from the precheck behavior analysis) —
        // additive; null/empty = unresolved. The risk ImpactScope "涉及表" is built from this list
        // ONLY; dbName is the database context and must never masquerade as a table object (the
        // D-06 defect) — it rides the additive ImpactScope.databases carrier instead.
        private List<String> tables;

        // B6 M1 ghost auto-route evaluation (additive; null/empty = no ghost evaluation took
        // place — non-PRE_DDL, switch off, non-MySQL or no ALTER candidate). Display carrier:
        // serialized into the group's precheck_result JSON under the same "ghostRoutes" key.
        private List<GhostRouteVO> ghostRoutes;

        // B6 M2 segment PLAN (additive; null/empty = no GHOST segment → the group keeps the
        // legacy unsegmented shape byte-identical). Serialized into precheck_result "segments"
        // (plan of record, contract :404); 1-based exec_order domain keys (R11).
        // B7: the write condition widens to "≥1 GHOST ∨ DML_BATCH segment" — a pure-normal group
        // still keeps the legacy shape byte-identical (regression pin).
        private List<com.clougence.clouddm.console.web.component.governance.TicketSegment> segments;

        // B7 N1b DML batch auto-route evaluation (additive; null/empty = no evaluation took
        // place — kill switch off, unsupported dialect/version, or no UPDATE/DELETE candidate).
        // Display carrier: serialized into the group's precheck_result JSON under the
        // "dmlBatchRoutes" key (the execution-time authority stays the positional flags + plan).
        private List<DmlBatchRouteVO> dmlBatchRoutes;

        // B7 N2 (design §8.1/§8.2, additive — null for every PASS result and every pre-B7 FAIL
        // shape): the stable FAIL discriminator + the no-key rejection payload. The submit
        // boundary turns a DML_NO_KEY FAIL into the typed DmlNoKeyRejectException so the
        // controller-boundary trail (alert + DML_BATCH_REJECT audit, both OUTSIDE the rolled-back
        // transaction) can fire without message-text sniffing; /check renders the red error
        // exactly as before (failCode is additive display material for the N3 frontend).
        private String              failCode;          // v1 value domain: DML_NO_KEY
        private DmlNoKeyRejectVO    dmlNoKeyReject;    // populated iff failCode == DML_NO_KEY
    }

    /** the stable failCode of the no-key large-DML rejection (裁决 #5, design §8.1). */
    public static final String FAIL_CODE_DML_NO_KEY = "DML_NO_KEY";

    /**
     * B7 N2: the DML_NO_KEY rejection payload (design §8.2 ② — the audit/alert context that
     * rides the typed exception OUT of the rolled-back submit transaction: no ticket row exists,
     * so this carrier is the only source of dsId/table/rows/SQL-summary for the trail).
     * {@code sqlSummary} is truncated to 500 chars at construction (the §8.2 caliber).
     */
    @Getter
    @Setter
    public static class DmlNoKeyRejectVO {
        private Long   dsId;
        private String dbName;
        private String tableName;
        /** the threshold signal that fired (EXPLAIN estimate, else the probed table rows). */
        private Long   estimatedRows;
        private Long   rowThreshold;
        /** the probe's human-copy reason (no PK/UK, nullable-UK-only...). */
        private String keyDetail;
        /** the rejected statement's text, ≤500 chars. */
        private String sqlSummary;
        /** the statement's 1-based exec_order position (R11 domain). */
        private Integer stmtIndex;
        /**
         * C8 M2 additive: GovSqlHashUtils fingerprint of the FULL rejected statement text —
         * computed at the throw site (the only point holding the untruncated text) and carried
         * out to the DML_BATCH_REJECT audit row's sql_fingerprint column (the ≤500 sqlSummary
         * is never the hash source).
         */
        private String sqlFingerprint;
    }

    /**
     * B7 N1b: one evaluated UPDATE/DELETE statement's batch-routing decision (design §13 boundary
     * matrix), or the group-level same-table accumulation hint (R13 display-level anti-gaming).
     * {@code stmtIndex} is 1-based in the exec_order domain (R11); the accumulation hint carries
     * stmtIndex=0 (group-level, no single statement).
     */
    @Getter
    @Setter
    public static class DmlBatchRouteVO {

        /** route: the statement WILL execute in throttled keyset batches (DML_BATCH segment). */
        public static final String ROUTE_DML_BATCH              = "DML_BATCH";
        /** route: shape gate rejected (multi-table/CTE/ORDER BY/LIMIT/comment/...) → direct execution + grey hint. */
        public static final String ROUTE_DIRECT_SHAPE_UNSUPPORTED = "DIRECT_SHAPE_UNSUPPORTED";
        /** route: a key exists but is outside the v1 whitelist (composite/float/exotic) → direct + yellow flag. */
        public static final String ROUTE_DIRECT_KEY_UNSUPPORTED = "DIRECT_KEY_UNSUPPORTED";
        /** route: the key probe degraded (timeout/failure) → direct + grey hint (not a rejection — unknown ≠ absent). */
        public static final String ROUTE_DIRECT_PROBE_DEGRADED  = "DIRECT_PROBE_DEGRADED";
        /** group-level hint: same-table DML statements accumulate ≥ threshold without per-statement routing (R13). */
        public static final String ROUTE_SAME_TABLE_ACCUMULATE  = "SAME_TABLE_ACCUMULATE";
        /**
         * route (B7 N3, N1a handover obligation #2): the GROUP carries a SET/session-state
         * statement (anything outside the DML∪DDL whitelist) — a fresh per-tick batch session
         * cannot inherit that context, so the whole group gives up DML_BATCH routing and the
         * over-threshold statement stays direct (display key explains; the NO_KEY rejection is
         * unaffected — the §9.8.3 violation stands regardless of routing).
         */
        public static final String ROUTE_DIRECT_GROUP_SESSION_STATE = "DIRECT_GROUP_SESSION_STATE";

        /** 1-based statement position in the exec_order domain; 0 for the group-level accumulate hint. */
        private int     stmtIndex;
        /** one of the ROUTE_* values above. */
        private String  route;
        private String  tableName;

        /** the threshold signal that fired: per-statement EXPLAIN estimate, else the probed table rows. */
        private Long    estimatedRows;
        /** probed B4-caliber table rows (nullable when the probe degraded). */
        private Long    tableRows;
        /** the admin row threshold in effect (display copy). */
        private Long    rowThreshold;

        /** ROUTE_DML_BATCH: the frozen batch key. */
        private String  keyColumn;
        private String  keyType;
        /** ROUTE_DML_BATCH: false = self-referencing SET / non-deterministic function (window-crash copy). */
        private Boolean idempotent;
        /** ROUTE_DML_BATCH: announce-copy parameters (预计 N 批). */
        private Integer batchSize;
        private Long    approxBatches;

        /** ROUTE_DIRECT_SHAPE_UNSUPPORTED: the stable DmlBatchShapeMO rejectCode. */
        private String  rejectCode;
        /** ROUTE_DIRECT_KEY_UNSUPPORTED: the probe's human-copy reason (composite/float/nullable...). */
        private String  keyDetail;

        /**
         * The FULL shape analysis record (N1a handover obligation #7: embedded verbatim under the
         * precheck_result additive contract — SplitQueryType serializes as its enum name; the open
         * API passes the carrier through untouched). Null for the accumulate hint.
         */
        private com.clougence.clouddm.sdk.sql.editor.rewrite.DmlBatchShapeMO shape;

        /** already-translated display line (GHOST_ROUTE_ANNOUNCE precedent — the frontend renders verbatim). */
        private String  message;
    }

    /**
     * One evaluated ALTER statement's routing decision (design §6.10 boundary matrix).
     * {@code stmtIndex} is 1-based in the exec_order domain (R11 — pinned by unit tests).
     */
    @Getter
    @Setter
    public static class GhostRouteVO {

        /** route decision: gh-ost auto-route */
        public static final String ROUTE_GHOST       = "GHOST";
        /** route decision: direct execution + IM alert push (threshold exceeded but not lock-free capable) */
        public static final String ROUTE_ALERT_PASS  = "ALERT_PASS";

        /** 1-based statement position in the exec_order domain (SplitScript.index + 1) */
        private int     stmtIndex;
        /** GHOST | ALERT_PASS */
        private String  route;
        private String  tableName;

        /** B4-estimate stats + the admin thresholds in effect (display/alert copy) */
        private Long    tableRows;
        private Long    totalBytes;
        private Long    sizeThresholdBytes;
        private Long    rowThreshold;

        /** ALERT_PASS only: NO_UNIQUE_KEY | TUNNEL_UNSUPPORTED (AlertContext risk codes) */
        private String  alertReason;
        /** already-translated display line (B3 privilegeHint precedent — frontend renders verbatim) */
        private String  message;
    }

    @Getter
    @Setter
    public static class StmtPreview {
        private int     index;
        /** SplitQueryType name — the DISPLAY main-type projection (first item of the full set;
         *  the frontend/detail contract stays on this single value, C12 design D1). */
        private String  type;
        /**
         * C12 (task 10-25-risk-recovery-signal-integrity, design D1): the ORDERED FULL type set
         * (SplitQueryType names, parser LinkedHashSet order) — the risk/recovery DECISION carrier
         * (a compound {@code ALTER TABLE … DROP COLUMN} keeps BOTH ALTER_TABLE and DROP_COLUMN
         * instead of collapsing to the first item). Additive: null on stock shapes; readers fall
         * back to {@code [type]} via the single-point
         * {@code RecoveryTypeInferrer.stmtTypeNames} rule (no backfill, read-time fallback).
         */
        private List<String> types;
        private String  sql;      // truncated for display
    }

    @Getter
    @Setter
    public static class RulesCheckSummary {
        private boolean                 checked;
        private List<RuleMessage>       messages;
    }

    @Getter
    @Setter
    public static class RuleMessage {
        private String  level;   // WARN | BLOCK | PASS
        private String  rule;
        private String  message;
    }
}
