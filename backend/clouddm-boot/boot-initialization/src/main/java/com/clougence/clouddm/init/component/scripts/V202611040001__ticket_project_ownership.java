package com.clougence.clouddm.init.component.scripts;

import java.util.List;
import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611040001__ticket_project_ownership extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of("""
            CREATE TABLE IF NOT EXISTS dm_gov_project (
                id bigint NOT NULL AUTO_INCREMENT,
                code varchar(64) NOT NULL,
                name varchar(128) NOT NULL,
                enabled tinyint(1) NOT NULL DEFAULT 1,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                PRIMARY KEY (id), UNIQUE KEY uk_gov_project_code (code), UNIQUE KEY uk_gov_project_name (name)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """, """
            INSERT INTO dm_gov_project (code, name) VALUES ('LINGQI', '灵启项目'), ('MEMORY_SCIENCE', '记忆科学项目')
            """, """
            CREATE TABLE IF NOT EXISTS dm_gov_project_group (
                id bigint NOT NULL AUTO_INCREMENT,
                project_id bigint NOT NULL,
                code varchar(64) NOT NULL,
                name varchar(128) NOT NULL,
                enabled tinyint(1) NOT NULL DEFAULT 1,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                PRIMARY KEY (id), UNIQUE KEY uk_gov_group_code (project_id, code), UNIQUE KEY uk_gov_group_name (project_id, name)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """, "ALTER TABLE dm_approval ADD COLUMN project_group_id bigint NULL, ADD INDEX idx_approval_project_group (project_group_id)",
            """
            ALTER TABLE dm_prod_release
                ADD COLUMN project_id bigint NULL,
                ADD COLUMN project_name varchar(128) NULL,
                ADD COLUMN project_group_id bigint NULL,
                ADD COLUMN project_group_name varchar(128) NULL
            """, """
            CREATE TABLE IF NOT EXISTS dm_gov_ownership_audit (
                id bigint NOT NULL AUTO_INCREMENT,
                ticket_id bigint NOT NULL,
                actor_uid varchar(127) NOT NULL,
                before_ownership longtext NULL,
                after_ownership longtext NOT NULL,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                PRIMARY KEY (id), KEY idx_ownership_audit_ticket (ticket_id, id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """);
    }
}
