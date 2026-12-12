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

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.clougence.adapter.postgre.PostgreAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbColumn;
import com.clougence.schema.umi.special.rdb.RdbForeignKey;
import com.clougence.schema.umi.special.rdb.RdbIndex;
import com.clougence.schema.umi.special.rdb.RdbIndexType;
import com.clougence.schema.umi.special.rdb.RdbPrimaryKey;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.special.rdb.RdbUniqueKey;
import com.clougence.schema.umi.struts.constraint.NonNull;

/**
 * Unit tests for the PostgreSQL alignment builder: type recomposition (the snapshot
 * stores format_type without modifiers), identity/generated columns, indexes,
 * and refusal of structures the snapshot cannot reproduce.
 */
public class SchemaAlignSqlBuilderPgTest {

    // ==================== fixtures ====================

    private RdbColumn column(String name, int index, String pgType) {
        RdbColumn column = new RdbColumn();
        column.setName(name);
        column.setIndex(index);
        column.setAttribute(PostgreAttributeNames.DATA_TYPE, pgType);
        column.setAttribute(PostgreAttributeNames.COLUMN_TYPE, pgType);
        return column;
    }

    private RdbTable table(String name, RdbColumn... columns) {
        RdbTable table = new RdbTable();
        table.setName(name);
        Map<String, RdbColumn> map = new LinkedHashMap<>();
        for (RdbColumn column : columns) {
            map.put(column.getName(), column);
        }
        table.setColumns(map);
        return table;
    }

    private RdbPrimaryKey pk(String name, String... columns) {
        RdbPrimaryKey pk = new RdbPrimaryKey();
        pk.setName(name);
        pk.setColumnList(List.of(columns));
        return pk;
    }

    private RdbIndex index(String name, String... columns) {
        RdbIndex index = new RdbIndex();
        index.setName(name);
        index.setType(RdbIndexType.Normal);
        index.setColumnList(List.of(columns));
        index.setAttribute(PostgreAttributeNames.INDEX_TYPE, "btree");
        return index;
    }

    // ==================== ONLY_PRE / ONLY_PROD ====================

    @Test
    public void onlyPre_quotesSchemaAndTable() {
        assertEquals("DROP TABLE IF EXISTS \"app\".\"t_user\";",
            SchemaAlignSqlBuilderPg.buildOnlyPre("app", "t_user"));
    }

