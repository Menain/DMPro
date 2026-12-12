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
package com.clougence.clouddm.platform.dal.model.pocsync;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * One production release statement captured into a POC ticket. The unique key on
 * {@code (release_stmt_id, revision)} makes the capture hook idempotent while still allowing a
 * revised statement (new SQL hash) to be collected as the next revision.
 */
@Getter
@Setter
@TableName("dm_poc_release_stmt")
public class DmPocReleaseStmtDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   pocReleaseId;

    private String primaryUid;

    private Long   releaseId;

    private Long   releaseStmtId;

    private Long   sourceTicketId;

    private Long   prodDsId;

    private String prodDbName;

    private Integer seq;

    private String sqlContent;

    private String sqlHash;

    /** 1 for the first capture; +1 each time the production statement is revised and re-executed. */
    private Integer revision;

    private String status;

    private String error;

    /** Manual-operation note (why the statement was marked applied / ignored). */
    private String remark;

    /** Operator uid of the manual marking. */
    private String operatedBy;

    private Date   executedAt;
}