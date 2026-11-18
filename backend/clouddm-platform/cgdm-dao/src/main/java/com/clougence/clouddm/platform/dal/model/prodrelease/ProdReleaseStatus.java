/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.platform.dal.model.prodrelease;

/**
 * Production release status state machine.
 * <p>
 * Main trunk: APPROVING -> APPROVED -> EXECUTING -> DONE
 * Branches:   PARTIAL_FAILED (some stmts failed, retryable), REJECTED, CANCELLED, RETURNED
 * <p>
 * Terminal states (no outgoing transitions): DONE, REJECTED, CANCELLED.
 * PARTIAL_FAILED has one revival edge: PARTIAL_FAILED -> EXECUTING (retry recovery).
 * APPROVING/APPROVED can be REJECTED, CANCELLED, or RETURNED (before execution starts).
 * RETURNED is non-terminal: RETURNED -> APPROVING (resubmit with rebuilt stmts/approval),
 * RETURNED -> CANCELLED (discard). RETURNED releases have no stmt rows (deleted on return).
 */
public enum ProdReleaseStatus {
    APPROVING,
    APPROVED,
    EXECUTING,
    PAUSING,
    PAUSED,
    REVISING,
    DONE,
    PARTIAL_FAILED,
    REJECTED,
    CANCELLED,
    RETURNED
}
