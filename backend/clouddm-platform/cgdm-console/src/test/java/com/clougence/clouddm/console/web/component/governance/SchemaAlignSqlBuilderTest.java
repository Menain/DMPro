/*
 * Copyright 2026 杭州开云集致科技有限公司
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.clougence.adapter.mysql.MyUmiAttributeNames;
import com.clougence.schema.umi.special.rdb.*;
import com.clougence.schema.umi.struts.constraint.NonNull;

/**
 * Unit tests for SchemaAlignSqlBuilder — the PRE→PROD alignment script.
 * <p>
 * Pins the user-visible contract: PRE-only table → DROP, PROD-only table →
 * CREATE, both exist → ALTER until PRE matches PROD; unsupported snapshots
 * (non-MySQL, generated columns) yield {@code null} instead of wrong DDL.
 */
public class SchemaAlignSqlBuilderTest {

    // ==================== fixtures ====================

    private RdbColumn intColumn(String name, int index) {
        RdbColumn column = new RdbColumn();
        column.setName(name);
        column.setIndex(index);
        column.setAttribute(MyUmiAttributeNames.DATA_TYPE, "int");
        column.setAttribute(MyUmiAttributeNames.COLUMN_TYPE, "int");
        return column;
    }

    private RdbColumn varcharColumn(String name, int index, String columnType) {
        RdbColumn column = new RdbColumn();
        column.setName(name);
        column.setIndex(index);
        column.setAttribute(MyUmiAttributeNames.DATA_TYPE, "varchar");
        column.setAttribute(MyUmiAttributeNames.COLUMN_TYPE, columnType);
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

    private RdbPrimaryKey primaryKey(String... columns) {
        RdbPrimaryKey pk = new RdbPrimaryKey();
        pk.setColumnList(List.of(columns));
        return pk;
    }

    private RdbUniqueKey uniqueKey(String name, String... columns) {
        RdbUniqueKey uk = new RdbUniqueKey();
        uk.setName(name);
        uk.setColumnList(List.of(columns));
        return uk;
    }

    private RdbIndex index(String name, String... columns) {
        RdbIndex index = new RdbIndex();
        index.setName(name);
        index.setType(RdbIndexType.Normal);
        index.setColumnList(List.of(columns));
        return index;
    }

    private RdbForeignKey foreignKey(String name, String column, String refTable, String refColumn) {
        RdbForeignKey fk = new RdbForeignKey();
        fk.setName(name);
        fk.setColumnList(List.of(column));
        fk.setReferenceTable(refTable);
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put(column, refColumn);
        fk.setReferenceMapping(mapping);
        return fk;
    }

    // ==================== ONLY_PRE ====================

    @Test
    public void onlyPre_dropsTable() {
        assertEquals("DROP TABLE IF EXISTS `users`;", SchemaAlignSqlBuilder.buildOnlyPre("users"));
    }

    @Test
    public void onlyPre_blankName_returnsNull() {
        assertNull(SchemaAlignSqlBuilder.buildOnlyPre(" "));
    }

    // ==================== ONLY_PROD ====================

    @Test
    public void onlyProd_createsTableWithColumnsKeysAndOptions() {
        RdbTable prod = table("t_user", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        prod.getColumns().get("id").addConstraint(new NonNull());
        prod.getColumns().get("id").setAttribute(RdbAttributeNames.AUTO_INCREMENT, "true");
        prod.getColumns().get("name").addConstraint(new NonNull());
        prod.getColumns().get("name").setDefaultValue("");
        prod.getColumns().get("name").setAttribute(MyUmiAttributeNames.DEFAULT_CHARACTER_SET_NAME, "utf8mb4");
        prod.getColumns().get("name").setAttribute(MyUmiAttributeNames.DEFAULT_COLLATION_NAME, "utf8mb4_general_ci");
        prod.setPrimaryKey(primaryKey("id"));
        prod.setUniqueKeys(List.of(uniqueKey("uk_name", "name")));
        prod.setIndices(List.of(index("idx_name", "name")));
        prod.setForeignKeys(List.of(foreignKey("fk_org", "name", "org", "code")));
        prod.setAttribute(MyUmiAttributeNames.ENGINE, "InnoDB");
        prod.setAttribute(MyUmiAttributeNames.CHARACTER_SET, "utf8mb4");
        prod.setAttribute(MyUmiAttributeNames.COLLATION, "utf8mb4_general_ci");
        prod.setComment("user table");

        String sql = SchemaAlignSqlBuilder.buildOnlyProd(prod);

        assertEquals("CREATE TABLE `t_user` (\n"                                  //
                     + "  `id` int NOT NULL AUTO_INCREMENT,\n"                     //
                     + "  `name` varchar(64) CHARACTER SET utf8mb4"                //
                     + " COLLATE utf8mb4_general_ci NOT NULL DEFAULT '',\n"        //
                     + "  PRIMARY KEY (`id`),\n"                                   //
                     + "  UNIQUE KEY `uk_name` (`name`),\n"                        //
                     + "  KEY `idx_name` (`name`),\n"                              //
                     + "  CONSTRAINT `fk_org` FOREIGN KEY (`name`)"                //
                     + " REFERENCES `org` (`code`)\n"                              //
                     + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"                   //
                     + " COLLATE=utf8mb4_general_ci COMMENT='user table';",        //
            sql);
    }

    @Test
    public void onlyProd_missingColumnType_returnsNull() {
        RdbColumn column = new RdbColumn();
        column.setName("id");
        column.setIndex(1);
        RdbTable prod = table("t", column);
        assertNull(SchemaAlignSqlBuilder.buildOnlyProd(prod));
    }

    @Test
    public void onlyProd_generatedColumn_returnsNull() {
        RdbColumn column = intColumn("calc", 1);
        column.setAttribute(MyUmiAttributeNames.GENERATED, "true");
        RdbTable prod = table("t", column);
        assertNull(SchemaAlignSqlBuilder.buildOnlyProd(prod));
    }

    // ==================== MISMATCH ====================

    @Test
    public void mismatch_addColumn_placedAfterPredecessor() {
        RdbTable pre = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        RdbTable prod = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"), intColumn("age", 3));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` ADD COLUMN `age` int NULL DEFAULT NULL AFTER `name`;", sql);
    }

    @Test
    public void mismatch_modifyColumnType() {
        RdbTable pre = table("t", intColumn("id", 1));
        RdbTable prod = table("t", varcharColumn("id", 1, "bigint"));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` MODIFY COLUMN `id` bigint NULL DEFAULT NULL FIRST;", sql);
    }

    @Test
    public void mismatch_dropColumn() {
        RdbTable pre = table("t", intColumn("id", 1), varcharColumn("legacy", 2, "varchar(16)"));
        RdbTable prod = table("t", intColumn("id", 1));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` DROP COLUMN `legacy`;", sql);
    }

    @Test
    public void mismatch_reorderColumns_rewritesPositions() {
        RdbTable pre = table("t", intColumn("a", 1), intColumn("b", 2));
        RdbTable prod = table("t", intColumn("b", 1), intColumn("a", 2));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` MODIFY COLUMN `b` int NULL DEFAULT NULL FIRST;\n" //
                     + "ALTER TABLE `t` MODIFY COLUMN `a` int NULL DEFAULT NULL AFTER `b`;", sql);
    }

    @Test
    public void mismatch_primaryKeyChanged_dropsBeforeAdds() {
        RdbTable pre = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        pre.setPrimaryKey(primaryKey("id"));
        RdbTable prod = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        prod.setPrimaryKey(primaryKey("id", "name"));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` DROP PRIMARY KEY;\n"                    //
                     + "ALTER TABLE `t` ADD PRIMARY KEY (`id`, `name`);", sql);
    }

