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
 * Carry the governed pair's optional schema onto the production release statement, so the
 * schema diff can address a table as env → instance → catalog → schema (PostgreSQL).
 * Empty string keeps MySQL-family releases at the previous three-level lookup.
 */
public class V202612060002__release_stmt_schema extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_prod_release_stmt ADD COLUMN prod_schema_name varchar(127) NOT NULL DEFAULT '' AFTER prod_db_name");
    }
}