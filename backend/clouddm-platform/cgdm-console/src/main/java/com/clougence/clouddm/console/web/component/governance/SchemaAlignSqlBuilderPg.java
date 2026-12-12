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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.clougence.adapter.postgre.PostgreAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbColumn;
import com.clougence.schema.umi.special.rdb.RdbForeignKey;
import com.clougence.schema.umi.special.rdb.RdbForeignKeyRule;
import com.clougence.schema.umi.special.rdb.RdbIndex;
import com.clougence.schema.umi.special.rdb.RdbIndexType;
import com.clougence.schema.umi.special.rdb.RdbPrimaryKey;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.special.rdb.RdbUniqueKey;
import com.clougence.schema.umi.struts.AttributeUmiData;
import com.clougence.schema.umi.struts.UmiAttributeNames;
import com.clougence.schema.umi.struts.constraint.NonNull;
import com.clougence.utils.StringUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * PostgreSQL counterpart of {@link SchemaAlignSqlBuilder}: renders the same PRE←PROD
 * alignment decisions as PostgreSQL DDL.
 * <p>
 * The PostgreSQL metadata provider exposes {@code format_type(type, NULL)} — i.e. the
 * type WITHOUT modifiers — plus the length/precision columns. The builder therefore
 * recomposes {@code varchar(255)}, {@code numeric(10,2)}, {@code timestamp(6)} ... from
 * {@code CHARACTERS_MAX_LENGTH} / {@code NUMERIC_PRECISION} / {@code NUMERIC_SCALE} /
 * {@code DATETIME_PRECISION}. Anything the snapshot cannot reproduce faithfully
 * (array modifiers, substring/expression indexes, identity option reshapes) is refused
 * with a reason instead of emitting DDL that silently leaves the fingerprint diverged.
 * <p>
 * Comments have no inline column form in PostgreSQL: {@code COMMENT ON ...} statements
 * are appended after the CREATE/ALTER block.
 */
public final class SchemaAlignSqlBuilderPg {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** PostgreSQL emits pg_get_indexdef output for expression columns; only plain names are quoted. */
    private static final java.util.regex.Pattern PLAIN_IDENTIFIER = java.util.regex.Pattern
        .compile("[A-Za-z_][A-Za-z0-9_$]*");

    private SchemaAlignSqlBuilderPg() {
    }

    // ==================== entry points ====================

    /** Target has the table, PROD does not: drop it on the target side. */
    public static String buildOnlyPre(String schema, String tableName) {
        if (StringUtils.isBlank(tableName)) {
            return null;
        }
        return "DROP TABLE IF EXISTS " + qname(schema, tableName) + ";";
    }

    /** PROD has the table, target does not: recreate it from the PROD structure. */
    public static String buildOnlyProd(String schema, RdbTable prod, List<String> reasons) {
        if (prod == null || StringUtils.isBlank(prod.getName())) {
            addReason(reasons, "PROD structure snapshot is missing");
            return null;
        }
        List<RdbColumn> columns = sortedColumns(prod);
        if (columns.isEmpty()) {
            addReason(reasons, "PROD snapshot has no columns");
            return null;
        }

        List<String> lines = new ArrayList<>();
        for (RdbColumn column : columns) {
            String definition = columnDefinition(column, reasons);
            if (definition == null) {
                return null;
            }
            lines.add("  " + definition);
        }

        RdbPrimaryKey pk = prod.getPrimaryKey();
        if (pk != null && notEmpty(pk.getColumnList())) {
            String definition = primaryKeyDefinition(pk, reasons);
            if (definition == null) {
                return null;
            }
            lines.add("  " + definition);
        }

        // A UNIQUE index that PostgreSQL cannot express as a table constraint
        // (partial predicate / expression column / per-column options) is rendered
        // as a standalone CREATE UNIQUE INDEX after the table exists.
        List<String> deferredUniqueIndexes = new ArrayList<>();
        for (RdbUniqueKey uk : sortedUks(prod)) {
            String definition = ukDefinitionForCreate(schema, prod.getName(), uk, reasons);
            if (definition == null) {
                return null;
            }
            if (isStandaloneUniqueIndex(uk)) {
                deferredUniqueIndexes.add(definition);
            } else {
                lines.add("  " + definition);
            }
        }

        for (RdbForeignKey fk : sortedFks(prod)) {
            lines.add("  " + foreignKeyDefinition(fk));
        }

        String tableType = attr(prod, PostgreAttributeNames.TABLE_TYPE);
        if ("p".equalsIgnoreCase(prod.getTableType())) {
            addReason(reasons, "partitioned table `" + prod.getName()
                                + "`: partition key/strategy is not captured by the snapshot");
            return null;
        }
        if ("true".equalsIgnoreCase(attr(prod, PostgreAttributeNames.PARTITION_TYPE))) {
            addReason(reasons, "partition child `" + prod.getName()
                                + "`: partitions are created through the parent table, not standalone");
            return null;
        }
        String create = "CREATE " + createPrefix(tableType) + "TABLE " + qname(schema, prod.getName()) + " (\n"
                        + String.join(",\n", lines) + "\n);";

        List<String> statements = new ArrayList<>();
        statements.add(create);
        statements.addAll(deferredUniqueIndexes);
        for (RdbColumn column : columns) {
            if (StringUtils.isNotBlank(column.getComment())) {
                statements.add(commentOnColumn(schema, prod.getName(), column.getName(), column.getComment()));
            }
        }
        if (StringUtils.isNotBlank(prod.getComment())) {
            statements.add(commentOnTable(schema, prod.getName(), prod.getComment()));
        }
        for (RdbIndex index : sortedIndexes(prod)) {
            if (isPrimary(index.getName())) {
                continue;
            }
            String definition = indexDefinition(schema, prod.getName(), index, reasons);
            if (definition == null) {
                return null;
            }
            statements.add(definition);
        }
        return String.join("\n", statements);
    }

