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
 * POC release statement: revision tracking and manual-operation audit.
 * <p>
 * A production statement may be revised and executed again after its POC copy already succeeded.
 * Each distinct SQL hash then becomes a new captured row ({@code revision + 1}) so the revision is
 * collected into the project group's next open ticket instead of being silently dropped. Rows also
 * carry who manually marked/applied/ignored them and why.
 */
public class V202612030004__poc_release_stmt_revision extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_poc_release_stmt
                    ADD COLUMN revision int NOT NULL DEFAULT 1 AFTER sql_hash,
                    ADD COLUMN remark varchar(500) NULL AFTER error,
                    ADD COLUMN operated_by varchar(64) NULL AFTER remark
                """, """
                ALTER TABLE dm_poc_release_stmt
                    DROP INDEX uk_poc_release_stmt_src,
                    ADD UNIQUE KEY uk_poc_release_stmt_src (release_stmt_id, logical_db_id, revision)
                """);
    }
}