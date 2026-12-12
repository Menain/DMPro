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
package com.clougence.clouddm.platform.dal.model.govarchive;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * Archived structure of one production table, captured during a patrol run.
 * <p>
 * A row exists for every table the patrol saw on the production side; tables that
 * could not be read are kept with capture_status=FAILED so the audit record is
 * explicit about the gap instead of silently shrinking.
 */
@Getter
@Setter
@TableName(value = "dm_gov_schema_archive_item")
public class DmGovSchemaArchiveItemDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    private Long   archiveRunId;

    private Date   snapshotDate;

    private Long   pairId;

    private Long   prodDsId;

    private String prodDbName;

    private String tableName;

    /** CAPTURED / FAILED. */
    private String captureStatus;

    private String captureError;

    private String structureJson;

    private String ddlSql;

    private String fingerprint;
}
