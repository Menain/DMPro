package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611010001__ding_release_identity extends AbstractUpgradeJavaMigration {

    @Override
    public List<String> collectScript() {
        return List.of("""
                ALTER TABLE dm_auth_user ADD COLUMN dingtalk_user_id varchar(128) NULL
                """, """
                ALTER TABLE dm_auth_user ADD COLUMN dingtalk_dept_id varchar(64) NULL
                """, """
                ALTER TABLE dm_auth_csrf_token ADD COLUMN dingtalk_user_id varchar(128) NULL
                """);
    }
}
