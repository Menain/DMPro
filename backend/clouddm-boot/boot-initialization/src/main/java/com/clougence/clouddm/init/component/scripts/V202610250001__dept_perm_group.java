/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/**
 * DingTalk department → permission-group mapping (task 10-25-dept-permgroup-mapping, design §2):
 * two new metadata tables, pure addition — no existing table or historical migration is touched.
 * <p>
 * dm_dingtalk_dept — the passively precipitated department dictionary: upserted on every OIDC
 * callback login (design §5, new AND existing users), keyed by (creator_uid, dept_id); dept_name
 * holds the most recently observed NON-NULL name (service-side COALESCE — an observation without
 * a name never erases a previously precipitated one), last_seen the latest observation time.
 * Organizational information only (privacy red line R11 — no personal fields ever land here).
 * <p>
 * dm_perm_group_dept — the many-to-many permission-group ↔ DingTalk-department binding maintained
 * from the group create/edit forms (design §6, manual-ID compatible: a binding row does NOT
 * require a dictionary row). The first-provision match query (creator_uid = ? AND dept_id IN (…))
 * is served by idx_tenant_dept; uk_group_dept gives binding-diff idempotency.
 * <p>
 * MySQL single dialect (the platform metadata DB is MySQL-only — MdsDatabaseType extends
 * MySQLDatabaseType; no PG metadata precedent exists in the repo). safeExecute ignores error code
 * 1050 (table exists) + CREATE TABLE IF NOT EXISTS — re-run safe.
 * Rollback = DROP TABLE dm_dingtalk_dept, dm_perm_group_dept (transparent — rolled-back binaries
 * never read them; the tables are inert without the feature code).
 */
public class V202610250001__dept_perm_group extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                CREATE TABLE IF NOT EXISTS dm_dingtalk_dept
                (
                    id           bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    creator_uid  varchar(127) NOT NULL,
                    dept_id      varchar(64)  NOT NULL,
                    dept_name    varchar(256) NULL,
                    last_seen    datetime     NOT NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_tenant_dept (creator_uid, dept_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """, """
                CREATE TABLE IF NOT EXISTS dm_perm_group_dept
                (
                    id           bigint       NOT NULL AUTO_INCREMENT,
                    gmt_create   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    creator_uid  varchar(127) NOT NULL,
                    group_id     bigint       NOT NULL,
                    dept_id      varchar(64)  NOT NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_group_dept (group_id, dept_id),
                    KEY idx_tenant_dept (creator_uid, dept_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """);
    }
}
