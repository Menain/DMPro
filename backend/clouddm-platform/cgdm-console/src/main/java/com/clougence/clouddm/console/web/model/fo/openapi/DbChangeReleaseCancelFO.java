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
package com.clougence.clouddm.console.web.model.fo.openapi;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

/**
 * FO for the user-facing open API release cancellation endpoint
 * ({@code /releases/cancel-with-approval}). The release ID is the key returned by
 * {@code /releases/create-with-approval}; the optional reason is recorded on the
 * cancelled approval and in the release event trail.
 */
@Getter
@Setter
public class DbChangeReleaseCancelFO {

    @NotNull(message = "releaseId is required")
    private Long   releaseId;

    private String reason;
}