    /** Both sides have the table: emit ALTER statements until the target matches PROD. */
    public static String buildMismatch(String schema, RdbTable pre, RdbTable prod, List<String> reasons) {
        if (pre == null || prod == null || StringUtils.isBlank(prod.getName())) {
            addReason(reasons, "structure snapshot is missing for " + (pre == null ? "target" : "PROD"));
            return null;
        }
        String table = prod.getName();
        String qtable = qname(schema, table);
        String alter = "ALTER TABLE " + qtable + " ";
        List<RdbColumn> preColumns = sortedColumns(pre);
        List<RdbColumn> prodColumns = sortedColumns(prod);
        if (prodColumns.isEmpty()) {
            addReason(reasons, "PROD snapshot has no columns");
            return null;
        }
        Map<String, RdbColumn> preByName = columnsByName(preColumns);
        Map<String, RdbColumn> prodByName = columnsByName(prodColumns);
        List<String> statements = new ArrayList<>();

        // 0. Partitioned tables cannot be aligned from the captured structure alone.
        if ("p".equalsIgnoreCase(prod.getTableType()) || "p".equalsIgnoreCase(pre.getTableType())) {
            addReason(reasons, "partitioned table `" + table
                                + "`: partition key/strategy is not captured by the snapshot");
            return null;
        }
        if ("true".equalsIgnoreCase(attr(prod, PostgreAttributeNames.PARTITION_TYPE))
            || "true".equalsIgnoreCase(attr(pre, PostgreAttributeNames.PARTITION_TYPE))) {
            addReason(reasons, "partition child `" + table
                                + "`: partitions are created through the parent table, not standalone");
            return null;
        }

        // 0b. Persistence change (permanent <-> unlogged) cannot be expressed as a simple ALTER.
        if (!StringUtils.equalsIgnoreCase(attr(pre, PostgreAttributeNames.TABLE_TYPE),
            attr(prod, PostgreAttributeNames.TABLE_TYPE))) {
            addReason(reasons, "table persistence changed (relpersistence "
                                + attr(pre, PostgreAttributeNames.TABLE_TYPE) + " -> "
                                + attr(prod, PostgreAttributeNames.TABLE_TYPE) + "), manual migration required");
            return null;
        }

        // 1. foreign keys first: columns/indexes they depend on may be dropped next
        Map<String, RdbForeignKey> preFks = fksByName(pre);
        Map<String, RdbForeignKey> prodFks = fksByName(prod);
        for (Map.Entry<String, RdbForeignKey> entry : preFks.entrySet()) {
            RdbForeignKey prodFk = prodFks.get(entry.getKey());
            if (prodFk == null || !foreignKeyDefinition(entry.getValue()).equals(foreignKeyDefinition(prodFk))) {
                statements.add(alter + "DROP CONSTRAINT " + qi(entry.getValue().getName()) + ";");
            }
        }

        // 2. non-unique indexes
        Map<String, RdbIndex> preIndexes = indexesByName(pre);
        Map<String, RdbIndex> prodIndexes = indexesByName(prod);
        Map<String, String> preIndexDefs = indexDefinitions(schema, table, pre, reasons);
        if (preIndexDefs == null) {
            return null;
        }
        Map<String, String> prodIndexDefs = indexDefinitions(schema, table, prod, reasons);
        if (prodIndexDefs == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : preIndexDefs.entrySet()) {
            String prodDef = prodIndexDefs.get(entry.getKey());
            if (prodDef == null || !prodDef.equals(entry.getValue())) {
                statements.add("DROP INDEX " + qname(schema, entry.getKey()) + ";");
            }
        }

        // 3. unique constraints / standalone unique indexes
        Map<String, RdbUniqueKey> preUks = uksByName(pre);
        Map<String, String> preUkDefs = ukDefinitions(schema, table, pre, reasons);
        if (preUkDefs == null) {
            return null;
        }
        Map<String, String> prodUkDefs = ukDefinitions(schema, table, prod, reasons);
        if (prodUkDefs == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : preUkDefs.entrySet()) {
            String prodDef = prodUkDefs.get(entry.getKey());
            if (prodDef == null || !prodDef.equals(entry.getValue())) {
                RdbUniqueKey preUk = preUks.get(entry.getKey());
                statements.add(isStandaloneUniqueIndex(preUk)
                    ? "DROP INDEX " + qname(schema, entry.getKey()) + ";"
                    : alter + "DROP CONSTRAINT " + qi(entry.getKey()) + ";");
            }
        }

        // 4. primary key
        RdbPrimaryKey prePk = pre.getPrimaryKey();
        RdbPrimaryKey prodPk = prod.getPrimaryKey();
        boolean preHasPk = prePk != null && notEmpty(prePk.getColumnList());
        boolean prodHasPk = prodPk != null && notEmpty(prodPk.getColumnList());
        boolean pkChanged = !sameColumns(prePk == null ? null : prePk.getColumnList(),
            prodPk == null ? null : prodPk.getColumnList());
        if (pkChanged && preHasPk) {
            String name = prePk.getName();
            if (StringUtils.isBlank(name)) {
                addReason(reasons, "primary key has no name; cannot drop it");
                return null;
            }
            statements.add(alter + "DROP CONSTRAINT " + qi(name) + ";");
        }

        // 5. removed columns
        for (RdbColumn column : preColumns) {
            if (!prodByName.containsKey(columnKey(column.getName()))) {
                statements.add(alter + "DROP COLUMN " + qi(column.getName()) + ";");
            }
        }

        // 6. added / changed columns
        for (RdbColumn prodColumn : prodColumns) {
            RdbColumn preColumn = preByName.get(columnKey(prodColumn.getName()));
            if (preColumn == null) {
                String definition = columnDefinition(prodColumn, reasons);
                if (definition == null) {
                    return null;
                }
                statements.add(alter + "ADD COLUMN " + definition + ";");
                continue;
            }
            if (!alterColumn(qtable, preColumn, prodColumn, statements, reasons)) {
                return null;
            }
        }

        // 7. add the new primary key after the columns exist
        if (pkChanged && prodHasPk) {
            String definition = primaryKeyDefinition(prodPk, reasons);
            if (definition == null) {
                return null;
            }
            statements.add(alter + "ADD " + definition + ";");
        }

        // 8. add missing / changed unique constraints / standalone unique indexes
        for (Map.Entry<String, RdbUniqueKey> entry : uksByName(prod).entrySet()) {
            String preDef = preUkDefs.get(entry.getKey());
            String prodDef = prodUkDefs.get(entry.getKey());
            if (preDef == null || !prodDef.equals(preDef)) {
                String definition = ukDefinitionForCreate(schema, table, entry.getValue(), reasons);
                if (definition == null) {
                    return null;
                }
                statements.add(isStandaloneUniqueIndex(entry.getValue())
                    ? definition
                    : alter + "ADD " + definition + ";");
            }
        }

        // 9. add missing / changed non-unique indexes
        for (Map.Entry<String, RdbIndex> entry : prodIndexes.entrySet()) {
            String preDef = preIndexDefs.get(entry.getKey());
            String prodDef = prodIndexDefs.get(entry.getKey());
            if (preDef == null || !prodDef.equals(preDef)) {
                String definition = indexDefinition(schema, table, entry.getValue(), reasons);
                if (definition == null) {
                    return null;
                }
                statements.add(definition);
            }
        }

        // 10. add missing / changed foreign keys last
        for (Map.Entry<String, RdbForeignKey> entry : prodFks.entrySet()) {
            RdbForeignKey preFk = preFks.get(entry.getKey());
            if (preFk == null || !foreignKeyDefinition(preFk).equals(foreignKeyDefinition(entry.getValue()))) {
                statements.add(alter + "ADD " + foreignKeyDefinition(entry.getValue()) + ";");
            }
        }

        // 11. comments (WARN-level in the fingerprint, but part of the aligned structure)
        if (!StringUtils.equals(pre.getComment(), prod.getComment())) {
            statements.add(commentOnTable(schema, table, prod.getComment()));
        }
        for (RdbColumn prodColumn : prodColumns) {
            RdbColumn preColumn = preByName.get(columnKey(prodColumn.getName()));
            if (preColumn != null && !StringUtils.equals(preColumn.getComment(), prodColumn.getComment())) {
                statements.add(commentOnColumn(schema, table, prodColumn.getName(), prodColumn.getComment()));
            }
        }

        return statements.isEmpty() ? null : String.join("\n", statements);
    }

