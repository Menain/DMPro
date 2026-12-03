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
package com.clougence.clouddm.console.web.model.fo.govpatrol;

import jakarta.validation.constraints.NotNull;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class GovPatrolRunDetailFO {

    @NotNull
    private Long runId;

    /** 1-based page index over the run's diff items. */
    private int  page = 1;

    /**
     * Page size for the diff items. Capped server-side: a run can hold hundreds of
     * thousands of rows, each with a detail JSON blob.
     */
    private int  size = 50;

    /** Narrows the items to one db mapping; null/absent means the whole run. */
    private Long pairId;
}
