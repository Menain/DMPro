package com.clougence.clouddm.init.component.scripts;

import java.util.List;

import com.clougence.clouddm.init.component.flyway.AbstractUpgradeJavaMigration;

public class V202611050001__sql_execution_units extends AbstractUpgradeJavaMigration {
    @Override
    public List<String> collectScript() {
        return List.of(
            "ALTER TABLE dm_ticket_db_stmt ADD COLUMN execution_model_version int NULL",
            """
            CREATE TABLE IF NOT EXISTS dm_sql_execution_plan (
                id bigint NOT NULL AUTO_INCREMENT,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                scope_key varchar(128) COLLATE utf8mb4_bin NOT NULL,
                execution_scope varchar(16) NOT NULL,
                source_group_id bigint NOT NULL,
                ds_id bigint NOT NULL,
                db_name varchar(512) NOT NULL,
                revision int NOT NULL,
                plan_json longtext NOT NULL,
                state_json longtext NOT NULL,
                status varchar(32) NOT NULL,
                active_attempt_id varchar(64) COLLATE utf8mb4_bin NULL,
                sql_hash varchar(64) NOT NULL,
                full_sql longtext NOT NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_sql_execution_scope (scope_key),
                KEY idx_sql_execution_source (source_group_id, execution_scope),
                KEY idx_sql_execution_status (status)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """,
            """
            CREATE TABLE IF NOT EXISTS dm_sql_execution_revision (
                id bigint NOT NULL AUTO_INCREMENT,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                plan_id bigint NOT NULL,
                revision int NOT NULL,
                plan_json longtext NOT NULL,
                full_sql longtext NOT NULL,
                sql_hash varchar(64) NOT NULL,
                operator_uid varchar(127) NOT NULL,
                reason varchar(2048) NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_sql_execution_revision (plan_id, revision)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """,
            """
            CREATE TABLE IF NOT EXISTS dm_sql_execution_attempt (
                id bigint NOT NULL AUTO_INCREMENT,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                attempt_id varchar(64) COLLATE utf8mb4_bin NOT NULL,
                plan_id bigint NOT NULL,
                revision int NOT NULL,
                job_id bigint NOT NULL,
                worker_seq_number varchar(127) COLLATE utf8mb4_bin NULL,
                status varchar(32) NOT NULL,
                current_unit_id varchar(64) COLLATE utf8mb4_bin NULL,
                current_unit_version int NULL,
                unit_results_json longtext NULL,
                started_at datetime NULL,
                finished_at datetime NULL,
                operator_uid varchar(127) NOT NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_sql_execution_attempt (attempt_id),
                UNIQUE KEY uk_sql_execution_job (job_id),
                KEY idx_sql_execution_attempt_plan (plan_id, id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """,
            """
            CREATE TABLE IF NOT EXISTS dm_sql_execution_verification (
                id bigint NOT NULL AUTO_INCREMENT,
                gmt_create datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
                gmt_modified datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                plan_id bigint NOT NULL,
                revision int NOT NULL,
                attempt_id varchar(64) COLLATE utf8mb4_bin NOT NULL,
                unit_id varchar(64) COLLATE utf8mb4_bin NOT NULL,
                decision varchar(32) NOT NULL,
                operator_uid varchar(127) NOT NULL,
                reason varchar(2048) NOT NULL,
                PRIMARY KEY (id),
                KEY idx_sql_execution_verification_plan (plan_id, id)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
            """);
    }
}
