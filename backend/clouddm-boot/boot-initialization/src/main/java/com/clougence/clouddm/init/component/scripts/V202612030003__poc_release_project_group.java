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
 * POC releases are now created per project group by the production execution hook instead of by a
 * weekly timer. {@code active_key} carries the tenant + project group while the ticket is open
 * (COLLECTING) and is cleared when execution starts; its unique index enforces one open ticket
 * per group without a partial-index feature.
 */
public class V202612030003__poc_release_project_group extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_poc_release
                    ADD COLUMN project_group_id bigint NULL,
                    ADD COLUMN project_group_name varchar(127) NULL,
                    ADD COLUMN active_key varchar(255) NULL
                """, """
                ALTER TABLE dm_poc_release
                    MODIFY COLUMN period_start datetime NULL,
                    MODIFY COLUMN period_end datetime NULL
                """, """
                ALTER TABLE dm_poc_release
                    ADD UNIQUE KEY uk_poc_release_active (active_key)
                """);
    }
}