    // ==================== column ====================

    private static String columnDefinition(RdbColumn column, List<String> reasons) {
        if (column == null || StringUtils.isBlank(column.getName())) {
            return null;
        }
        String type = columnType(column, reasons);
        if (type == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(qi(column.getName())).append(' ').append(type);

        String collation = collationClause(column);
        if (collation != null) {
            sb.append(' ').append(collation);
        }

        String virtualType = attr(column, PostgreAttributeNames.VIRTUAL_TYPE);
        if (StringUtils.isNotBlank(virtualType)) {
            String generated = generationClause(column, virtualType, reasons);
            if (generated == null) {
                return null;
            }
            sb.append(' ').append(generated);
            // Identity columns are implicitly NOT NULL; stored generated columns still carry
            // their own nullability and must be reproduced explicitly.
            if ("STORED".equalsIgnoreCase(virtualType)) {
                sb.append(column.hasConstraint(NonNull.class) ? " NOT NULL" : " NULL");
            }
            return sb.toString();
        }

        if (column.getDefaultValue() != null) {
            sb.append(" DEFAULT ").append(column.getDefaultValue());
        }
        sb.append(column.hasConstraint(NonNull.class) ? " NOT NULL" : " NULL");
        return sb.toString();
    }

    /** Alter an existing column without dropping it (preserves data). */
    private static boolean alterColumn(String qtable, RdbColumn pre, RdbColumn prod,
                                       List<String> statements, List<String> reasons) {
        String name = prod.getName();
        String alterColumn = "ALTER TABLE " + qtable + " ALTER COLUMN " + qi(name) + " ";

        String preVt = attr(pre, PostgreAttributeNames.VIRTUAL_TYPE);
        String prodVt = attr(prod, PostgreAttributeNames.VIRTUAL_TYPE);
        if (StringUtils.isNotBlank(preVt) || StringUtils.isNotBlank(prodVt)) {
            if (!StringUtils.equalsIgnoreCase(preVt, prodVt)
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_EXPRESSION),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_EXPRESSION))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_START),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_START))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_INCREMENTAL),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_INCREMENTAL))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_MIN),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_MIN))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_MAX),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_MAX))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_CACHE),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_CACHE))
                || !StringUtils.equals(pre.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_LOOP),
                    prod.getAttribute(PostgreAttributeNames.VIRTUAL_TYPE_LOOP))) {
                addReason(reasons, "generated/identity definition of column `" + name
                                    + "` changed; manual migration required (cannot be altered in place)");
                return false;
            }
        }

        String preType = columnType(pre, reasons);
        String prodType = columnType(prod, reasons);
        if (preType == null || prodType == null) {
            return false;
        }
        String preCollation = collationClause(pre);
        String prodCollation = collationClause(prod);
        boolean typeChanged = !preType.equals(prodType);
        boolean collationChanged = !StringUtils.equals(preCollation, prodCollation);
        if (typeChanged || collationChanged) {
            statements.add(alterColumn + "TYPE " + prodType
                           + (prodCollation == null ? "" : " " + prodCollation) + ";");
        }

        if (StringUtils.isBlank(prodVt)) {
            boolean preHasDefault = pre.getDefaultValue() != null;
            boolean prodHasDefault = prod.getDefaultValue() != null;
            if (!preHasDefault && prodHasDefault) {
                statements.add(alterColumn + "SET DEFAULT " + prod.getDefaultValue() + ";");
            } else if (preHasDefault && !prodHasDefault) {
                statements.add(alterColumn + "DROP DEFAULT;");
            } else if (preHasDefault && !StringUtils.equals(pre.getDefaultValue(), prod.getDefaultValue())) {
                statements.add(alterColumn + "SET DEFAULT " + prod.getDefaultValue() + ";");
            }
        }

        boolean preNotNull = pre.hasConstraint(NonNull.class);
        boolean prodNotNull = prod.hasConstraint(NonNull.class);
        if (preNotNull != prodNotNull) {
            statements.add(alterColumn + (prodNotNull ? "SET NOT NULL;" : "DROP NOT NULL;"));
        }
        return true;
    }

    /** Recompose the type because the PG snapshot stores format_type(type, NULL) without modifiers. */
    private static String columnType(RdbColumn column, List<String> reasons) {
        // Preferred: the plugin's format_type(atttypid, atttypmod) already carries length,
        // precision and array element modifiers exactly as the server renders them.
        String fullType = attr(column, PostgreAttributeNames.FULL_COLUMN_TYPE);
        if (StringUtils.isNotBlank(fullType)) {
            return fullType;
        }
        String raw = attr(column, PostgreAttributeNames.COLUMN_TYPE);
        if (StringUtils.isBlank(raw)) {
            addReason(reasons, "column `" + column.getName() + "`: COLUMN_TYPE missing (not a PostgreSQL snapshot)");
            return null;
        }
        String lower = raw.toLowerCase(Locale.ROOT).trim();
        if (lower.endsWith("[]")) {
            // format_type(type, NULL) drops array element modifiers, so varchar(10)[] would
            // silently degrade to varchar[]. Refuse instead of emitting a widened column.
            addReason(reasons, "column `" + column.getName() + "`: array element modifiers are not captured");
            return null;
        }
        if (lower.equals("character varying") || lower.equals("varchar")) {
            return column.getCharLength() == null ? raw : lower + "(" + column.getCharLength() + ")";
        }
        if (lower.equals("character") || lower.equals("char") || lower.equals("bpchar")) {
            return column.getCharLength() == null ? raw : lower + "(" + column.getCharLength() + ")";
        }
        if (lower.equals("bit") || lower.equals("bit varying") || lower.equals("varbit")) {
            return column.getNumericPrecision() == null ? raw : lower + "(" + column.getNumericPrecision() + ")";
        }
        if (lower.equals("numeric") || lower.equals("decimal")) {
            if (column.getNumericPrecision() == null) {
                return raw;
            }
            Integer scale = column.getNumericScale();
            return lower + "(" + column.getNumericPrecision() + (scale == null ? "" : "," + scale) + ")";
        }
        if (lower.startsWith("timestamp")) {
            String suffix = lower.contains("with time zone") ? " with time zone"
                : lower.contains("without time zone") ? " without time zone" : "";
            String precision = column.getDatetimePrecision() == null ? ""
                : "(" + column.getDatetimePrecision() + ")";
            return "timestamp" + precision + suffix;
        }
        if (lower.startsWith("time ")) {
            String suffix = lower.contains("with time zone") ? " with time zone"
                : lower.contains("without time zone") ? " without time zone" : "";
            String precision = column.getDatetimePrecision() == null ? ""
                : "(" + column.getDatetimePrecision() + ")";
            return "time" + precision + suffix;
        }
        return raw;
    }

    private static String generationClause(RdbColumn column, String virtualType, List<String> reasons) {
        if ("ALWAYS".equalsIgnoreCase(virtualType) || "BY DEFAULT".equalsIgnoreCase(virtualType)) {
            List<String> options = new ArrayList<>();
            addOption(options, "INCREMENT BY", attr(column, PostgreAttributeNames.VIRTUAL_TYPE_INCREMENTAL));
            addOption(options, "MINVALUE", attr(column, PostgreAttributeNames.VIRTUAL_TYPE_MIN));
            addOption(options, "MAXVALUE", attr(column, PostgreAttributeNames.VIRTUAL_TYPE_MAX));
            addOption(options, "START WITH", attr(column, PostgreAttributeNames.VIRTUAL_TYPE_START));
            addOption(options, "CACHE", attr(column, PostgreAttributeNames.VIRTUAL_TYPE_CACHE));
            String loop = attr(column, PostgreAttributeNames.VIRTUAL_TYPE_LOOP);
            if (StringUtils.isNotBlank(loop)) {
                options.add("YES".equalsIgnoreCase(loop) ? "CYCLE" : "NO CYCLE");
            }
            return "GENERATED " + virtualType.toUpperCase(Locale.ROOT) + " AS IDENTITY"
                   + (options.isEmpty() ? "" : " (" + String.join(" ", options) + ")");
        }
        if ("STORED".equalsIgnoreCase(virtualType)) {
            String expression = attr(column, PostgreAttributeNames.VIRTUAL_TYPE_EXPRESSION);
            if (StringUtils.isBlank(expression)) {
                addReason(reasons, "generated column `" + column.getName()
                                    + "`: expression not captured by the snapshot");
                return null;
            }
            return "GENERATED ALWAYS AS (" + expression + ") STORED";
        }
        addReason(reasons, "column `" + column.getName() + "`: unsupported VIRTUAL_TYPE " + virtualType);
        return null;
    }

    private static void addOption(List<String> options, String keyword, String value) {
        if (StringUtils.isNotBlank(value)) {
            options.add(keyword + " " + value);
        }
    }

    private static String collationClause(RdbColumn column) {
        String collation = attr(column, PostgreAttributeNames.COLUMN_SORT_RULES);
        if (StringUtils.isBlank(collation)) {
            return null;
        }
        return "COLLATE " + qualified(collation);
    }

    // ==================== keys / indexes / fks ====================

    private static String primaryKeyDefinition(RdbPrimaryKey pk, List<String> reasons) {
        if (!requireBtree(attr(pk, RdbAttributeNames.INDEX_TYPE), "primary key", reasons)) {
            return null;
        }
        List<String> keyColumns = keyColumnList(pk, pk.getColumnList(), "primary key", reasons);
        if (keyColumns == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (StringUtils.isNotBlank(pk.getName())) {
            sb.append("CONSTRAINT ").append(qi(pk.getName())).append(' ');
        }
        sb.append("PRIMARY KEY (").append(columnList(keyColumns)).append(")");
        appendInclude(sb, pk);
        appendDeferrable(sb, pk, PostgreAttributeNames.PK_CONSTRAINT_DELAY,
            PostgreAttributeNames.PK_CONSTRAINT_INITIAL);
        return sb.toString();
    }

    private static String uniqueKeyDefinition(RdbUniqueKey uk, List<String> reasons) {
        if (!requireBtree(attr(uk, RdbAttributeNames.INDEX_TYPE), "unique constraint " + uk.getName(), reasons)) {
            return null;
        }
        if (StringUtils.isNotBlank(attr(uk, PostgreAttributeNames.INDEX_WHERE))) {
            addReason(reasons, "unique constraint `" + uk.getName()
                                + "`: partial unique index is not rendered as a table constraint");
            return null;
        }
        for (String column : uk.getColumnList()) {
            if (!isPlainIdentifier(column)) {
                addReason(reasons, "unique constraint `" + uk.getName() + "`: expression column `" + column
                                    + "` is not rendered as a table constraint");
                return null;
            }
        }
        if (hasUnsupportedIndexParts(uk)) {
            addReason(reasons, "unique constraint `" + uk.getName()
                                + "`: opclass/order/prefix options are not rendered for constraints");
            return null;
        }
        List<String> keyColumns = keyColumnList(uk, uk.getColumnList(), "unique constraint " + uk.getName(), reasons);
        if (keyColumns == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (StringUtils.isNotBlank(uk.getName())) {
            sb.append("CONSTRAINT ").append(qi(uk.getName())).append(' ');
        }
        sb.append("UNIQUE (").append(columnList(keyColumns)).append(")");
        appendInclude(sb, uk);
        appendDeferrable(sb, uk, PostgreAttributeNames.INDEX_CONSTRAINT_DELAY,
            PostgreAttributeNames.INDEX_CONSTRAINT_INITIAL);
        return sb.toString();
    }

    private static void appendDeferrable(StringBuilder sb, AttributeUmiData constraint,
                                        UmiAttributeNames delayAttr, UmiAttributeNames initialAttr) {
        String delay = attr(constraint, delayAttr);
        if ("DEFERRABLE".equalsIgnoreCase(delay)) {
            sb.append(" DEFERRABLE");
            String initial = attr(constraint, initialAttr);
            if (StringUtils.isNotBlank(initial)) {
                sb.append(' ').append(initial.toUpperCase(Locale.ROOT));
            }
        }
    }

    private static String foreignKeyDefinition(RdbForeignKey fk) {
        StringBuilder sb = new StringBuilder();
        sb.append("CONSTRAINT ").append(qi(fk.getName()))
            .append(" FOREIGN KEY (").append(columnList(fk.getColumnList())).append(")")
            .append(" REFERENCES ").append(qi(fk.getReferenceTable()))
            .append(" (").append(columnList(referenceColumns(fk))).append(")");
        String match = attr(fk, PostgreAttributeNames.MATCH_OPTION);
        if ("FULL".equalsIgnoreCase(match) || "PARTIAL".equalsIgnoreCase(match)) {
            sb.append(" MATCH ").append(match.toUpperCase(Locale.ROOT));
        }
        appendFkRule(sb, "ON DELETE", fk.getDeleteRule());
        appendFkRule(sb, "ON UPDATE", fk.getUpdateRule());
        return sb.toString();
    }

    private static void appendFkRule(StringBuilder sb, String keyword, RdbForeignKeyRule rule) {
        if (rule == null || rule == RdbForeignKeyRule.NoAction) {
            return; // PostgreSQL default
        }
        sb.append(' ').append(keyword).append(' ').append(rule.getTypeName());
    }

    private static String indexDefinition(String schema, String table, RdbIndex index, List<String> reasons) {
        if (StringUtils.isBlank(index.getName())) {
            addReason(reasons, "index without a name cannot be created");
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String column : index.getColumnList()) {
            if (isIncludeColumn(index, column)) {
                if (!isPlainIdentifier(column)) {
                    addReason(reasons, "index `" + index.getName() + "`: INCLUDE column expression `" + column
                                        + "` is not supported");
                    return null;
                }
                continue;
            }
            String part = indexColumnPart(index, index.getName(), column, reasons);
            if (part == null) {
                addReason(reasons, "index `" + index.getName() + "`: unsupported column options");
                return null;
            }
            parts.add(part);
        }
        if (parts.isEmpty()) {
            addReason(reasons, "index `" + index.getName() + "` has no columns");
            return null;
        }
        StringBuilder sb = new StringBuilder("CREATE ");
        if (index.getType() == RdbIndexType.Unique) {
            sb.append("UNIQUE ");
        }
        sb.append("INDEX ").append(qi(index.getName())).append(" ON ").append(qname(schema, table));
        String method = attr(index, RdbAttributeNames.INDEX_TYPE);
        if (StringUtils.isNotBlank(method)) {
            sb.append(" USING ").append(method);
        }
        sb.append(" (").append(String.join(", ", parts)).append(")");
        appendInclude(sb, index);
        String predicate = attr(index, PostgreAttributeNames.INDEX_WHERE);
        if (StringUtils.isNotBlank(predicate)) {
            sb.append(" WHERE ").append(predicate);
        }
        sb.append(";");
        return sb.toString();
    }

    private static String indexColumnPart(AttributeUmiData index, String indexName, String column,
                                          List<String> reasons) {
        Map<String, String> prefix = readMap(attr(index, PostgreAttributeNames.INDEX_PREFIX_LENGTH));
        if (StringUtils.isNotBlank(prefix.get(column))) {
            addReason(reasons, "index `" + indexName + "` column `" + column
                                + "`: substring/prefix expression is not captured by the snapshot");
            return null;
        }
        // pg_get_indexdef returns expression text for expression columns; only plain
        // identifiers are quoted, expressions are emitted verbatim.
        StringBuilder sb = new StringBuilder(isPlainIdentifier(column) ? qi(column) : column);
        Map<String, String> collations = readMap(attr(index, PostgreAttributeNames.INDEX_SORT_RULES));
        if (StringUtils.isNotBlank(collations.get(column))) {
            sb.append(" COLLATE ").append(qualified(collations.get(column)));
        }
        Map<String, String> opclasses = readMap(attr(index, PostgreAttributeNames.INDEX_OPERATOR_TYPE));
        if (StringUtils.isNotBlank(opclasses.get(column))) {
            sb.append(' ').append(qualified(opclasses.get(column)));
        }
        Map<String, String> orders = readMap(attr(index, PostgreAttributeNames.INDEX_SORT_ORDER));
        String order = orders.get(column);
        if ("ASC".equalsIgnoreCase(order) || "DESC".equalsIgnoreCase(order)) {
            sb.append(' ').append(order.toUpperCase(Locale.ROOT));
        }
        Map<String, String> nulls = readMap(attr(index, PostgreAttributeNames.INDEX_NULLS_SORT));
        if (StringUtils.isNotBlank(nulls.get(column))) {
            sb.append(' ').append(nulls.get(column).toUpperCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /** Normalized definitions used only for comparison, mirroring the rendered DDL. */
    private static Map<String, String> indexDefinitions(String schema, String table, RdbTable source,
                                                        List<String> reasons) {
        Map<String, String> definitions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbIndex index : sortedIndexes(source)) {
            if (StringUtils.isBlank(index.getName()) || isPrimary(index.getName())) {
                continue;
            }
            String definition = indexDefinition(schema, table, index, reasons);
            if (definition == null) {
                return null;
            }
            definitions.put(index.getName(), definition);
        }
        return definitions;
    }

    private static Map<String, String> ukDefinitions(String schema, String table, RdbTable source,
                                                    List<String> reasons) {
        Map<String, String> definitions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbUniqueKey uk : sortedUks(source)) {
            if (StringUtils.isBlank(uk.getName()) || isPrimary(uk.getName())) {
                continue;
            }
            String definition = ukDefinitionForCreate(schema, table, uk, reasons);
            if (definition == null) {
                return null;
            }
            definitions.put(uk.getName(), definition);
        }
        return definitions;
    }

    /**
     * A UNIQUE index PostgreSQL cannot express as a table constraint: a partial predicate,
     * an expression key, or per-column storage options. These are emitted as
     * {@code CREATE UNIQUE INDEX} instead of {@code UNIQUE (...)}.
     */
    private static boolean isStandaloneUniqueIndex(RdbUniqueKey uk) {
        if (uk == null) {
            return false;
        }
        if (StringUtils.isNotBlank(attr(uk, PostgreAttributeNames.INDEX_WHERE))) {
            return true;
        }
        if (hasUnsupportedIndexParts(uk)) {
            return true;
        }
        List<String> columns = uk.getColumnList();
        if (columns != null) {
            for (String column : columns) {
                if (!isIncludeColumn(uk, column) && !isPlainIdentifier(column)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String ukDefinitionForCreate(String schema, String table, RdbUniqueKey uk,
                                                List<String> reasons) {
        return isStandaloneUniqueIndex(uk)
            ? uniqueIndexDefinition(schema, table, uk, reasons)
            : uniqueKeyDefinition(uk, reasons);
    }

    /** Standalone unique index — the only faithful rendering for partial / expression unique indexes. */
    private static String uniqueIndexDefinition(String schema, String table, RdbUniqueKey uk,
                                                List<String> reasons) {
        if (StringUtils.isBlank(uk.getName())) {
            addReason(reasons, "unique index without a name cannot be created");
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String column : uk.getColumnList()) {
            if (isIncludeColumn(uk, column)) {
                if (!isPlainIdentifier(column)) {
                    addReason(reasons, "unique index `" + uk.getName() + "`: INCLUDE column expression `"
                                        + column + "` is not supported");
                    return null;
                }
                continue;
            }
            String part = indexColumnPart(uk, uk.getName(), column, reasons);
            if (part == null) {
                addReason(reasons, "unique index `" + uk.getName() + "`: unsupported column options");
                return null;
            }
            parts.add(part);
        }
        if (parts.isEmpty()) {
            addReason(reasons, "unique index `" + uk.getName() + "` has no columns");
            return null;
        }
        StringBuilder sb = new StringBuilder("CREATE UNIQUE INDEX ").append(qi(uk.getName()))
            .append(" ON ").append(qname(schema, table));
        String method = attr(uk, RdbAttributeNames.INDEX_TYPE);
        if (StringUtils.isNotBlank(method)) {
            sb.append(" USING ").append(method);
        }
        sb.append(" (").append(String.join(", ", parts)).append(")");
        appendInclude(sb, uk);
        String predicate = attr(uk, PostgreAttributeNames.INDEX_WHERE);
        if (StringUtils.isNotBlank(predicate)) {
            sb.append(" WHERE ").append(predicate);
        }
        sb.append(";");
        return sb.toString();
    }

    /** Constraint definitions cannot carry opclass/order/prefix options in CREATE ... UNIQUE (...). */
    private static boolean hasUnsupportedIndexParts(AttributeUmiData data) {
        Map<String, String> include = readMap(attr(data, PostgreAttributeNames.INDEX_INCLUDE));
        if (hasUnsupportedPart(readMap(attr(data, PostgreAttributeNames.INDEX_PREFIX_LENGTH)), include)
            || hasUnsupportedPart(readMap(attr(data, PostgreAttributeNames.INDEX_OPERATOR_TYPE)), include)
            || hasUnsupportedPart(readMap(attr(data, PostgreAttributeNames.INDEX_SORT_ORDER)), include)) {
            return true;
        }
        return false;
    }

    private static boolean hasUnsupportedPart(Map<String, String> values, Map<String, String> include) {
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if ("true".equalsIgnoreCase(include.get(entry.getKey()))) {
                continue; // INCLUDE columns carry no per-column options
            }
            if (StringUtils.isNotBlank(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean requireBtree(String method, String label, List<String> reasons) {
        if (StringUtils.isNotBlank(method) && !"btree".equalsIgnoreCase(method)) {
            addReason(reasons, label + ": index method `" + method + "` is not rendered for constraints");
            return false;
        }
        return true;
    }

    // ==================== comments ====================

    private static String commentOnTable(String schema, String table, String comment) {
        return "COMMENT ON TABLE " + qname(schema, table) + " IS "
               + (comment == null ? "NULL" : quote(comment)) + ";";
    }

    private static String commentOnColumn(String schema, String table, String column, String comment) {
        return "COMMENT ON COLUMN " + qname(schema, table) + "." + qi(column) + " IS "
               + (comment == null ? "NULL" : quote(comment)) + ";";
    }

    // ==================== helpers ====================

    private static String createPrefix(String tableType) {
        return "u".equalsIgnoreCase(tableType) ? "UNLOGGED " : "";
    }

    private static Map<String, String> readMap(String json) {
        Map<String, String> result = new HashMap<>();
        if (StringUtils.isBlank(json)) {
            return result;
        }
        try {
            JsonNode node = JSON.readTree(json);
            if (node != null && node.isObject()) {
                node.fields().forEachRemaining(entry -> result.put(entry.getKey(),
                    entry.getValue() == null || entry.getValue().isNull() ? null : entry.getValue().asText()));
            }
        } catch (Exception ignored) {
            // A malformed attribute must not fail the whole script; the caller refuses the
            // specific option when it cannot read it (map stays empty).
        }
        return result;
    }

    private static List<RdbColumn> sortedColumns(RdbTable table) {
        Map<String, RdbColumn> columns = table.getColumns();
        if (columns == null || columns.isEmpty()) {
            return Collections.emptyList();
        }
        List<RdbColumn> list = new ArrayList<>(columns.values());
        list.sort((a, b) -> {
            int pa = a.getIndex() != null ? a.getIndex() : Integer.MAX_VALUE;
            int pb = b.getIndex() != null ? b.getIndex() : Integer.MAX_VALUE;
            if (pa != pb) {
                return Integer.compare(pa, pb);
            }
            return safeCompare(a.getName(), b.getName());
        });
        return list;
    }

    private static List<RdbUniqueKey> sortedUks(RdbTable table) {
        List<RdbUniqueKey> uks = table.getUniqueKeys();
        if (uks == null || uks.isEmpty()) {
            return Collections.emptyList();
        }
        List<RdbUniqueKey> list = new ArrayList<>(uks);
        list.sort((a, b) -> safeCompare(a.getName(), b.getName()));
        return list;
    }

    private static List<RdbIndex> sortedIndexes(RdbTable table) {
        List<RdbIndex> indexes = table.getIndices();
        if (indexes == null || indexes.isEmpty()) {
            return Collections.emptyList();
        }
        List<RdbIndex> list = new ArrayList<>(indexes);
        list.sort((a, b) -> safeCompare(a.getName(), b.getName()));
        return list;
    }

    private static List<RdbForeignKey> sortedFks(RdbTable table) {
        List<RdbForeignKey> fks = table.getForeignKeys();
        if (fks == null || fks.isEmpty()) {
            return Collections.emptyList();
        }
        List<RdbForeignKey> list = new ArrayList<>(fks);
        list.sort((a, b) -> safeCompare(a.getName(), b.getName()));
        return list;
    }

    private static Map<String, RdbColumn> columnsByName(List<RdbColumn> columns) {
        Map<String, RdbColumn> map = new HashMap<>();
        for (RdbColumn column : columns) {
            map.put(columnKey(column.getName()), column);
        }
        return map;
    }

    private static Map<String, RdbUniqueKey> uksByName(RdbTable table) {
        Map<String, RdbUniqueKey> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbUniqueKey uk : sortedUks(table)) {
            if (StringUtils.isNotBlank(uk.getName()) && !isPrimary(uk.getName())) {
                map.put(uk.getName(), uk);
            }
        }
        return map;
    }

    private static Map<String, RdbIndex> indexesByName(RdbTable table) {
        Map<String, RdbIndex> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbIndex index : sortedIndexes(table)) {
            if (StringUtils.isNotBlank(index.getName()) && !isPrimary(index.getName())) {
                map.put(index.getName(), index);
            }
        }
        return map;
    }

    private static Map<String, RdbForeignKey> fksByName(RdbTable table) {
        Map<String, RdbForeignKey> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbForeignKey fk : sortedFks(table)) {
            if (StringUtils.isNotBlank(fk.getName())) {
                map.put(fk.getName(), fk);
            }
        }
        return map;
    }

    private static List<String> referenceColumns(RdbForeignKey fk) {
        List<String> columns = fk.getColumnList();
        Map<String, String> mapping = fk.getReferenceMapping();
        if (columns == null || columns.isEmpty()) {
            return Collections.emptyList();
        }
        if (mapping == null || mapping.isEmpty()) {
            return columns;
        }
        List<String> references = new ArrayList<>();
        for (String column : columns) {
            String reference = mapping.get(column);
            references.add(reference != null ? reference : column);
        }
        return references;
    }

    private static boolean sameColumns(List<String> a, List<String> b) {
        List<String> left = a == null ? Collections.emptyList() : a;
        List<String> right = b == null ? Collections.emptyList() : b;
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!StringUtils.equalsIgnoreCase(left.get(i), right.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static String columnList(List<String> columns) {
        if (columns == null || columns.isEmpty()) {
            return "";
        }
        List<String> quoted = new ArrayList<>(columns.size());
        for (String column : columns) {
            quoted.add(qi(column));
        }
        return String.join(", ", quoted);
    }

    private static boolean isPlainIdentifier(String value) {
        return value != null && PLAIN_IDENTIFIER.matcher(value.trim()).matches();
    }

    // ==================== INCLUDE columns (PostgreSQL 11+) ====================

    /** Key columns only; INCLUDE columns are emitted separately by {@link #appendInclude}. */
    private static List<String> keyColumnList(AttributeUmiData data, List<String> columns,
                                              String label, List<String> reasons) {
        List<String> keys = new ArrayList<>();
        if (columns == null) {
            columns = Collections.emptyList();
        }
        for (String column : columns) {
            if (isIncludeColumn(data, column)) {
                if (!isPlainIdentifier(column)) {
                    addReason(reasons, label + ": INCLUDE column expression `" + column + "` is not supported");
                    return null;
                }
                continue;
            }
            keys.add(column);
        }
        if (keys.isEmpty()) {
            addReason(reasons, label + " has no key columns");
            return null;
        }
        return keys;
    }

    /** INCLUDE (non-key) columns, sorted by name so the rendered DDL is deterministic. */
    private static List<String> includeColumns(AttributeUmiData data) {
        List<String> included = new ArrayList<>();
        for (Map.Entry<String, String> entry : readMap(attr(data, PostgreAttributeNames.INDEX_INCLUDE)).entrySet()) {
            if ("true".equalsIgnoreCase(entry.getValue())) {
                included.add(entry.getKey());
            }
        }
        included.sort(SchemaAlignSqlBuilderPg::safeCompare);
        return included;
    }

    private static boolean isIncludeColumn(AttributeUmiData data, String column) {
        return column != null
               && "true".equalsIgnoreCase(readMap(attr(data, PostgreAttributeNames.INDEX_INCLUDE)).get(column));
    }

    private static void appendInclude(StringBuilder sb, AttributeUmiData data) {
        List<String> included = includeColumns(data);
        if (!included.isEmpty()) {
            sb.append(" INCLUDE (").append(columnList(included)).append(")");
        }
    }

    /** "schema.name" → "schema"."name"; a bare name is quoted as one identifier. */
    private static String qualified(String schemaDotName) {
        int dot = schemaDotName.indexOf('.');
        if (dot <= 0 || dot == schemaDotName.length() - 1) {
            return qi(schemaDotName);
        }
        return qi(schemaDotName.substring(0, dot)) + "." + qi(schemaDotName.substring(dot + 1));
    }

    private static String qname(String schema, String table) {
        return StringUtils.isBlank(schema) ? qi(table) : qi(schema) + "." + qi(table);
    }

    private static String qi(String identifier) {
        if (identifier == null) {
            return "";
        }
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static String quote(String value) {
        if (value == null) {
            return "NULL";
        }
        return "'" + value.replace("'", "''") + "'";
    }

    private static String attr(AttributeUmiData data, UmiAttributeNames name) {
        if (data == null || name == null) {
            return "";
        }
        String value = data.getAttribute(name);
        return value != null ? value : "";
    }

    private static boolean isPrimary(String name) {
        return name != null && "PRIMARY".equalsIgnoreCase(name);
    }

    private static String columnKey(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private static boolean notEmpty(List<String> list) {
        return list != null && !list.isEmpty();
    }

    private static int safeCompare(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        return a.compareTo(b);
    }

    private static void addReason(List<String> reasons, String reason) {
        if (reasons != null && !reasons.contains(reason)) {
            reasons.add(reason);
        }
    }
}