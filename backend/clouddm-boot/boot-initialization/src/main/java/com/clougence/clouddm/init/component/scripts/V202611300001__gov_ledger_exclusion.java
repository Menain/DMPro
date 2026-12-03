/*
 * Copyright 2026 杭州开云集致科技有限公司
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
 * Administrator-driven exclusion of a ticket from the change ledger.
 * <p>
 * The ledger is a computed projection (two admission branches over dm_approval +
 * dm_ticket_db_stmt), so a ticket that was executed on PROD out-of-band still qualifies
 * and could be merged into a release and replayed a second time. This table records an
 * explicit, auditable, revocable decision to stop offering that ticket for release merge.
 * <p>
 * Consumed by both surfaces that must agree: {@code GovLedgerServiceImpl.list} filters
 * revoked=0 rows out of the ledger projection, and {@code ProdReleaseServiceImpl.collectSourceEntries}
 * rejects them — hiding the row alone would leave the merge API reachable by ticket id.
 * <p>
 * One row per ticket (uk_ticket). Restore flips revoked to 1 and keeps the history instead
 * of deleting it; re-excluding the same ticket revives that row.
 * <p>
 * Pure addition; no existing tables or historical migrations are touched.
 * safeExecute ignores error codes 1050/1054/1060/1061/1062/1072/1091/1146.
 */
public class V202611300001__gov_ledger_exclusion extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                CREATE TABLE IF NOT EXISTS dm_gov_ledger_exclusion
                (
                    id              bigint        NOT NULL AUTO_INCREMENT,
                    gmt_create      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    gmt_modified    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    ticket_id       bigint        NOT NULL,
                    primary_uid     varchar(127)  NOT NULL,
                    operator_uid    varchar(127)  NOT NULL,
                    reason          varchar(1024) NOT NULL,
                    revoked         tinyint       NOT NULL DEFAULT 0,
                    revoked_by      varchar(127)  NULL,
                    revoked_at      datetime      NULL,
                    revoke_reason   varchar(1024) NULL,
                    PRIMARY KEY (id),
                    UNIQUE KEY uk_ticket (ticket_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'Tickets an administrator removed from the change ledger'
                """);
    }
}
