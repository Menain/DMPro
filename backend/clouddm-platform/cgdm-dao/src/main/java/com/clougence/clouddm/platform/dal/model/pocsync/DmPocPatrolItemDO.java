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
 * One table-level POC structure difference.
 * <p>
 * diffClass: ONLY_PROD (missing in POC) / ONLY_POC (extra in POC) / MISMATCH.
 * explainClass: PENDING_SYNC (a POC ticket statement touching the table has not succeeded)
 * / UNEXPLAINED (real drift).
 */
@Getter
@Setter
@TableName("dm_poc_patrol_item")
public class DmPocPatrolItemDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   runId;

    private String primaryUid;

    private Long   bindingId;

    private Long   prodDsId;

    private String prodDbName;

    private Long   targetDsId;

    private String targetDbName;

    private String tableName;

    private String diffClass;

    private String explainClass;

    private String explainRef;

    private String detailJson;

    private String alignSql;
}