package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Stable three-day expiry for a release approval round, reused by outbound retries. */
public class V202611030001__release_public_link_expiry extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_approval ADD COLUMN public_link_expires_at datetime NULL
                """, """
                CREATE TABLE IF NOT EXISTS dm_release_public_token
                (
                    token_hash  varchar(64) NOT NULL,
                    primary_uid varchar(127) NOT NULL,
                    release_id  bigint NULL,
                    expire_at   datetime NOT NULL,
                    gmt_create  datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (token_hash),
                    KEY idx_release_public_token_release (release_id)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
                """);
    }
}
