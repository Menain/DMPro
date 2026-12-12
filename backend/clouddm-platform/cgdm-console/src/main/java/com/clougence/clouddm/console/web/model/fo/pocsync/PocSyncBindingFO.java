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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class PocSyncBindingFO {

    private Long   id;

    @NotNull
    private Long   sourceDsId;

    @NotBlank
    @Size(max = 127)
    private String sourceDbName;

    /** PostgreSQL and other multi-level namespaces; leave empty for MySQL. */
    @Size(max = 127)
    private String sourceSchemaName;

    @NotNull
    private Long   targetDsId;

    @NotBlank
    @Size(max = 127)
    private String targetDbName;

    /** PostgreSQL and other multi-level namespaces; leave empty for MySQL. */
    @Size(max = 127)
    private String targetSchemaName;

    private String status;

    @Size(max = 512)
    private String remark;
}