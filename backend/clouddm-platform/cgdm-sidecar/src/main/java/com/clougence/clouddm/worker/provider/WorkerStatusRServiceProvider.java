/*
 * Copyright 2026 杭州开云集致科技有限公司
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.worker.provider;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.sidecar.status.WorkerStatusRService;
import com.clougence.clouddm.comm.RSocketApiClass;
import com.clougence.clouddm.comm.model.RSocketSendDTO;
import com.clougence.clouddm.api.sidecar.status.SqlExecutionStatsDTO;
import com.clougence.clouddm.api.sidecar.status.DatabaseLoadDTO;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.worker.component.autoexec.SqlExecutionExecutor;
import com.clougence.clouddm.worker.component.resource.OnlineDsResourceManager;
import com.clougence.drivers.DsObject;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.ResultSet;
import jakarta.annotation.Resource;

@Service
@RSocketApiClass
public class WorkerStatusRServiceProvider implements WorkerStatusRService {
    @Resource
    private SqlExecutionExecutor executionExecutor;
    @Resource
    private OnlineDsResourceManager resourceManager;

    @Override
    public Long ping(RSocketSendDTO sendDTO, Long pingEpochMs) {
        return pingEpochMs;
    }

    @Override
    public SqlExecutionStatsDTO sqlExecutionStats(RSocketSendDTO sendDTO) {
        return executionExecutor.snapshot();
    }

    @Override
    public DatabaseLoadDTO databaseLoad(RSocketSendDTO sendDTO, DataSourceConfig config) {
        DatabaseLoadDTO load = new DatabaseLoadDTO();
        load.setSampledAt(System.currentTimeMillis());
        boolean mysql = switch (config.getDataSourceType()) {
            case MySQL, MariaDB, TiDB -> true;
            default -> false;
        };
        boolean postgres = config.getDataSourceType() == com.clougence.clouddm.base.metadata.ds.DataSourceType.PostgreSQL;
        if (!mysql && !postgres) {
            load.setStatus("UNSUPPORTED");
            return load;
        }
        try (DsObject<Connection> resource = resourceManager.requestResource(config);
             Statement statement = resource.getTarget().createStatement()) {
            statement.setQueryTimeout(3);
            if (mysql) {
                try (ResultSet rows = statement.executeQuery("SHOW GLOBAL STATUS WHERE Variable_name IN ('Threads_connected','Threads_running')")) {
                    while (rows.next()) {
                        if ("Threads_connected".equalsIgnoreCase(rows.getString(1))) load.setConnections(rows.getLong(2));
                        if ("Threads_running".equalsIgnoreCase(rows.getString(1))) load.setActiveSessions(Math.max(0, rows.getLong(2) - 1));
                    }
                }
                try (ResultSet rows = statement.executeQuery("SELECT @@GLOBAL.max_connections")) {
                    if (rows.next()) load.setMaxConnections(rows.getLong(1));
                }
            } else {
                try (ResultSet rows = statement.executeQuery("SELECT count(*), count(*) FILTER (WHERE state = 'active' AND pid <> pg_backend_pid()), current_setting('max_connections')::bigint FROM pg_stat_activity WHERE backend_type = 'client backend'")) {
                    if (rows.next()) {
                        load.setConnections(rows.getLong(1));
                        load.setActiveSessions(rows.getLong(2));
                        load.setMaxConnections(rows.getLong(3));
                    }
                }
            }
            if (load.getConnections() == null || load.getActiveSessions() == null || load.getMaxConnections() == null) {
                throw new IllegalStateException("Incomplete database load sample");
            }
            load.setStatus("AVAILABLE");
        } catch (Exception e) {
            // Never expose connection strings, credentials or raw driver errors in monitoring.
            load.setStatus("UNAVAILABLE");
            load.setConnections(null);
            load.setActiveSessions(null);
            load.setMaxConnections(null);
        }
        load.setSampledAt(System.currentTimeMillis());
        return load;
    }
}
