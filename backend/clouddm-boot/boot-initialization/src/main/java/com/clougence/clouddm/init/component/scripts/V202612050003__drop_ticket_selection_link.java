package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** The 43-char ticket selection link is retired; the 16-char public token replaces it. */
public class V202612050003__drop_ticket_selection_link extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("DROP TABLE IF EXISTS dm_ticket_selection_link");
    }
}