package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Allows the same selection preview token to be used by subsequent flows after source revalidation. */
public class V202611130002__release_selection_token_reuse extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_release_selection_create DROP INDEX uk_release_selection_token");
    }
}
