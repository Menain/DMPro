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
package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/**
 * Weekly POC release ticket + PROD→POC schema patrol (independent feature, additive only).
 * <p>
 * Collection is event-driven: the production release execution completes a statement, a hook
 * appends that statement to the tenant's open weekly POC ticket. Execution is driven by an
 * external/console call and walks statements top-to-bottom with a per-statement / per-target
 * ledger so a partial run can resume without replaying applied DDL.
 */
public class V202612030002__poc_weekly_release extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                CREATE TABLE IF NOT EXISTS dm_poc_release
                (
                    id           bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    primary_uid  varchar(127) NOT NULL,
                    release_no   varchar(64)  NOT NULL,
                    period_start datetime     NOT NULL,
                    period_end   datetime     NOT NULL,
                    status       varchar(16)  NOT NULL DEFAULT 'COLLECTING',
                    created_by   varchar(127) NOT NULL,
                    started_at   datetime     NULL,
                    finished_at  datetime     NULL,
                    error        varchar(1024) NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_release_no (primary_uid, release_no),
                    UNIQUE KEY uk_poc_release_period (primary_uid, period_start),
                    KEY idx_poc_release_status (primary_uid, status)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: weekly POC release ticket'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_release_stmt
                (
                    id              bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    poc_release_id  bigint        NOT NULL,
                    primary_uid     varchar(127)  NOT NULL,
                    logical_db_id   bigint        NOT NULL,
                    release_id      bigint        NOT NULL,
                    release_stmt_id bigint        NOT NULL,
                    source_ticket_id bigint       NULL,
                    prod_ds_id      bigint        NOT NULL,
                    prod_db_name    varchar(127)  NOT NULL,
                    seq             int           NOT NULL DEFAULT 0,
                    sql_content     longtext      NOT NULL,
                    sql_hash        varchar(64)   NOT NULL,
                    status          varchar(16)   NOT NULL DEFAULT 'PENDING',
                    error           varchar(2048) NULL,
                    executed_at     datetime      NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_release_stmt_src (release_stmt_id, logical_db_id),
                    KEY idx_poc_release_stmt_ticket (poc_release_id),
                    KEY idx_poc_release_stmt_status (poc_release_id, status)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: captured production statement'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_release_unit
                (
                    id                   bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create           datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    poc_release_stmt_id  bigint        NOT NULL,
                    stmt_index           int           NOT NULL,
                    sql_text             longtext      NOT NULL,
                    sql_hash             varchar(64)   NOT NULL,
                    ddl                  tinyint       NOT NULL DEFAULT 1,
                    skip_reason          varchar(64)   NULL,
                    status               varchar(16)   NOT NULL DEFAULT 'PENDING',
                    error                varchar(2048) NULL,
                    executed_at          datetime      NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_release_unit (poc_release_stmt_id, stmt_index),
                    KEY idx_poc_release_unit_status (poc_release_stmt_id, status)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: split statement unit'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_release_unit_target
                (
                    id             bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create     datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    unit_id        bigint        NOT NULL,
                    binding_id     bigint        NOT NULL,
                    target_ds_id   bigint        NOT NULL,
                    target_db_name varchar(127)  NOT NULL,
                    status         varchar(16)   NOT NULL DEFAULT 'PENDING',
                    error          varchar(2048) NULL,
                    executed_at    datetime      NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_unit_target (unit_id, binding_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: per-target execution ledger'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_patrol_run
                (
                    id              bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    primary_uid     varchar(127)  NOT NULL,
                    trigger_type    varchar(16)   NOT NULL,
                    status          varchar(16)   NOT NULL,
                    bindings_total  int           NOT NULL DEFAULT 0,
                    bindings_done   int           NOT NULL DEFAULT 0,
                    unexplained_count int         NOT NULL DEFAULT 0,
                    error           varchar(2048) NULL,
                    started_at      datetime      NULL,
                    finished_at     datetime      NULL,
                    PRIMARY KEY (id),
                    KEY idx_poc_patrol_run_primary (primary_uid, id),
                    KEY idx_poc_patrol_run_status (primary_uid, status)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: PROD->POC patrol run'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_patrol_item
                (
                    id             bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create     datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    run_id         bigint        NOT NULL,
                    primary_uid    varchar(127)  NOT NULL,
                    binding_id     bigint        NOT NULL,
                    logical_db_id  bigint        NOT NULL,
                    prod_ds_id     bigint        NOT NULL,
                    prod_db_name   varchar(127)  NOT NULL,
                    target_ds_id   bigint        NOT NULL,
                    target_db_name varchar(127)  NOT NULL,
                    table_name     varchar(127)  NOT NULL,
                    diff_class     varchar(16)   NOT NULL,
                    explain_class  varchar(16)   NOT NULL,
                    explain_ref    varchar(127)  NULL,
                    detail_json    longtext      NULL,
                    align_sql      longtext      NULL,
                    PRIMARY KEY (id),
                    KEY idx_poc_patrol_item_run (run_id),
                    KEY idx_poc_patrol_item_explain (run_id, explain_class)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: patrol diff item'
                """);
    }
}