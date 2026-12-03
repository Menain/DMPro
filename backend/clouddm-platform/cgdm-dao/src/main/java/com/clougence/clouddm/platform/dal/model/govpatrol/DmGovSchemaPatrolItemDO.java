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
package com.clougence.clouddm.platform.dal.model.govpatrol;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * Per-table drift result for a patrol run. One row per (run, pair, table) that has a diff.
 * Tables with identical fingerprints on both sides are NOT persisted.
 */
@Getter
@Setter
@TableName(value = "dm_gov_schema_patrol_item")
public class DmGovSchemaPatrolItemDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   runId;

    private Long   pairId;

    private Long   preDsId;

    private String preDbName;

    private Long   prodDsId;

    private String prodDbName;

    private String tableName;

    private String diffClass;

    private String explainClass;

    private String explainRef;

    private String detailJson;

    /** DDL that aligns the PRE side to the PROD side; null when it could not be generated. */
    private String ddlSql;
}
