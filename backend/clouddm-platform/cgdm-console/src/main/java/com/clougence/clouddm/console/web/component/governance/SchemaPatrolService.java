/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.console.web.component.governance;

import java.util.List;

import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolAlignSqlVO;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govpatrol.GovPatrolRunVO;

/**
 * Periodic schema drift patrol over paired pre/prod databases (sub-task C).
 * <p>
 * Reports only — never blocks any ticket or release. Identifies out-of-band
 * structural changes (DBA hand-edits, bypassed DDL) by comparing live table
 * structures on both sides of each enabled db pair.
 * <p>
 * Three diff classes: ONLY_PRE / ONLY_PROD / MISMATCH.
 * Three explain classes: EXEMPT_ACTIVE (in-flight release) /
 * PENDING_RELEASE (unpublished pre-side change, pre-leading only) /
 * UNEXPLAINED (real drift signal).
 */
public interface SchemaPatrolService {

    /** Stop signal accepted; the executor thread flips the run to CANCELLED at its next checkpoint. */
    String STOP_RESULT_STOPPING    = "STOPPING";
    /** Orphaned RUNNING row (no live executor thread) — marked CANCELLED synchronously. */
    String STOP_RESULT_STOPPED     = "STOPPED";
    /** Run does not exist or is not RUNNING — nothing to stop. */
    String STOP_RESULT_NOT_RUNNING = "NOT_RUNNING";

    /**
     * Start a patrol run. Creates a RUNNING row, submits async execution,
     * and returns the run id immediately.
     *
     * @param triggerType "AUTO" or "MANUAL"
     * @param startedBy   operator uid (or "SYSTEM" for auto)
     * @param pairId      optional — patrol only this pair; null = all enabled pairs
     * @return run id, or -1 if a RUNNING run already exists (collision rejection)
     */
    long startRun(String triggerType, String startedBy, Long pairId);

    /**
     * Request a RUNNING run to stop.
     * <p>
     * Live run (executing in this process): sets the cancellation flag; the
     * executor thread observes it at per-pair / per-table checkpoints and
     * writes CANCELLED asynchronously — diff items collected so far are kept.
     * <p>
     * Orphaned RUNNING row (left by a previous server process — the executor
     * thread died with it): marked CANCELLED synchronously. Without this the
     * collision guard would block new runs forever.
     *
     * @return {@link #STOP_RESULT_STOPPING}, {@link #STOP_RESULT_STOPPED}
     *         or {@link #STOP_RESULT_NOT_RUNNING}
     */
    String stopRun(long runId);

    /**
     * Paginated list of patrol runs, newest first.
     */
    List<GovPatrolRunVO> listRuns(int page, int size);

    /**
     * Run detail: run summary plus one page of diff items.
     * <p>
     * Items are paged because a run across a large fleet can produce hundreds of
     * thousands of rows, each carrying a detail JSON blob; loading them all made the
     * detail dialog unresponsive.
     *
     * @param pairId optional db-mapping filter; null means every mapping in the run
     */
    GovPatrolRunDetailVO runDetail(long runId, int page, int size, Long pairId);

    /**
     * One page of diff items for a run, ordered by pair then table name.
     *
     * @param pairId optional db-mapping filter; null means every mapping in the run
     */
    PatrolItemPage listItems(long runId, int page, int size, Long pairId);

    /**
     * Assemble the PRE→PROD alignment script for a run (or one of its db mappings).
     * <p>
     * Statements are ordered CREATE (prod-only tables) → ALTER (mismatched tables)
     * → DROP (pre-only tables), so applying the script top to bottom aligns the PRE
     * side to PROD without foreign-key ordering surprises in the common case.
     *
     * @param pairId optional db-mapping filter; null means every mapping in the run
     */
    GovPatrolAlignSqlVO buildAlignSql(long runId, Long pairId);
}
