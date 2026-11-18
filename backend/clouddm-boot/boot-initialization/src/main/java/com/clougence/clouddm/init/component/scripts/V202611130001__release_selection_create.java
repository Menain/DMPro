package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611130001__release_selection_create extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            CREATE TABLE IF NOT EXISTS dm_release_selection_create (
                request_key varchar(64) NOT NULL,
                primary_uid varchar(36) NOT NULL,
                external_flow_id varchar(256) NOT NULL,
                token_hash varchar(64) NOT NULL,
                request_hash varchar(64) NOT NULL,
                release_id bigint DEFAULT NULL,
                approval_id bigint DEFAULT NULL,
                release_no varchar(128) DEFAULT NULL,
                source_ticket_ids_json text DEFAULT NULL,
                gmt_create datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                PRIMARY KEY (request_key),
                UNIQUE KEY uk_release_selection_release (release_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """);
    }
}
