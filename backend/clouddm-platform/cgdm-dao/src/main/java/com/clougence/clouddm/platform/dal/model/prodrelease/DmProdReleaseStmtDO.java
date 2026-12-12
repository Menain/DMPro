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
package com.clougence.clouddm.platform.dal.model.prodrelease;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * Per-DB statement snapshot row for a production release.
 * One row per source statement group that has been merged into a release.
 * uk_source_stmt prevents double-merge; uk_execution_key prevents double-execution.
 * hash = GovSqlHashUtils.hash(sql_content) — re-verified before job creation.
 */
@Getter
@Setter
@TableName(value = "dm_prod_release_stmt")
public class DmProdReleaseStmtDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   releaseId;

    private Long   prodDsId;

    private String prodDbName;

    /** Optional PostgreSQL namespace; empty string means the datasource has no second level (MySQL family). */
    private String prodSchemaName;

    private int    seq;

    private String sqlContent;

    private String hash;

    private Long   sourceTicketId;

    private Long   sourceStmtId;

    private String executionKey;

    private String execStatus;

    private String execDetail;

    /**
     * ADR-013 M1 (additive, V202610120001): canonical hash of the frozen segment-plan
     * manifest rows (dm_prod_release_stmt_segment, ReleasePlanHashUtils single point),
     * written at merge propagation. NULL = no frozen plan (pure-normal group, or a
     * release merged before the manifest existed — legacy, never backfilled). Distinct
     * from executionKey by design: executionKey is the execute-once idempotence key
     * (sourceStmtId|prodDsId|prodDbName, NO content), plan_hash is the plan-integrity
     * pin. M1 is write-only — the M3 dispatch gate compares it against a recompute
     * from the manifest rows (RELEASE_PLAN_DRIFT, never overridable).
     */
    private String planHash;

    /**
     * 2 = executed unit by unit; gh-ost / DML batch is decided per unit against production right before it runs
     * (no frozen manifest). Null = legacy release statement (frozen manifest or whole-text job).
     */
    private Integer executionModelVersion;
}
