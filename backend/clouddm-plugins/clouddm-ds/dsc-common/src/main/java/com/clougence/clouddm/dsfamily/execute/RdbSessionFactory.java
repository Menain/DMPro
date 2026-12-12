/*
 * Copyright 2026 杭州城北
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
package com.clougence.clouddm.dsfamily.execute;

import java.lang.reflect.Method;
import java.sql.Connection;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.SecurityType;
import com.clougence.clouddm.base.metadata.ds.SslMode;
import com.clougence.clouddm.sdk.execute.dsconf.SslConfig;
import com.clougence.clouddm.sdk.execute.dsconf.SslFile;
import com.clougence.clouddm.sdk.execute.resource.DsResourceManager;
import com.clougence.clouddm.sdk.execute.session.Session;
import com.clougence.clouddm.sdk.execute.session.SessionContextDTO;
import com.clougence.clouddm.sdk.execute.session.SessionFactory;
import com.clougence.drivers.DsObject;
import com.clougence.utils.StringUtils;

import lombok.extern.slf4j.Slf4j;

/**
 * only for integration test
 *
 * @author mode create time is 2021/1/12
 **/
@Slf4j
public abstract class RdbSessionFactory<T extends DataSourceConfig> implements SessionFactory<T> {

    @Override
    public Session createSession(DsResourceManager resourceRM, T dsConfig, SessionContextDTO contextDTO) throws Exception {
        applySessionDatabase(dsConfig, contextDTO);

        SecurityType securityType = dsConfig.getSecurityType();
        if (securityType != null) {
            switch (securityType) {
                case NONE:
                    dsConfig.setUserName(null);
                    dsConfig.setPassword(null);
                    break;
                case ONLY_USER:
                    dsConfig.setPassword(null);
                    break;
                case ONLY_PASSWD:
                    dsConfig.setUserName(null);
                    break;
                case USER_PASSWD:
                case AK_SK:
                    break;
                default:
                    throw new UnsupportedOperationException("Unsupported security type: " + securityType);
            }
        }

        if (dsConfig.getSslMode() != null && dsConfig.getSslMode() != SslMode.DISABLED) {
            configSSL(dsConfig, resourceRM);
            validateResolvedSslConfig(dsConfig);
        }

        DsObject<Connection> dsObject = resourceRM.requestResource(dsConfig);

        try {
            return this.newSession(dsConfig, contextDTO, dsObject, resourceRM);
        } catch (Exception e) {
            if (dsObject != null) {
                dsObject.close();
            }
            throw e;
        }
    }

    protected abstract Session newSession(T dsConfig, SessionContextDTO contextDTO, DsObject<Connection> dsObject, DsResourceManager ownerRM) throws Exception;

    /**
     * Bind the connection to the session's target database/schema.
     * <p>
     * The console runs the same override when it opens an interactive session, but governance
     * jobs (auto-exec / release replay) are prepared in the console and connected here in the
     * worker from the datasource's own config. Without this, a PostgreSQL job for database
     * {@code app_db} connects to the datasource default ({@code postgres}) and
     * {@code CREATE TABLE public.t} silently lands in the wrong database.
     * <p>
     * Families expose different config fields (PG: defaultCatalog + defaultSchema, MySQL:
     * defaultSchema as the URL database), so a missing setter means "this family routes
     * elsewhere" and is skipped rather than failing the session.
     */
    private void applySessionDatabase(T dsConfig, SessionContextDTO contextDTO) {
        if (contextDTO == null) {
            return;
        }
        applyField(dsConfig, "setDefaultCatalog", contextDTO.getRdbCatalog());
        applyField(dsConfig, "setDefaultSchema", contextDTO.getRdbSchema());
    }

    private void applyField(T dsConfig, String setter, String value) {
        if (StringUtils.isBlank(value)) {
            return;
        }
        try {
            Method method = dsConfig.getClass().getMethod(setter, String.class);
            method.invoke(dsConfig, value);
        } catch (NoSuchMethodException ignored) {
            // This datasource family has no such config field — keep its own routing.
        } catch (ReflectiveOperationException e) {
            // The session still opens on the configured default; never turn a routing hint into a failure.
            log.warn("apply session database failed, setter={}, value={}", setter, value, e);
        }
    }

    protected void configSSL(T dsConfig, DsResourceManager resRM) throws Exception {
        SslConfig sslConfig = resRM.fetchSslConfig(dsConfig);
        if (sslConfig == null) {
            return;
        }

        dsConfig.setSslCaFilePath(localPath(sslConfig.getCaFile()));
        dsConfig.setSslCaFileFormat(format(sslConfig.getCaFile()));
        dsConfig.setSslClientCertFilePath(localPath(sslConfig.getClientCertFile()));
        dsConfig.setSslClientCertFileFormat(format(sslConfig.getClientCertFile()));
        dsConfig.setSslClientKeyFilePath(localPath(sslConfig.getClientKeyFile()));
        dsConfig.setSslClientKeyFileFormat(format(sslConfig.getClientKeyFile()));
    }

    private void validateResolvedSslConfig(T dsConfig) {
        switch (dsConfig.getSslMode()) {
            case CA -> requireResolvedSslFile(dsConfig.getSslCaFilePath(), "CA certificate is required.");
            case TRUSTSTORE -> requireResolvedSslFile(dsConfig.getSslCaFilePath(), "TrustStore is required.");
            case KEYSTORE_TRUSTSTORE -> {
                requireResolvedSslFile(dsConfig.getSslCaFilePath(), "TrustStore is required.");
                requireResolvedSslFile(dsConfig.getSslClientCertFilePath(), "KeyStore is required.");
            }
            case CLIENT_CERT -> {
                requireResolvedSslFile(dsConfig.getSslCaFilePath(), "CA certificate is required.");
                requireResolvedSslFile(dsConfig.getSslClientCertFilePath(), "Client certificate is required.");
                requireResolvedSslFile(dsConfig.getSslClientKeyFilePath(), "Client private key is required.");
            }
            default -> {
            }
        }
    }

    private void requireResolvedSslFile(String filePath, String errorMessage) {
        if (StringUtils.isBlank(filePath)) {
            throw new IllegalArgumentException(errorMessage);
        }
    }

    private static String localPath(SslFile sslFile) {
        if (sslFile == null || sslFile.getFile() == null) {
            return null;
        }
        return sslFile.getFile().getAbsolutePath();
    }

    private static String format(SslFile sslFile) {
        if (sslFile == null) {
            return null;
        }
        return sslFile.getFormat();
    }
}
