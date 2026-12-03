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
package com.clougence.clouddm.console.web.component.governance;

import com.clougence.clouddm.platform.dal.model.dbchange.ChangeType;

import lombok.Getter;
import lombok.Setter;

/**
 * Single statement row produced by GovStmtSplitService — ready for stmt_version insert.
 * stmtIndex starts at 1 (aligns with dm_exec_auto_task.exec_order, design D3).
 * changeType is the per-statement classification (DDL or DML); MIXED only when a single
 * statement's parsed types contain both DDL and DML (rare but possible). A read-only metadata
 * statement carries no changeType and is flagged readOnly instead.
 */
@Getter
@Setter
public class GovStmtRow {

    private int         stmtIndex;
    private String      stmtText;
    private String      stmtHash;
    private ChangeType  changeType;
    /** A METADATA read (DESC/DESCRIBE TABLE, SHOW …) riding along with the ticket's changes. */
    private boolean     readOnly;
}
