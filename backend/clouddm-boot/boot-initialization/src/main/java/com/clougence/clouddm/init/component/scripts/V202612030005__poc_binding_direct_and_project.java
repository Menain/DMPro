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
 * POC bindings become direct source→target pairs (no logical-database layer), and POC tickets
 * remember the owning project.
 * <p>
 * The logical-database registry added extra indirection without adding a matching rule: the
 * capture hook only needs "production ds/db → POC ds/db" to decide whether a statement belongs to
 * a project group's ticket. Department-specific conditions (project group) come from the
 * production release, not from the mapping. The old tables/columns are dropped.
 */
public class V202612030005__poc_binding_direct_and_project extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                DELETE FROM dm_poc_sync_binding
                WHERE id NOT IN (
                    SELECT keep_id FROM (
                        SELECT MIN(id) AS keep_id
                        FROM dm_poc_sync_binding
                        GROUP BY primary_uid, source_ds_id, source_db_name, target_ds_id, target_db_name
                    ) k
                )
                """, """
                DELETE FROM dm_poc_release_unit_target
                WHERE unit_id IN (
                    SELECT id FROM dm_poc_release_unit
                    WHERE poc_release_stmt_id NOT IN (
                        SELECT keep_id FROM (
                            SELECT MIN(id) AS keep_id
                            FROM dm_poc_release_stmt
                            GROUP BY release_stmt_id, revision
                        ) k
                    )
                )
                """, """
                DELETE FROM dm_poc_release_unit
                WHERE poc_release_stmt_id NOT IN (
                    SELECT keep_id FROM (
                        SELECT MIN(id) AS keep_id
                        FROM dm_poc_release_stmt
                        GROUP BY release_stmt_id, revision
                    ) k
                )
                """, """
                DELETE FROM dm_poc_release_stmt
                WHERE id NOT IN (
                    SELECT keep_id FROM (
                        SELECT MIN(id) AS keep_id
                        FROM dm_poc_release_stmt
                        GROUP BY release_stmt_id, revision
                    ) k
                )
                """, """
                ALTER TABLE dm_poc_release
                    ADD COLUMN project_id bigint NULL AFTER primary_uid,
                    ADD COLUMN project_name varchar(127) NULL AFTER project_id
                """, """
                ALTER TABLE dm_poc_sync_binding
                    DROP INDEX uk_poc_binding_target,
                    DROP INDEX idx_poc_binding_logical,
                    DROP COLUMN logical_db_id,
                    ADD UNIQUE KEY uk_poc_binding_source_target
                        (primary_uid, source_ds_id, source_db_name, target_ds_id, target_db_name)
                """, """
                ALTER TABLE dm_poc_release_stmt
                    DROP INDEX uk_poc_release_stmt_src,
                    DROP COLUMN logical_db_id,
                    ADD UNIQUE KEY uk_poc_release_stmt_src (release_stmt_id, revision)
                """, """
                ALTER TABLE dm_poc_patrol_item
                    DROP COLUMN logical_db_id
                """, """
                DROP TABLE IF EXISTS dm_poc_sync_logical_db
                """);
    }
}