/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.dsfamily.execute;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.sql.Connection;

import org.junit.jupiter.api.Test;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.sdk.execute.resource.DsResourceManager;
import com.clougence.clouddm.sdk.execute.session.Session;
import com.clougence.clouddm.sdk.execute.session.SessionContextDTO;
import com.clougence.drivers.DsObject;

/**
 * Pins the worker-side session/database binding added for PG governance jobs: the job's
 * context (parsed from levels) must override the datasource's own default database before
 * the connection is requested, otherwise a PG job for {@code app_db} connects to the
 * datasource default {@code postgres} and lands in the wrong database.
 */
public class RdbSessionFactorySessionDatabaseTest {

    @Test
    public void bindsConnectionToSessionCatalogAndSchema() throws Exception {
        TestConfig config = new TestConfig();
        config.setDefaultCatalog("postgres");
        config.setDefaultSchema("default_schema");

        SessionContextDTO ctx = new SessionContextDTO();
        ctx.setRdbCatalog("app_db");
        ctx.setRdbSchema("app_schema");

        new TestFactory().createSession(resourceManager(), config, ctx);

        assertEquals("app_db", config.getDefaultCatalog());
        assertEquals("app_schema", config.getDefaultSchema());
    }

    @Test
    public void blankContextLeavesConfiguredDefaults() throws Exception {
        TestConfig config = new TestConfig();
        config.setDefaultCatalog("postgres");
        config.setDefaultSchema("default_schema");

        new TestFactory().createSession(resourceManager(), config, new SessionContextDTO());

        assertEquals("postgres", config.getDefaultCatalog());
        assertEquals("default_schema", config.getDefaultSchema());
    }

    @Test
    public void familyWithoutTheFieldKeepsItsOwnRouting() {
        NoDbFieldsConfig config = new NoDbFieldsConfig();
        SessionContextDTO ctx = new SessionContextDTO();
        ctx.setRdbCatalog("app_db");
        ctx.setRdbSchema("app_schema");

        assertDoesNotThrow(() -> new NoDbFieldsFactory().createSession(resourceManager(), config, ctx));
    }

    private static DsResourceManager resourceManager() {
        return (DsResourceManager) Proxy.newProxyInstance(RdbSessionFactorySessionDatabaseTest.class.getClassLoader(),
            new Class[] { DsResourceManager.class }, (proxy, method, args) -> null);
    }

    @lombok.Getter
    @lombok.Setter
    static class TestConfig extends DataSourceConfig {

        private String defaultCatalog;
        private String defaultSchema;
    }

    static class NoDbFieldsConfig extends DataSourceConfig {
    }

    static class TestFactory extends RdbSessionFactory<TestConfig> {

        @Override
        protected Session newSession(TestConfig dsConfig, SessionContextDTO contextDTO, DsObject<Connection> dsObject,
                                     DsResourceManager ownerRM) {
            return null;
        }
    }

    static class NoDbFieldsFactory extends RdbSessionFactory<NoDbFieldsConfig> {

        @Override
        protected Session newSession(NoDbFieldsConfig dsConfig, SessionContextDTO contextDTO, DsObject<Connection> dsObject,
                                     DsResourceManager ownerRM) {
            return null;
        }
    }
}