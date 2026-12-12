package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/**
 * One 16-char token now serves both the ticket-selection page and the bound release page.
 * The selected ticket set is stored on the token row before a release exists, so the DingTalk
 * bridge can submit the same token and this project resolves the sources and binds it.
 */
public class V202612050002__release_token_ticket_selection extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_release_public_token
                    ADD COLUMN ticket_ids_json varchar(2048) NULL,
                    ADD COLUMN selection_hash char(64) NULL,
                    ADD UNIQUE KEY uk_release_public_token_selection (selection_hash)
                """);
    }
}