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
package com.clougence.clouddm.console.web.component.approval.model;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class ApprovalMO {

    private String  message;
    private boolean autoExec;
    private String  changeOwnerUid;
    private Long    changeId;

    // v2 governance ticket fields
    private String  ticketType;     // PRE_DDL | PROD_DML
    private Long    serviceId;
    private Long projectId;
    private String projectName;
    private String projectGroupName;
    private List<Long> pairIds;

    // PROD_DML submission path: DIRECT (default / null = legacy direct approval) or VIA_RELEASE
    // (enter the release ledger pool at WAIT_RELEASE, no approval process created).
    private String  approvalMode;   // DIRECT | VIA_RELEASE

    // P3 production release fields
    private Long    releaseId;
    private String  releaseNo;
    private String  releaseChangeDesc;
    private String  releaseDingtalkUserId;
    private String  releaseDingtalkDeptId;

    // Rollback SQL source flag: true = system-generated backup template;
    // false/null = applicant-provided. Stored in ticketInfo JSON (zero DDL).
    private Boolean rollBackSqlGenerated;

    // SQL risk level (LOW/MEDIUM/HIGH/CRITICAL). Null on legacy rows (approvalMode precedent).
    private String  riskLevel;

    // Impact scope as JSON text (structured ImpactScope per design D4). Null on legacy rows.
    private String  impactScope;

    // Human-readable impact-scope text for external approval form fields and detail-page display.
    private String  impactScopeText;

    // B6 M1 auto-route flags (execution-time authority; the display copy rides in each group's
    // precheck_result JSON "ghostRoutes"/"dmlBatchRoutes" keys). B7 SEMANTIC WIDENING (裁决 #12):
    // "has NON-DIRECT-EXECUTION segments" (GHOST ∨ DML_BATCH) — the field name and wire shape are
    // deliberately unchanged for in-flight compatibility. POSITIONAL contract — index i ↔ the
    // i-th group in dm_ticket_db_stmt ORDER BY id ASC (= submit insertion order = pairIds order);
    // see GhostRouteFlags for the full contract + the dual-write coupling pin. Written at submit,
    // rebuilt at resubmit; null on legacy tickets and whenever no group is routed (zero-DDL
    // additive field, ignoreUnknown).
    private List<Boolean> ghostRouteFlags;

    // Administrator forced the ticket past a failing precheck (POST /dbChangeV2/forceSkipPrecheck).
    // Additive field in the ticketInfo JSON; null on every normally submitted ticket, so the
    // legacy shape is unchanged. The per-group FAIL verdicts stay in precheck_result — reviewers
    // still see what was overridden; the operator/reason pair lives in the TICKET_ADMIN_REPAIR event.
    private Boolean precheckForced;
}
