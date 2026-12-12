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
 * Project-group POC release ticket. One open (COLLECTING / READY / PARTIAL) ticket per project
 * group, created lazily by the first captured production statement. Statements captured by the
 * production execution hook are appended until the ticket is executed.
 */
@Getter
@Setter
@TableName("dm_poc_release")
public class DmPocReleaseDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private String primaryUid;

    /** Owning project of the first production release captured into this ticket. */
    private Long   projectId;

    private String projectName;

    private Long   projectGroupId;

    private String projectGroupName;

    private String releaseNo;

    /**
     * Tenant + project group while the ticket is COLLECTING, NULL after execution starts.
     * The unique index on this column enforces one open POC ticket per project group.
     */
    private String activeKey;

    private Date   periodStart;

    private Date   periodEnd;

    private String status;

    private String createdBy;

    private Date   startedAt;

    private Date   finishedAt;

    private String error;
}