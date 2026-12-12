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
package com.clougence.clouddm.console.web.model.fo.pocsync;

import lombok.Getter;
import lombok.Setter;

/**
 * Ids used by the POC release / patrol query and trigger endpoints.
 */
@Getter
@Setter
public class PocSyncExecuteFO {

    /** POC ticket to execute, or the single ticket returned by the release list query. */
    private Long    releaseId;

    /** Alternative to releaseId: execute the open POC ticket of this project group. */
    private Long    projectGroupId;

    /** Captured production statement whose split units are listed. */
    private Long    releaseStmtId;

    /** Split unit whose per-target executions are listed / corrected. */
    private Long    unitId;

    /** Replacement SQL of one execution unit (single DDL statement). */
    private String  sqlText;

    /** Patrol run whose diff items are listed. */
    private Long    runId;

    /** Patrol binding whose diff items are listed; null means all bindings of the run. */
    private Long    bindingId;

    /** Release list grouping: OPEN (in flight) / CLOSED (finished); null means all. */
    private String  statusScope;

    /** Manual marking note (mark applied / ignore). */
    private String  remark;

    /** Page cap for list endpoints. */
    private Integer limit;

    /** 1-based page for paged list endpoints (POC patrol items). */
    private Integer page;
}