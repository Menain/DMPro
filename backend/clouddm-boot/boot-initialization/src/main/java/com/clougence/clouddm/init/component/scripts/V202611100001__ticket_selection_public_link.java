package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611100001__ticket_selection_public_link extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            CREATE TABLE IF NOT EXISTS dm_ticket_selection_link (
                selection_hash varchar(64) NOT NULL,
                primary_uid varchar(36) NOT NULL,
                ticket_ids_json text NOT NULL,
                token_hash varchar(64) NOT NULL,
                token_cipher varchar(512) NOT NULL,
                expire_at datetime(3) NOT NULL,
                PRIMARY KEY (selection_hash),
                UNIQUE KEY uk_ticket_selection_token (token_hash),
                KEY idx_ticket_selection_expiry (expire_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """);
    }
}
