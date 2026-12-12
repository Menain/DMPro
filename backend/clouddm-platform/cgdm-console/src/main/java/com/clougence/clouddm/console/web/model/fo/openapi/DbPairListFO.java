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
package com.clougence.clouddm.console.web.model.fo.openapi;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * FO for the open API /pairs endpoint — the read-only view of the db-pair (dm_db_pair) mappings
 * used when picking {@code groups[].pairId} for a ticket.
 * <p>
 * Mirrors the console {@code /dbChangeV2/availablePairs} filter: the same tenant boundary, enabled
 * status, ownership scope and PRE-side completeness, so whatever this returns is what submit accepts.
 */
@Getter
@Setter
public class DbPairListFO {

    /** Required: submit validates every pairId against this group, so the list must be scoped by it. */
    @NotNull(message = "projectGroupId is required")
    private Long   projectGroupId;

    /** Optional cross-check; resolved from the group when omitted. A mismatch is rejected. */
    private Long   projectId;

    /** PRE | PROD | null (= both sides). PRE excludes pairs without a configured pre database. */
    private String side;
}
