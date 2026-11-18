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
package com.clougence.clouddm.platform.dal.model.govticket;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * Per-DB statement group row for v2 governance tickets.
 * One row per mapped database in a ticket — stores the SQL content, precheck result JSON,
 * and execution status for that individual database.
 */
@Getter
@Setter
@TableName(value = "dm_ticket_db_stmt")
public class DmTicketDbStmtDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   ticketId;

    private Long   pairId;

    private Long   dsId;

    private String dbName;

    private String sqlContent;

    private String precheckResult;

    private String execStatus;

    private String execDetail;

    /**
     * B6 M2 segment RUNTIME state (V202609290001, nullable JSON array):
     * [{segIdx,type,status(PENDING/EXECUTING/SUCCESS/FAILED),jobBizId?,sessionId?,taskId?,
     * error?,startedAt?,finishedAt?,summary?}]. Mutated ONLY inside the advanceSegment
     * ticket-row-lock window (same row/transaction as exec_status); null for legacy groups
     * and pure-normal groups (no segment plan → zero-overhead status quo shape). The segment
     * PLAN lives in the precheck_result JSON "segments" key (recomputed per authoritative precheck).
     */
    private String execSegments;

    /** Null for historical execution; 2 for durable execution-unit plans. */
    private Integer executionModelVersion;
}
