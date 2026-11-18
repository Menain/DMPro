package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611110001__release_ticket_confirmation extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            ALTER TABLE dm_prod_release
                ADD COLUMN execution_mode varchar(32) NOT NULL DEFAULT 'AUTO',
                ADD COLUMN execution_ticket_order longtext NULL,
                ADD COLUMN active_ticket_id bigint NULL
            """);
    }
}
