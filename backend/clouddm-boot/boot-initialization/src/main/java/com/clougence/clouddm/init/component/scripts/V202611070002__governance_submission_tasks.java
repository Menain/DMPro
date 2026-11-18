package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611070002__governance_submission_tasks extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            CREATE TABLE IF NOT EXISTS dm_gov_submission_task (
                id bigint NOT NULL AUTO_INCREMENT,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                task_key varchar(160) COLLATE utf8mb4_bin NOT NULL,
                kind varchar(32) NOT NULL,
                ticket_id bigint NOT NULL,
                primary_uid varchar(127) NOT NULL,
                operator_uid varchar(127) NOT NULL,
                payload longtext NOT NULL,
                status varchar(32) NOT NULL,
                claim_token varchar(64) NULL,
                lease_until datetime NULL,
                error_message varchar(2048) NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_gov_submission_key (task_key),
                KEY idx_gov_submission_due (status, lease_until),
                KEY idx_gov_submission_ticket (ticket_id, id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """);
    }
}