    @Test
    public void mismatch_indexes_droppedAndAdded() {
        RdbTable pre = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        pre.setIndices(List.of(index("idx_old", "id")));
        RdbTable prod = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        prod.setIndices(List.of(index("idx_new", "name")));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` DROP INDEX `idx_old`;\n"          //
                     + "ALTER TABLE `t` ADD KEY `idx_new` (`name`);", sql);
    }

    @Test
    public void mismatch_foreignKeyAdded() {
        RdbTable pre = table("t", intColumn("id", 1), intColumn("org_id", 2));
        RdbTable prod = table("t", intColumn("id", 1), intColumn("org_id", 2));
        prod.setForeignKeys(List.of(foreignKey("fk_org", "org_id", "org", "id")));

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` ADD CONSTRAINT `fk_org` FOREIGN KEY (`org_id`)" //
                     + " REFERENCES `org` (`id`);", sql);
    }

    @Test
    public void mismatch_tableOptions_onlyOptionsChanged() {
        RdbTable pre = table("t", intColumn("id", 1));
        pre.setAttribute(MyUmiAttributeNames.ENGINE, "MyISAM");
        pre.setComment("old");
        RdbTable prod = table("t", intColumn("id", 1));
        prod.setAttribute(MyUmiAttributeNames.ENGINE, "InnoDB");
        prod.setComment("new");

        String sql = SchemaAlignSqlBuilder.buildMismatch(pre, prod);

        assertEquals("ALTER TABLE `t` ENGINE=InnoDB, COMMENT='new';", sql);
    }

    @Test
    public void mismatch_identicalTables_returnNull() {
        RdbTable pre = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));
        RdbTable prod = table("t", intColumn("id", 1), varcharColumn("name", 2, "varchar(64)"));

        assertNull(SchemaAlignSqlBuilder.buildMismatch(pre, prod));
    }

    @Test
    public void mismatch_nonMysqlSnapshot_returnsNull() {
        RdbColumn preColumn = new RdbColumn();
        preColumn.setName("id");
        preColumn.setIndex(1);
        RdbTable pre = table("t", preColumn);
        RdbColumn prodColumn = new RdbColumn();
        prodColumn.setName("id");
        prodColumn.setIndex(1);
        RdbTable prod = table("t", prodColumn);

        assertNull(SchemaAlignSqlBuilder.buildMismatch(pre, prod));
    }

    @Test
    public void mismatch_generatedColumnOnProd_returnsNull() {
        RdbTable pre = table("t", intColumn("id", 1));
        RdbColumn generated = intColumn("calc", 2);
        generated.setAttribute(MyUmiAttributeNames.GENERATED, "true");
        RdbTable prod = table("t", intColumn("id", 1), generated);

        assertNull(SchemaAlignSqlBuilder.buildMismatch(pre, prod));
    }

    // ==================== dispatch ====================

    @Test
    public void build_dispatchesByDiffClass() {
        RdbTable pre = table("t", intColumn("id", 1));
        RdbTable prod = table("t", intColumn("id", 1), intColumn("age", 2));

        assertEquals("DROP TABLE IF EXISTS `t`;", SchemaAlignSqlBuilder.build("ONLY_PRE", "t", pre, null));
        assertTrue(SchemaAlignSqlBuilder.build("ONLY_PROD", "t", null, prod).startsWith("CREATE TABLE `t`"));
        assertTrue(SchemaAlignSqlBuilder.build("MISMATCH", "t", pre, prod).startsWith("ALTER TABLE `t` "));
        assertNull(SchemaAlignSqlBuilder.build("UNKNOWN", "t", pre, prod));
    }
}