    @Test
    public void onlyProd_rendersModifiersIdentityIndexesAndComments() {
        RdbColumn id = column("id", 1, "bigint");
        id.addConstraint(new NonNull());
        id.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE, "ALWAYS");
        id.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE_START, "1");
        id.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE_INCREMENTAL, "1");

        RdbColumn name = column("name", 2, "character varying");
        name.setCharLength(64L);
        name.addConstraint(new NonNull());
        name.setComment("名称");

        RdbColumn amount = column("amount", 3, "numeric");
        amount.setNumericPrecision(10);
        amount.setNumericScale(2);

        RdbColumn created = column("created", 4, "timestamp without time zone");
        created.setDatetimePrecision(6);
        created.setDefaultValue("now()");

        RdbColumn calc = column("calc", 5, "integer");
        calc.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE, "STORED");
        calc.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE_EXPRESSION, "amount + 1");

        RdbTable table = table("t_user", id, name, amount, created, calc);
        table.setComment("用户表");
        table.setPrimaryKey(pk("t_user_pkey", "id"));

        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName("uk_name");
        uk.setColumnList(List.of("name"));
        table.setUniqueKeys(List.of(uk));

        RdbIndex index = index("idx_created", "created");
        index.setAttribute(PostgreAttributeNames.INDEX_SORT_ORDER, "{\"created\":\"DESC\"}");
        table.setIndices(List.of(index));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);

        assertNotNull(sql);
        assertTrue(sql, sql.startsWith("CREATE TABLE \"app\".\"t_user\" ("));
        assertTrue(sql, sql.contains("\"id\" bigint GENERATED ALWAYS AS IDENTITY (INCREMENT BY 1 START WITH 1)"));
        assertTrue(sql, sql.contains("\"name\" character varying(64) NOT NULL"));
        assertTrue(sql, sql.contains("\"amount\" numeric(10,2)"));
        assertTrue(sql, sql.contains("\"created\" timestamp(6) without time zone DEFAULT now()"));
        assertTrue(sql, sql.contains("\"calc\" integer GENERATED ALWAYS AS (amount + 1) STORED"));
        assertTrue(sql, sql.contains("CONSTRAINT \"t_user_pkey\" PRIMARY KEY (\"id\")")
                            || sql.contains("PRIMARY KEY (\"id\")"));
        assertTrue(sql, sql.contains("CONSTRAINT \"uk_name\" UNIQUE (\"name\")"));
        assertTrue(sql, sql.contains("CREATE INDEX \"idx_created\" ON \"app\".\"t_user\" USING btree (\"created\" DESC);"));
        assertTrue(sql, sql.contains("COMMENT ON TABLE \"app\".\"t_user\" IS '用户表';"));
        assertTrue(sql, sql.contains("COMMENT ON COLUMN \"app\".\"t_user\".\"name\" IS '名称';"));
    }

    @Test
    public void onlyProd_prefersFullColumnTypeForArrays() {
        RdbColumn tags = column("tags", 1, "character varying[]");
        tags.setAttribute(PostgreAttributeNames.FULL_COLUMN_TYPE, "character varying(16)[]");
        RdbTable table = table("t_tags", tags);

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains("\"tags\" character varying(16)[]"));
    }

    @Test
    public void onlyProd_expressionAndPartialIndexes() {
        RdbColumn name = column("name", 1, "character varying");
        RdbColumn deleted = column("deleted", 2, "boolean");
        RdbTable table = table("t_user", name, deleted);
        RdbIndex expressionIndex = index("idx_lower_name", "lower(name)");
        table.setIndices(List.of(expressionIndex));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains("CREATE INDEX \"idx_lower_name\" ON \"app\".\"t_user\" USING btree (lower(name));"));

        RdbIndex partialIndex = index("idx_active_name", "name");
        partialIndex.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = false");
        table.setIndices(List.of(partialIndex));

        String partialSql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(partialSql);
        assertTrue(partialSql, partialSql.contains("USING btree (\"name\") WHERE deleted = false;"));
    }

    @Test
    public void onlyProd_rendersIncludeColumns() {
        RdbColumn name = column("name", 1, "character varying");
        RdbColumn email = column("email", 2, "character varying");
        RdbColumn id = column("id", 3, "bigint");
        RdbTable table = table("t_user", name, email, id);

        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName("uk_name");
        uk.setColumnList(List.of("name", "email"));
        uk.setAttribute(PostgreAttributeNames.INDEX_INCLUDE, "{\"name\":\"false\",\"email\":\"true\"}");
        table.setUniqueKeys(List.of(uk));

        RdbIndex index = index("idx_name", "name", "email");
        index.setAttribute(PostgreAttributeNames.INDEX_INCLUDE, "{\"name\":\"false\",\"email\":\"true\"}");
        table.setIndices(List.of(index));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains("CONSTRAINT \"uk_name\" UNIQUE (\"name\") INCLUDE (\"email\")"));
        assertTrue(sql, sql.contains("CREATE INDEX \"idx_name\" ON \"app\".\"t_user\" USING btree (\"name\") INCLUDE (\"email\");"));
    }

    @Test
    public void onlyProd_partialUniqueIndex_renderedAsCreateUniqueIndex() {
        RdbColumn name = column("name", 1, "character varying");
        RdbColumn deleted = column("deleted", 2, "boolean");
        RdbTable table = table("t_user", name, deleted);

        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName("ux_active_name");
        uk.setColumnList(List.of("name"));
        uk.setAttribute(PostgreAttributeNames.INDEX_TYPE, "btree");
        uk.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = false");
        table.setUniqueKeys(List.of(uk));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains(
            "CREATE UNIQUE INDEX \"ux_active_name\" ON \"app\".\"t_user\" USING btree (\"name\") WHERE deleted = false;"));
        assertFalse(sql, sql.contains("CONSTRAINT \"ux_active_name\""));
    }

    @Test
    public void onlyProd_primaryKeyDeferrableInitialRendered() {
        RdbColumn id = column("id", 1, "bigint");
        id.addConstraint(new NonNull());
        RdbTable table = table("t_plan", id);

        RdbPrimaryKey key = pk("t_plan_pkey", "id");
        key.setAttribute(PostgreAttributeNames.PK_CONSTRAINT_DELAY, "DEFERRABLE");
        key.setAttribute(PostgreAttributeNames.PK_CONSTRAINT_INITIAL, "INITIALLY IMMEDIATE");
        table.setPrimaryKey(key);

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains(
            "CONSTRAINT \"t_plan_pkey\" PRIMARY KEY (\"id\") DEFERRABLE INITIALLY IMMEDIATE"));
    }

    @Test
    public void onlyProd_expressionUniqueIndex_renderedAsCreateUniqueIndex() {
        RdbColumn name = column("name", 1, "character varying");
        RdbTable table = table("t_user", name);

        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName("ux_lower_name");
        uk.setColumnList(List.of("lower(name)"));
        table.setUniqueKeys(List.of(uk));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains(
            "CREATE UNIQUE INDEX \"ux_lower_name\" ON \"app\".\"t_user\" (lower(name));"));
    }

    @Test
    public void mismatch_uniqueConstraintToPartialIndex_swapsForm() {
        RdbColumn name = column("name", 1, "character varying");
        RdbColumn deleted = column("deleted", 2, "boolean");
        RdbTable pre = table("t_user", name, deleted);
        RdbUniqueKey preUk = new RdbUniqueKey();
        preUk.setName("uk_name");
        preUk.setColumnList(List.of("name"));
        pre.setUniqueKeys(List.of(preUk));

        RdbTable prod = table("t_user", name, deleted);
        RdbUniqueKey prodUk = new RdbUniqueKey();
        prodUk.setName("uk_name");
        prodUk.setColumnList(List.of("name"));
        prodUk.setAttribute(PostgreAttributeNames.INDEX_TYPE, "btree");
        prodUk.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = false");
        prod.setUniqueKeys(List.of(prodUk));

        List<String> reasons = new ArrayList<>();
        String sql = SchemaAlignSqlBuilderPg.buildMismatch("app", pre, prod, reasons);
        assertNotNull(reasons.toString(), sql);
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" DROP CONSTRAINT \"uk_name\";"));
        assertTrue(sql, sql.contains(
            "CREATE UNIQUE INDEX \"uk_name\" ON \"app\".\"t_user\" USING btree (\"name\") WHERE deleted = false;"));
    }

    @Test
    public void mismatch_partialIndexToUniqueConstraint_swapsForm() {
        RdbColumn name = column("name", 1, "character varying");
        RdbColumn deleted = column("deleted", 2, "boolean");
        RdbTable pre = table("t_user", name, deleted);
        RdbUniqueKey preUk = new RdbUniqueKey();
        preUk.setName("uk_name");
        preUk.setColumnList(List.of("name"));
        preUk.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = false");
        pre.setUniqueKeys(List.of(preUk));

        RdbTable prod = table("t_user", name, deleted);
        RdbUniqueKey prodUk = new RdbUniqueKey();
        prodUk.setName("uk_name");
        prodUk.setColumnList(List.of("name"));
        prod.setUniqueKeys(List.of(prodUk));

        List<String> reasons = new ArrayList<>();
        String sql = SchemaAlignSqlBuilderPg.buildMismatch("app", pre, prod, reasons);
        assertNotNull(reasons.toString(), sql);
        assertTrue(sql, sql.contains("DROP INDEX \"app\".\"uk_name\";"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" ADD CONSTRAINT \"uk_name\" UNIQUE (\"name\");"));
    }

    @Test
    public void onlyProd_partialIndexesAndDeferrablePk_fullTable() {
        RdbColumn id = column("id", 1, "character varying");
        id.setCharLength(64L);
        id.addConstraint(new NonNull());
        id.setAttribute(PostgreAttributeNames.COLUMN_SORT_RULES, "pg_catalog.default");

        RdbColumn engineKey = column("engine_key", 2, "character varying");
        engineKey.setCharLength(128L);
        engineKey.addConstraint(new NonNull());

        RdbColumn deleted = column("deleted", 3, "integer");
        deleted.addConstraint(new NonNull());
        deleted.setDefaultValue("0");

        RdbTable table = table("cdc_snapshot_plan", id, engineKey, deleted);
        RdbPrimaryKey key = pk("cdc_snapshot_plan_pkey", "id");
        key.setAttribute(PostgreAttributeNames.PK_CONSTRAINT_DELAY, "DEFERRABLE");
        key.setAttribute(PostgreAttributeNames.PK_CONSTRAINT_INITIAL, "INITIALLY IMMEDIATE");
        table.setPrimaryKey(key);

        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName("uk_cdc_snapshot_plan_engine_key");
        uk.setColumnList(List.of("engine_key"));
        uk.setAttribute(PostgreAttributeNames.INDEX_TYPE, "btree");
        uk.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = 0");
        table.setUniqueKeys(List.of(uk));

        RdbIndex idx = index("idx_cdc_snapshot_plan_status", "engine_key");
        idx.setAttribute(PostgreAttributeNames.INDEX_WHERE, "deleted = 0");
        table.setIndices(List.of(idx));

        String sql = SchemaAlignSqlBuilderPg.buildOnlyProd("public", table, null);
        assertNotNull(sql);
        assertTrue(sql, sql.contains("\"id\" character varying(64) COLLATE \"pg_catalog\".\"default\" NOT NULL"));
        assertTrue(sql, sql.contains("CONSTRAINT \"cdc_snapshot_plan_pkey\" PRIMARY KEY (\"id\") DEFERRABLE INITIALLY IMMEDIATE"));
        assertTrue(sql, sql.contains(
            "CREATE UNIQUE INDEX \"uk_cdc_snapshot_plan_engine_key\" ON \"public\".\"cdc_snapshot_plan\" USING btree (\"engine_key\") WHERE deleted = 0;"));
        assertTrue(sql, sql.contains(
            "CREATE INDEX \"idx_cdc_snapshot_plan_status\" ON \"public\".\"cdc_snapshot_plan\" USING btree (\"engine_key\") WHERE deleted = 0;"));
    }

    @Test
    public void onlyProd_partitionedTables_areRefused() {
        RdbTable parent = table("t_user", column("id", 1, "bigint"));
        parent.setTableType("p");
        List<String> parentReasons = new ArrayList<>();
        assertNull(SchemaAlignSqlBuilderPg.buildOnlyProd("app", parent, parentReasons));
        assertTrue(parentReasons.toString(), parentReasons.get(0).contains("partitioned table"));

        RdbTable child = table("t_user_2026", column("id", 1, "bigint"));
        child.setAttribute(PostgreAttributeNames.PARTITION_TYPE, "true");
        List<String> childReasons = new ArrayList<>();
        assertNull(SchemaAlignSqlBuilderPg.buildOnlyProd("app", child, childReasons));
        assertTrue(childReasons.toString(), childReasons.get(0).contains("partition child"));
    }

    @Test
    public void onlyProd_refusesArrayModifiers() {
        RdbColumn tags = column("tags", 1, "character varying[]");
        tags.setCharLength(16L);
        RdbTable table = table("t_tags", tags);
        List<String> reasons = new ArrayList<>();

        assertNull(SchemaAlignSqlBuilderPg.buildOnlyProd("app", table, reasons));
        assertTrue(reasons.toString(), reasons.get(0).contains("array element modifiers"));
    }

    // ==================== MISMATCH ====================

    @Test
    public void mismatch_rendersAlterUntilProdStructure() {
        RdbColumn preId = column("id", 1, "bigint");
        preId.addConstraint(new NonNull());
        RdbColumn preName = column("name", 2, "character varying");
        preName.setCharLength(64L);
        preName.setComment("old");
        RdbColumn oldColumn = column("old_col", 3, "integer");
        RdbTable pre = table("t_user", preId, preName, oldColumn);
        pre.setPrimaryKey(pk("t_user_pkey", "id"));
        pre.setIndices(List.of(index("idx_name", "name")));
        RdbForeignKey fk = new RdbForeignKey();
        fk.setName("fk_old");
        fk.setColumnList(List.of("old_col"));
        fk.setReferenceTable("t_other");
        fk.setReferenceMapping(Map.of("old_col", "id"));
        pre.setForeignKeys(List.of(fk));

        RdbColumn prodId = column("id", 1, "bigint");
        prodId.addConstraint(new NonNull());
        RdbColumn prodName = column("name", 2, "character varying");
        prodName.setCharLength(128L);
        prodName.addConstraint(new NonNull());
        prodName.setDefaultValue("'x'::character varying");
        RdbColumn newColumn = column("new_col", 3, "integer");
        RdbTable prod = table("t_user", prodId, prodName, newColumn);
        prod.setPrimaryKey(pk("t_user_pkey", "id"));
        RdbIndex prodIndex = index("idx_name", "name");
        prodIndex.setAttribute(PostgreAttributeNames.INDEX_SORT_ORDER, "{\"name\":\"DESC\"}");
        prod.setIndices(List.of(prodIndex));

        List<String> reasons = new ArrayList<>();
        String sql = SchemaAlignSqlBuilderPg.buildMismatch("app", pre, prod, reasons);

        assertNotNull(reasons.toString(), sql);
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" DROP CONSTRAINT \"fk_old\";"));
        assertTrue(sql, sql.contains("DROP INDEX \"app\".\"idx_name\";"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" DROP COLUMN \"old_col\";"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" ADD COLUMN \"new_col\" integer NULL;"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" ALTER COLUMN \"name\" TYPE character varying(128);"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" ALTER COLUMN \"name\" SET DEFAULT 'x'::character varying;"));
        assertTrue(sql, sql.contains("ALTER TABLE \"app\".\"t_user\" ALTER COLUMN \"name\" SET NOT NULL;"));
        assertTrue(sql, sql.contains("CREATE INDEX \"idx_name\" ON \"app\".\"t_user\" USING btree (\"name\" DESC);"));
        assertTrue(sql, sql.contains("COMMENT ON COLUMN \"app\".\"t_user\".\"name\" IS NULL;"));
    }

    @Test
    public void mismatch_identityReshape_isRefused() {
        RdbColumn preId = column("id", 1, "bigint");
        preId.addConstraint(new NonNull());
        RdbTable pre = table("t_user", preId);
        pre.setPrimaryKey(pk("t_user_pkey", "id"));

        RdbColumn prodId = column("id", 1, "bigint");
        prodId.addConstraint(new NonNull());
        prodId.setAttribute(PostgreAttributeNames.VIRTUAL_TYPE, "ALWAYS");
        RdbTable prod = table("t_user", prodId);
        prod.setPrimaryKey(pk("t_user_pkey", "id"));

        List<String> reasons = new ArrayList<>();
        assertNull(SchemaAlignSqlBuilderPg.buildMismatch("app", pre, prod, reasons));
        assertTrue(reasons.toString(), reasons.get(0).contains("manual migration required"));
    }

    @Test
    public void mismatch_noDifference_producesNoSql() {
        RdbColumn id = column("id", 1, "bigint");
        id.addConstraint(new NonNull());
        RdbTable pre = table("t_user", id);
        pre.setPrimaryKey(pk("t_user_pkey", "id"));
        RdbTable prod = table("t_user", id);
        prod.setPrimaryKey(pk("t_user_pkey", "id"));

        assertNull(SchemaAlignSqlBuilderPg.buildMismatch("app", pre, prod, null));
    }
}