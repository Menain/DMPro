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
package com.clougence.clouddm.console.web.component.governance;

import static org.junit.Assert.*;

import org.junit.Test;

import com.clougence.clouddm.base.metadata.ds.DataSourceType;

/**
 * Pins the governance dialect whitelist: MySQL-family plugins stay on the existing
 * snapshot/fingerprint/DDL path, PostgreSQL-family plugins must be reported as
 * unsupported rather than silently compared with MySQL assumptions.
 */
public class SchemaDialectSupportTest {

    @Test
    public void mysqlFamily_staysSupported() {
        for (DataSourceType type : new DataSourceType[] { DataSourceType.MySQL, DataSourceType.MariaDB,
                                                          DataSourceType.TiDB, DataSourceType.Doris,
                                                          DataSourceType.StarRocks, DataSourceType.OceanBase,
                                                          DataSourceType.PolarDbMySQL, DataSourceType.PolarDbX,
                                                          DataSourceType.KingbaseESMySQL, DataSourceType.AdbForMySQL }) {
            assertTrue(type.name(), SchemaDialectSupport.isMysqlFamily(type));
            assertTrue(type.name(), SchemaDialectSupport.supportsAlignment(type));
            assertNull(type.name(), SchemaDialectSupport.alignmentUnsupportedReason(type, type));
        }
    }

    @Test
    public void postgresFamily_fingerprintAndAlignmentSupported() {
        for (DataSourceType type : new DataSourceType[] { DataSourceType.PostgreSQL, DataSourceType.PolarDBPg,
                                                          DataSourceType.Greenplum, DataSourceType.GaussDB,
                                                          DataSourceType.KingbaseESPostgreSQL }) {
            assertFalse(type.name(), SchemaDialectSupport.isMysqlFamily(type));
            assertTrue(type.name(), SchemaDialectSupport.isPostgresFamily(type));
            assertTrue(type.name(), SchemaDialectSupport.supportsSchemaFingerprint(type));
            assertTrue(type.name(), SchemaDialectSupport.supportsAlignment(type));
            assertNull(type.name(), SchemaDialectSupport.alignmentUnsupportedReason(type, type));
        }
    }

    @Test
    public void mixedFamilies_cannotBeAligned() {
        String reason = SchemaDialectSupport.alignmentUnsupportedReason(DataSourceType.MySQL,
            DataSourceType.PostgreSQL);
        assertNotNull(reason);
        assertTrue(reason, reason.contains("different database families"));
    }

    @Test
    public void otherDialects_stayUnsupported() {
        for (DataSourceType type : new DataSourceType[] { DataSourceType.Oracle, DataSourceType.SQLServer,
                                                          DataSourceType.Dameng }) {
            assertFalse(type.name(), SchemaDialectSupport.supportsSchemaFingerprint(type));
            assertFalse(type.name(), SchemaDialectSupport.supportsAlignment(type));
            assertNotNull(type.name(), SchemaDialectSupport.alignmentUnsupportedReason(type, type));
        }
    }

    @Test
    public void nullType_keepsLegacyBehavior() {
        assertTrue(SchemaDialectSupport.isMysqlFamily(null));
        assertNull(SchemaDialectSupport.alignmentUnsupportedReason(null, null));
    }
}