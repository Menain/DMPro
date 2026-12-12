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
 * Production table-structure archive, produced by the weekly schema patrol.
 * <p>
 * Tables:
 * - dm_gov_schema_archive_run: one row per archive batch (one batch per patrol run).
 *   status lifecycle: RUNNING -> DONE / PARTIAL / FAILED / CANCELLED.
 * - dm_gov_schema_archive_item: one row per (batch, pair, prod table), holding the
 *   canonical structure JSON, the generated CREATE TABLE text and its fingerprint.
 * <p>
 * The archive is deliberately independent of patrol-run retention
 * (govSchemaPatrolKeepRuns): patrol runs are operational history, while these rows
 * are the long-term audit record of what the production structure looked like.
 * Nothing deletes them automatically.
 * <p>
 * Pure addition; no existing tables or historical migrations are touched.
 * safeExecute ignores error codes 1050/1054/1060/1061/1062/1072/1091/1146.
 */
public class V202612050001__prod_schema_archive extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                CREATE TABLE IF NOT EXISTS dm_gov_schema_archive_run
                (
                    id              bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    patrol_run_id   bigint        NOT NULL,
                    snapshot_date   date          NOT NULL,
                    trigger_type    varchar(16)   NOT NULL,
                    status          varchar(16)   NOT NULL,
                    pairs_total     int           NOT NULL DEFAULT 0,
                    pairs_done      int           NOT NULL DEFAULT 0,
                    tables_archived int           NOT NULL DEFAULT 0,
                    error           varchar(1024) NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_archive_run_patrol (patrol_run_id),
                    KEY idx_archive_run_date (snapshot_date)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """, """
                CREATE TABLE IF NOT EXISTS dm_gov_schema_archive_item
                (
                    id              bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    archive_run_id  bigint       NOT NULL,
                    snapshot_date   date         NOT NULL,
                    pair_id         bigint       NOT NULL,
                    prod_ds_id      bigint       NOT NULL,
                    prod_db_name    varchar(192) NOT NULL,
                    table_name      varchar(192) NOT NULL,
                    capture_status  varchar(16)  NOT NULL,
                    capture_error   varchar(512) NULL,
                    structure_json  longtext     NULL,
                    ddl_sql         mediumtext   NULL,
                    fingerprint     varchar(64)  NULL,
                    PRIMARY KEY (id),
                    KEY idx_archive_item_run (archive_run_id),
                    KEY idx_archive_item_pair (pair_id, snapshot_date),
                    KEY idx_archive_item_table (table_name)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """);
    }
}
