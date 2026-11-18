package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Existing mappings are assigned explicitly; legacy service labels do not identify projects. */
public class V202611080001__db_pair_project_ownership extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            ALTER TABLE dm_db_pair
                ADD COLUMN project_id bigint NULL,
                ADD COLUMN project_group_id bigint NULL,
                ADD INDEX idx_db_pair_project_group (project_id, project_group_id)
            """);
    }
}
