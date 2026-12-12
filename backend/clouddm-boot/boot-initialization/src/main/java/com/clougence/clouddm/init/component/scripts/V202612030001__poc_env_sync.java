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
 * Standalone POC environment DDL sync feature (independent of the ticket / release governance tables).
 * <p>
 * Four tables:
 * <ul>
 *   <li>{@code dm_poc_sync_logical_db} — tenant-scoped logical database registry.</li>
 *   <li>{@code dm_poc_sync_binding} — source (PROD ds/db) to target (POC ds/db) binding, with the
 *       release-id baseline so a new binding never replays history.</li>
 *   <li>{@code dm_poc_sync_task} — one sync run (manual / openapi / scheduled) per binding.</li>
 *   <li>{@code dm_poc_sync_stmt} — statement-level ledger; the unique key is the idempotence key.</li>
 * </ul>
 * Pure addition; no existing tables, mappers or services are modified.
 * safeExecute ignores error codes 1050/1054/1060/1061/1062/1072/1091/1146.
 */
public class V202612030001__poc_env_sync extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                CREATE TABLE IF NOT EXISTS dm_poc_sync_logical_db
                (
                    id            bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create    datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified  datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    primary_uid   varchar(127) NOT NULL,
                    project_id    bigint       NULL,
                    logical_name  varchar(127) NOT NULL,
                    description   varchar(512) NULL,
                    status        varchar(16)  NOT NULL DEFAULT 'ENABLED',
                    creator_uid   varchar(127) NOT NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_logical_name (primary_uid, logical_name),
                    KEY idx_poc_logical_project (project_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: logical database registry'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_sync_binding
                (
                    id                  bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create          datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified        datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    logical_db_id       bigint       NOT NULL,
                    primary_uid         varchar(127) NOT NULL,
                    source_ds_id        bigint       NOT NULL,
                    source_db_name      varchar(127) NOT NULL,
                    target_ds_id        bigint       NOT NULL,
                    target_db_name      varchar(127) NOT NULL,
                    baseline_release_id bigint       NOT NULL DEFAULT 0,
                    status              varchar(16)  NOT NULL DEFAULT 'ENABLED',
                    remark              varchar(512) NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_binding_target (logical_db_id, target_ds_id, target_db_name),
                    KEY idx_poc_binding_primary (primary_uid),
                    KEY idx_poc_binding_logical (logical_db_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: source->target binding'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_sync_task
                (
                    id           bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    binding_id   bigint        NOT NULL,
                    primary_uid  varchar(127)  NOT NULL,
                    trigger_type varchar(16)   NOT NULL,
                    triggered_by varchar(127)  NOT NULL,
                    status       varchar(16)   NOT NULL,
                    total_stmt   int           NOT NULL DEFAULT 0,
                    succeeded    int           NOT NULL DEFAULT 0,
                    failed       int           NOT NULL DEFAULT 0,
                    skipped      int           NOT NULL DEFAULT 0,
                    error        varchar(1024) NULL,
                    started_at   datetime      NULL,
                    finished_at  datetime      NULL,
                    PRIMARY KEY (id),
                    KEY idx_poc_task_binding (binding_id, status),
                    KEY idx_poc_task_primary (primary_uid)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: one run per binding'
                """, """
                CREATE TABLE IF NOT EXISTS dm_poc_sync_stmt
                (
                    id              bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    binding_id      bigint        NOT NULL,
                    task_id         bigint        NULL,
                    release_id      bigint        NOT NULL,
                    release_stmt_id bigint        NOT NULL,
                    stmt_index      int           NOT NULL,
                    sql_text        longtext      NOT NULL,
                    sql_hash        varchar(64)   NOT NULL,
                    status          varchar(16)   NOT NULL,
                    skip_reason     varchar(64)   NULL,
                    error           varchar(2048) NULL,
                    executed_at     datetime      NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_poc_sync_stmt (binding_id, release_stmt_id, stmt_index),
                    KEY idx_poc_stmt_binding_status (binding_id, status),
                    KEY idx_poc_stmt_task (task_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'POC env sync: statement ledger'
                """);
    }
}