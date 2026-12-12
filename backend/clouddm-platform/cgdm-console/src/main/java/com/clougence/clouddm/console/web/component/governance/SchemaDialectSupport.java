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
package com.clougence.clouddm.console.web.component.governance;

import java.util.EnumSet;
import java.util.Set;

import com.clougence.clouddm.base.metadata.ds.DataSourceType;

/**
 * Which data sources the structure-governance chain (patrol, pre-release snapshot,
 * release diff/precheck, alignment SQL, archive DDL) can currently reason about.
 * <p>
 * Two capabilities are tracked separately:
 * <ul>
 *   <li><b>Schema fingerprint</b> — MySQL-family plugins use the original MySQL attribute
 *       model; PostgreSQL-family plugins (shared {@code dsc-common-postgres} metadata
 *       provider) use a PG-shaped block that captures identity/generated columns and
 *       column collation. Both are snapshot- and diff-capable.</li>
 *   <li><b>Alignment DDL</b> — MySQL-family renders through {@link SchemaAlignSqlBuilder},
 *       PostgreSQL-family through {@link SchemaAlignSqlBuilderPg}; other dialects get an
 *       explicit reason and the patrol stores an {@code -- [UNSUPPORTED]} comment.</li>
 * </ul>
 * Data sources outside both families must not be silently compared or rendered.
 * <p>
 * The whitelist is deliberately explicit: a new compatible plugin must be added here
 * before the governance chain may claim to verify it. {@code null} keeps the legacy
 * behavior (call sites predating this guard passed no type at all).
 */
public final class SchemaDialectSupport {

    /** Plugins whose metadata attributes and DDL match what the governance chain renders. */
    private static final Set<DataSourceType> MYSQL_FAMILY = EnumSet.of( //
        DataSourceType.MySQL,            //
        DataSourceType.MariaDB,          //
        DataSourceType.TiDB,             //
        DataSourceType.Doris,            //
        DataSourceType.SelectDB,         //
        DataSourceType.StarRocks,        //
        DataSourceType.GoldenDBMySQL,    //
        DataSourceType.OceanBase,        //
        DataSourceType.PolarDbMySQL,     //
        DataSourceType.PolarDbX,         //
        DataSourceType.KingbaseESMySQL,  //
        DataSourceType.AdbForMySQL);

    /** Plugins sharing the PostgreSQL metadata provider and its attribute names. */
    private static final Set<DataSourceType> POSTGRES_FAMILY = EnumSet.of( //
        DataSourceType.PostgreSQL,        //
        DataSourceType.PolarDBPg,         //
        DataSourceType.KingbaseESPostgreSQL, //
        DataSourceType.GaussDBForOpenGauss,  //
        DataSourceType.GaussDB,           //
        DataSourceType.Greenplum,         //
        DataSourceType.Cloudberry,        //
        DataSourceType.CockroachDB,       //
        DataSourceType.Redshift,          //
        DataSourceType.Hologres);

    private SchemaDialectSupport() {
    }

    public static boolean isMysqlFamily(DataSourceType type) {
        return type == null || MYSQL_FAMILY.contains(type);
    }

    public static boolean isPostgresFamily(DataSourceType type) {
        return type != null && POSTGRES_FAMILY.contains(type);
    }

    /**
     * Whether schema snapshots and fingerprints can be captured for this dialect.
     * Alignment SQL is a narrower capability ({@link #unsupportedReason}).
     */
    public static boolean supportsSchemaFingerprint(DataSourceType type) {
        return isMysqlFamily(type) || isPostgresFamily(type);
    }

    /**
     * Whether an alignment-DDL generator exists for this dialect.
     * MySQL-family uses {@link SchemaAlignSqlBuilder}; PostgreSQL-family uses
     * {@link SchemaAlignSqlBuilderPg}.
     */
    public static boolean supportsAlignment(DataSourceType type) {
        return isMysqlFamily(type) || isPostgresFamily(type);
    }

    /**
     * Human-readable reason when the two sides cannot be aligned by a DDL script, or
     * {@code null} when both sides share a supported family.
     */
    public static String alignmentUnsupportedReason(DataSourceType left, DataSourceType right) {
        boolean leftMysql = isMysqlFamily(left);
        boolean rightMysql = isMysqlFamily(right);
        if (leftMysql && rightMysql) {
            return null;
        }
        if (isPostgresFamily(left) && isPostgresFamily(right)) {
            return null;
        }
        if (!supportsAlignment(left)) {
            return "data source type " + left + " is not supported by the alignment DDL builder (MySQL/PostgreSQL only)";
        }
        if (!supportsAlignment(right)) {
            return "data source type " + right + " is not supported by the alignment DDL builder (MySQL/PostgreSQL only)";
        }
        return "the two sides use different database families; alignment DDL cannot be generated";
    }
}