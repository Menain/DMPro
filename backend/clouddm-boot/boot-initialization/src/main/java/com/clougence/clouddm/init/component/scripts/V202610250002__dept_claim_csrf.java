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
 * R14 dept-claim carry-through columns (task 10-25-dept-permgroup-mapping, design §13.2):
 * dm_auth_csrf_token gains two NULLABLE columns so the DingTalk department claims observed on the
 * OIDC callback can travel SERVER-SIDE on the one-shot csrf token row into the completion POST
 * replay — where the first-provision auto grant happens and the access_token (the observed claim
 * source) is no longer at hand.
 * <ul>
 * <li>dept_ids varchar(1024) — the raw dingtalk_dept_ids claim value (service-side truncated to
 *     the column width before write);</li>
 * <li>dept_names varchar(2048) — the raw dingtalk_dept_names claim value (same cap rule).</li>
 * </ul>
 * Security property: the department information never passes through the browser URL/frontend —
 * it rides the same single-use, read-on-pull-delete, ~5min-TTL row as the idToken, so a client
 * cannot forge departments to obtain permission-group memberships. Existing rows stay NULL
 * (no backfill — the columns only matter for in-flight logins); every non-OIDC provider writes
 * NULL and observes zero behavior change.
 * <p>
 * Pure addition; NO historical migration is touched (V202610250001 has already executed against
 * user databases — Flyway checksum); safeExecute ignores error code 1060 (duplicate column) —
 * re-run safe. MySQL 8.0 ADD COLUMN (nullable, no default backfill) is INPLACE-online; the table
 * is tiny/churned (cleaner deletes rows older than 5 minutes).
 * Rollback = ALTER TABLE dm_auth_csrf_token DROP COLUMN dept_ids, DROP COLUMN dept_names
 * (pre-R14 binaries never read the columns).
 */
public class V202610250002__dept_claim_csrf extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_auth_csrf_token ADD COLUMN dept_ids varchar(1024) NULL
                """, """
                ALTER TABLE dm_auth_csrf_token ADD COLUMN dept_names varchar(2048) NULL
                """);
    }
}
