package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

/** Apply the agreed ordinary SQL limit to existing installations as well as new ones. */
public class V202611080002__sql_execution_concurrency extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            UPDATE dm_sys_user_conf SET config_value = '15'
            WHERE uid = '9999999999999999' AND config_name = 'sqlExecutionConcurrency'
            """, """
            INSERT INTO dm_sys_user_conf (uid, config_name, config_value)
            SELECT '9999999999999999', 'sqlExecutionConcurrency', '15'
            WHERE NOT EXISTS (
                SELECT 1 FROM dm_sys_user_conf
                WHERE uid = '9999999999999999' AND config_name = 'sqlExecutionConcurrency'
            )
            """);
    }
}
