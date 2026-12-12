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
package com.clougence.clouddm.console.web.model.vo.govarchive;

import lombok.Getter;
import lombok.Setter;

/**
 * One archived production table with its full payload: the generated CREATE TABLE
 * text and the canonical structure JSON.
 */
@Getter
@Setter
public class GovArchiveTableDetailVO {

    private Long   id;
    private Long   archiveRunId;
    private Long   pairId;
    private Long   prodDsId;
    private String prodDbName;
    private String tableName;
    private String captureStatus;
    private String captureError;
    private String fingerprint;
    private String ddlSql;
    private String structureJson;
}
