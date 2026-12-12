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
package com.clougence.clouddm.console.web.service.governance;

import java.util.List;
import java.util.Map;

import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnStmtFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseResubmitFO;
import com.clougence.clouddm.console.web.model.vo.DmPageVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseListVO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;

/**
 * Production release service — merge, approve, execute, retry, reject.
 */
public interface ProdReleaseService {

    /**
     * Create a production release by merging multiple executed PRE_DDL ticket statement groups.
     * Transaction: insert release + stmt snapshots + create approval ticket + createProcess + event.
     * Delegates to the 4-arg variant with {@code skipOutbound=false} (console entry — the
     * DingTalk bridge outbound hook always fires there, behavior unchanged).
     */
    long createRelease(String puid, String uid, ProdReleaseCreateFO fo);

    /**
     * Create a production release with explicit outbound semantics. The console 3-arg overload
     * passes false and registers a new DingTalk flow. The OpenAPI boundary passes true because
     * its caller is already inside a created DingTalk approval: it skips flows/create and records
     * outbound_status=STARTED on the generated approval ticket in the same transaction.
     */
    long createRelease(String puid, String uid, ProdReleaseCreateFO fo, boolean skipOutbound);

    /**
     * Start execution after approval confirmation.
     * Gate: re-hash each stmt's sql_content and compare with stored hash; drift = FAILED + event + reject.
     * For each prod DB group, pick the smallest-seq PENDING stmt and create a job.
     */
    void startExecution(long releaseId, String uid);
    void confirmRelease(String puid, String uid, long releaseId);
    void executeRelease(String puid, String uid, long releaseId);
    void forceRecoverRelease(String puid, String uid, long releaseId, String reason);
    /** Administrator forced statement repair: action SUCCESS (applied manually) / FAILED / RETRY. */
    void adminRepairStmt(String puid, String uid, long stmtId, String action, String reason);
    /** Administrator forced whole-release retry from the failed / stuck point; successful units never re-run. */
    void adminRetryRelease(String puid, String uid, long releaseId, String reason);
    /** Administrator forced finish: target DONE (remaining work confirmed applied) or CANCELLED (sources released). */
    void adminFinishRelease(String puid, String uid, long releaseId, String target, String reason);
    void executeApprovalCommand(String puid, String uid, long releaseId, long approvalId,
        com.clougence.clouddm.console.web.component.approval.model.ExternalCommandMeta meta);
    void pauseRelease(String puid, String uid, long releaseId);

    /**
     * Retry a failed release stmt (rebuild job + start).
     * Only FAILED (or EXECUTING/PENDING with no unfinished job) stmts are accepted.
     * Release must be EXECUTING or PARTIAL_FAILED.
     */
    void retryReleaseStmt(String puid, String uid, long stmtId);

    /** Modify/delete failed production units only; preserve approval and wait for an explicit execute command. */
    void reviseReleaseStmt(String puid, String uid,
        com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReviseStmtFO fo);

    /**
     * Return a FAILED release stmt to its source ticket for revision.
     * Releases uk_source_stmt + uk_execution_key (physical delete), sets the source ticket
     * to REVISION and the corresponding group to FAILED. Triggers aggregation on the release.
     * Only FAILED stmts that never executed successfully are accepted.
     */
    void returnStmt(String puid, String uid, ProdReleaseReturnStmtFO fo);

    /**
     * Handle approval: transit release APPROVING→APPROVED + event (called by ProdReleaseApprovalHandler).
     */
    void handleApproved(long releaseId);

    /**
     * Handle rejection: transit release→REJECTED, delete stmt rows (release UK locks), event.
     */
    void handleRejected(long releaseId);

    /**
     * Handle cancellation: transit release→CANCELLED, delete stmt rows, event.
     */
    void handleCancelled(long releaseId);

    /**
     * List releases for a tenant (paginated, tenant-filtered by primary_uid).
     * days: null or <=0 means no time filter; otherwise only releases with gmt_create >= now-days are returned.
     * finished: true = 已完结 (DONE/REJECTED/CANCELLED，含整单退回的 RETURNED), false = 未完结, null = 不分完结状态.
     */
    DmPageVO<ProdReleaseListVO> listReleases(String puid, String status, Integer days, Boolean finished, int page, int size);

    /**
     * Get release detail (stmts grouped by prod DB, status, event timeline).
     * For RETURNED releases, also computes sourceTickets dry-run availability.
     */
    ProdReleaseDetailVO getDetail(String puid, long releaseId);

    /**
     * Detail variant for the console page: {@code includeSql=false} omits SQL text from the
     * response (polling), {@code includePreview=false} skips the execution-unit preview parse
     * (first paint; the page loads previews lazily via {@link #getStmtUnits}).
     */
    ProdReleaseDetailVO getDetail(String puid, long releaseId, boolean includeSql, boolean includePreview);

    /**
     * Execution-unit view of one release statement: the durable plan when it exists, otherwise a
     * (cached) preview for unit-managed statements, otherwise null.
     */
    com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO getStmtUnits(String puid, long releaseId, long stmtId);

    /**
     * Return an entire release (APPROVING/APPROVED → RETURNED).
     * Deletes all stmt + schema rows (releases source tickets), cancels the approval
     * flow without triggering the handler dispatch, and records a RELEASE_RETURNED event.
     * Platform-side: puid must match release.primaryUid (admin/primary only via controller).
     */
    void returnRelease(String puid, String uid, long releaseId, String reason);

    /**
     * Resubmit a RETURNED release (RETURNED → APPROVING).
     * Re-runs collectSourceEntries on the remaining tickets (after optional exclusion),
     * rebuilds stmt rows + gate_result, creates a new approval flow, and backfills approvalId.
     * Any invalidated/usurped ticket raises a clear error with the ticketId — no silent drop.
     * Permission: primary account (uid == puid) or maintainer only; applicants use DingTalk.
     */
    void resubmitRelease(String puid, String uid, boolean isMaintainer, ProdReleaseResubmitFO fo);

    /**
     * Resubmit a RETURNED release — open command variant.
     * Skips the creator/primary/maintainer permission check; tenant-level auth (AK/SK is the credential).
     * release.creatorUid unchanged; RELEASE_RESUBMITTED event operator = service account uid.
     * 09-14 diff/gate_result semantics are fully reused.
     */
    void resubmitReleaseOpenCommand(String puid, String uid, ProdReleaseResubmitFO fo);

    /**
     * Console entry for cancelling a release:
     * <ul>
     *   <li>RETURNED → CANCELLED (legacy discard, no approval flow left; primary/maintainer only);</li>
     *   <li>APPROVING / APPROVED and not yet executed → {@link #cancelReleaseWithApproval}
     *       (creator / primary / maintainer; revokes the DingTalk flow when DBMS started it).</li>
     * </ul>
     * Once execution has started the release is no longer cancellable here — the change has
     * already taken effect on production.
     */
    void cancelRelease(String puid, String uid, boolean isMaintainer, long releaseId, String reason);

    /**
     * User-facing open-command cancellation for releases whose approval flow was started by DBMS
     * itself ({@code /releases/create-with-approval}): local termination PLUS a best-effort
     * DingTalk {@code flows/cancel}. The inbound {@code /tickets/cancel} command is untouched
     * (echo isolation: the external engine already revoked the flow on its side).
     * Permission: release creator, primary account, or maintainer.
     */
    void cancelReleaseWithApproval(String puid, String uid, long releaseId, String reason);
}
