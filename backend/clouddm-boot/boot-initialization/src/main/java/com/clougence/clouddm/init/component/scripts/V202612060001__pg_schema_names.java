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
 * PostgreSQL addresses a table as database.schema.table, while MySQL has one namespace
 * level. Store the optional schema on the governed DB pair and the POC binding so patrol
 * can build a complete levels parameter. Empty string keeps existing MySQL rows intact.
 * <p>
 * The unique keys intentionally stay database-level: ticket/release routing and the
 * governed-pre interception look a pair/binding up by datasource + database, so allowing
 * several schemas per database would make those lookups ambiguous. One mapping carries
 * one schema until routing becomes schema-aware.
 */
public class V202612060001__pg_schema_names extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_db_pair ADD COLUMN pre_schema_name varchar(192) NOT NULL DEFAULT '' AFTER pre_db_name", "ALTER TABLE dm_db_pair ADD COLUMN prod_schema_name varchar(192) NOT NULL DEFAULT '' AFTER prod_db_name", "ALTER TABLE dm_poc_sync_binding ADD COLUMN source_schema_name varchar(127) NOT NULL DEFAULT '' AFTER source_db_name", "ALTER TABLE dm_poc_sync_binding ADD COLUMN target_schema_name varchar(127) NOT NULL DEFAULT '' AFTER target_db_name");
    }
}