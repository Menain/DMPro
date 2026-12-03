package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Patrol items carry the DDL that aligns the PRE side to the PROD side (generated at run time). */
public class V202611220001__patrol_item_align_sql extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("ALTER TABLE dm_gov_schema_patrol_item ADD COLUMN ddl_sql mediumtext NULL");
    }
}
