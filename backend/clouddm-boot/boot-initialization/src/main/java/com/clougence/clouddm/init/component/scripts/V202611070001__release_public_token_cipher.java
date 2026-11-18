package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Retain encrypted tokens so outbound retries reuse the caller's original URL. */
public class V202611070001__release_public_token_cipher extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_release_public_token ADD COLUMN token_cipher varchar(1024) NULL");
    }
}
