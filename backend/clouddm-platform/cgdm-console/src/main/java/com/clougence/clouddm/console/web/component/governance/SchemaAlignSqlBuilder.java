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

import java.util.*;

import com.clougence.adapter.mysql.MyUmiAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbColumn;
import com.clougence.schema.umi.special.rdb.RdbForeignKey;
import com.clougence.schema.umi.special.rdb.RdbIndex;
import com.clougence.schema.umi.special.rdb.RdbIndexType;
import com.clougence.schema.umi.special.rdb.RdbPrimaryKey;
import com.clougence.schema.umi.special.rdb.RdbTable;
import com.clougence.schema.umi.special.rdb.RdbUniqueKey;
import com.clougence.schema.umi.struts.AttributeUmiData;
import com.clougence.schema.umi.struts.UmiAttributeNames;
import com.clougence.schema.umi.struts.constraint.NonNull;
import com.clougence.utils.HexadecimalUtils;
import com.clougence.utils.StringUtils;

/**
 * Generates the MySQL DDL that aligns the PRE side of a db pair to its PROD side.
 * <p>
 * The patrol run already holds both live {@link RdbTable} objects when it detects
 * a mismatch, so the script is built from that same snapshot — what the report
 * shows and what the script changes can never drift apart.
 * <p>
 * Scope: table structure only (columns, PK/UK/indexes/FKs, charset, collation,
 * engine, comments) — the same fields the patrol fingerprint compares. Table
 * partitions, triggers, views, routines, and column-level expression details the
 * fingerprint does not capture are intentionally not emitted. Physical column
 * order is never aligned: MySQL treats it as storage detail, and reordering a
 * large table column by column is far riskier than the difference it removes.
 * <p>
 * Returns {@code null} when the source is not a MySQL-family table (missing
 * {@code COLUMN_TYPE}) or contains a generated column, rather than emitting DDL
 * that would not reproduce the structure. The overloads taking {@code reasons}
 * collect a human-readable explanation for that {@code null}, so the patrol can
 * report why a table could not be aligned automatically.
 */
public final class SchemaAlignSqlBuilder {

    public static final String DIFF_ONLY_PRE  = "ONLY_PRE";
    public static final String DIFF_ONLY_PROD = "ONLY_PROD";
    public static final String DIFF_MISMATCH  = "MISMATCH";

    /** Prefix of the {@code ddl_sql} value that explains why no DDL was generated. */
    public static final String UNSUPPORTED_PREFIX = "-- [UNSUPPORTED] ";

    private SchemaAlignSqlBuilder() {
    }

    /**
     * Build the alignment script for one table. {@code pre} / {@code prod} may be
     * null depending on the diff class; {@code tableName} is the fallback name.
     */
    public static String build(String diffClass, String tableName, RdbTable pre, RdbTable prod) {
        return build(diffClass, tableName, pre, prod, null);
    }

    /** Same as {@link #build(String, String, RdbTable, RdbTable)}, collecting the reason when it returns null. */
    public static String build(String diffClass, String tableName, RdbTable pre, RdbTable prod, List<String> reasons) {
        if (DIFF_ONLY_PRE.equals(diffClass)) {
            String name = pre != null && StringUtils.isNotBlank(pre.getName()) ? pre.getName() : tableName;
            return buildOnlyPre(name);
        }
        if (DIFF_ONLY_PROD.equals(diffClass)) {
            return buildOnlyProd(prod, reasons);
        }
        if (DIFF_MISMATCH.equals(diffClass)) {
            return buildMismatch(pre, prod, reasons);
        }
        return null;
    }

    /** PRE has the table, PROD does not: drop it on the PRE side. */
    public static String buildOnlyPre(String tableName) {
        if (StringUtils.isBlank(tableName)) {
            return null;
        }
        return "DROP TABLE IF EXISTS " + qi(tableName) + ";";
    }

    /** PROD has the table, PRE does not: recreate it on the PRE side from PROD. */
    public static String buildOnlyProd(RdbTable prod) {
        return buildOnlyProd(prod, null);
    }

    /** Same as {@link #buildOnlyProd(RdbTable)}, collecting the reason when it returns null. */
    public static String buildOnlyProd(RdbTable prod, List<String> reasons) {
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
            lines.add("  PRIMARY KEY (" + columnList(pk.getColumnList()) + ")");
        }

        Set<String> ukNames = new HashSet<>();
        for (RdbUniqueKey uk : sortedUks(prod)) {
            ukNames.add(ukKey(uk.getName()));
            lines.add("  " + uniqueKeyDefinition(uk));
        }
        for (RdbIndex index : sortedIndexes(prod)) {
            if (isPrimary(index.getName()) || ukNames.contains(ukKey(index.getName()))) {
                continue;
            }
            lines.add("  " + indexDefinition(index));
        }
        for (RdbForeignKey fk : sortedFks(prod)) {
            lines.add("  " + foreignKeyDefinition(fk));
        }

        return "CREATE TABLE " + qi(prod.getName()) + " (\n" + String.join(",\n", lines) + "\n)" + tableOptions(prod) + ";";
    }

    /** Both sides have the table: emit ALTER statements until PRE matches PROD. */
    public static String buildMismatch(RdbTable pre, RdbTable prod) {
        return buildMismatch(pre, prod, null);
    }

    /** Same as {@link #buildMismatch(RdbTable, RdbTable)}, collecting the reason when it returns null. */
    public static String buildMismatch(RdbTable pre, RdbTable prod, List<String> reasons) {
        if (pre == null || prod == null || StringUtils.isBlank(prod.getName())) {
            addReason(reasons, "structure snapshot is missing for " + (pre == null ? "PRE" : "PROD"));
            return null;
        }
        String table = prod.getName();
        List<RdbColumn> preColumns = sortedColumns(pre);
        List<RdbColumn> prodColumns = sortedColumns(prod);
        if (prodColumns.isEmpty()) {
            addReason(reasons, "PROD snapshot has no columns");
            return null;
        }
        Map<String, RdbColumn> preByName = columnsByName(preColumns);
        Map<String, RdbColumn> prodByName = columnsByName(prodColumns);

        List<String> statements = new ArrayList<>();
        String alter = "ALTER TABLE " + qi(table) + " ";

        // 1. foreign keys first: a column or index they depend on may be dropped next
        Map<String, RdbForeignKey> preFks = fksByName(pre);
        Map<String, RdbForeignKey> prodFks = fksByName(prod);
        for (Map.Entry<String, RdbForeignKey> entry : preFks.entrySet()) {
            RdbForeignKey prodFk = prodFks.get(entry.getKey());
            if (prodFk == null || !foreignKeyDefinition(entry.getValue()).equals(foreignKeyDefinition(prodFk))) {
                statements.add(alter + "DROP FOREIGN KEY " + qi(entry.getValue().getName()) + ";");
            }
        }

        // 2. unique keys and indexes
        Map<String, String> preIndexDefs = indexDefinitions(pre);
        Map<String, String> prodIndexDefs = indexDefinitions(prod);
        for (Map.Entry<String, String> entry : preIndexDefs.entrySet()) {
            String prodDef = prodIndexDefs.get(entry.getKey());
            if (prodDef == null || !prodDef.equals(entry.getValue())) {
                statements.add(alter + "DROP INDEX " + qi(entry.getKey()) + ";");
            }
        }

        // 3. primary key
        RdbPrimaryKey prePk = pre.getPrimaryKey();
        RdbPrimaryKey prodPk = prod.getPrimaryKey();
        boolean preHasPk = prePk != null && notEmpty(prePk.getColumnList());
        boolean prodHasPk = prodPk != null && notEmpty(prodPk.getColumnList());
        boolean pkChanged = !sameColumns(prePk == null ? null : prePk.getColumnList(), prodPk == null ? null : prodPk.getColumnList());
        if (pkChanged && preHasPk) {
            statements.add(alter + "DROP PRIMARY KEY;");
        }

        // 4. removed columns
        for (RdbColumn column : preColumns) {
            if (!prodByName.containsKey(columnKey(column.getName()))) {
                statements.add(alter + "DROP COLUMN " + qi(column.getName()) + ";");
            }
        }

        // 5. added / changed columns. Physical order is not aligned: ADD appends at the
        // end and MODIFY keeps the column where it is, so no FIRST/AFTER is emitted.
        for (RdbColumn prodColumn : prodColumns) {
            String definition = columnDefinition(prodColumn, reasons);
            if (definition == null) {
                return null;
            }
            RdbColumn preColumn = preByName.get(columnKey(prodColumn.getName()));
            if (preColumn == null) {
                statements.add(alter + "ADD COLUMN " + definition + ";");
                continue;
            }
            String preDefinition = columnDefinition(preColumn, reasons);
            if (preDefinition == null) {
                return null;
            }
            if (!preDefinition.equals(definition)) {
                statements.add(alter + "MODIFY COLUMN " + definition + ";");
            }
        }

        // 6. add the new primary key after the columns exist
        if (pkChanged && prodHasPk) {
            statements.add(alter + "ADD PRIMARY KEY (" + columnList(prodPk.getColumnList()) + ");");
        }

        // 7. add missing / changed unique keys and indexes
        Set<String> addedIndexNames = new HashSet<>();
        Map<String, RdbUniqueKey> prodUks = uksByName(prod);
        for (Map.Entry<String, RdbUniqueKey> entry : prodUks.entrySet()) {
            String preDef = preIndexDefs.get(entry.getKey());
            String prodDef = prodIndexDefs.get(entry.getKey());
            if (preDef == null || !preDef.equals(prodDef)) {
                statements.add(alter + "ADD " + uniqueKeyDefinition(entry.getValue()) + ";");
                addedIndexNames.add(entry.getKey());
            }
        }
        for (Map.Entry<String, String> entry : prodIndexDefs.entrySet()) {
            String name = entry.getKey();
            if (addedIndexNames.contains(name) || prodUks.containsKey(name)) {
                continue;
            }
            String preDef = preIndexDefs.get(name);
            if (preDef == null || !preDef.equals(entry.getValue())) {
                RdbIndex index = indexesByName(prod).get(name);
                if (index != null) {
                    statements.add(alter + "ADD " + indexDefinition(index) + ";");
                }
            }
        }

        // 8. add missing / changed foreign keys last
        for (Map.Entry<String, RdbForeignKey> entry : prodFks.entrySet()) {
            RdbForeignKey preFk = preFks.get(entry.getKey());
            if (preFk == null || !foreignKeyDefinition(preFk).equals(foreignKeyDefinition(entry.getValue()))) {
                statements.add(alter + "ADD " + foreignKeyDefinition(entry.getValue()) + ";");
            }
        }

        // 9. table options
        List<String> options = changedTableOptions(pre, prod);
        if (!options.isEmpty()) {
            statements.add(alter + String.join(", ", options) + ";");
        }

        return statements.isEmpty() ? null : String.join("\n", statements);
    }

    // ==================== column ====================

    private static String columnDefinition(RdbColumn column, List<String> reasons) {
        if (column == null || StringUtils.isBlank(column.getName())) {
            return null;
        }
        String columnType = attr(column, MyUmiAttributeNames.COLUMN_TYPE);
        if (StringUtils.isBlank(columnType)) {
            addReason(reasons, "column `" + column.getName() + "`: COLUMN_TYPE missing (not a MySQL-family snapshot)");
            return null; // not a MySQL-family snapshot
        }
        if ("true".equalsIgnoreCase(attr(column, MyUmiAttributeNames.GENERATED))) {
            addReason(reasons, "generated column `" + column.getName() + "` (expression not captured by the snapshot)");
            return null; // generated expression is not captured by the patrol snapshot
        }

        StringBuilder sb = new StringBuilder();
        sb.append(qi(column.getName())).append(' ').append(columnType);

        String charset = attr(column, MyUmiAttributeNames.DEFAULT_CHARACTER_SET_NAME);
        if (StringUtils.isNotBlank(charset)) {
            sb.append(" CHARACTER SET ").append(charset);
        }
        String collation = attr(column, MyUmiAttributeNames.DEFAULT_COLLATION_NAME);
        if (StringUtils.isNotBlank(collation)) {
            sb.append(" COLLATE ").append(collation);
        }
        if ("true".equalsIgnoreCase(attr(column, MyUmiAttributeNames.UNSIGNED))
            && !columnType.toLowerCase(Locale.ROOT).contains("unsigned")) {
            sb.append(" UNSIGNED");
        }

        sb.append(column.hasConstraint(NonNull.class) ? " NOT NULL" : " NULL");
        String defaultClause = defaultClause(column);
        if (defaultClause != null) {
            sb.append(' ').append(defaultClause);
        }
        if ("true".equalsIgnoreCase(attr(column, RdbAttributeNames.AUTO_INCREMENT))) {
            sb.append(" AUTO_INCREMENT");
        }
        String onUpdate = attr(column, MyUmiAttributeNames.CURRENT_UPDATE_TYPE);
        if (StringUtils.isNotBlank(onUpdate)) {
            sb.append(" ON UPDATE ").append(onUpdate.toUpperCase(Locale.ROOT));
        }
        if (StringUtils.isNotBlank(column.getComment())) {
            sb.append(" COMMENT ").append(quote(column.getComment()));
        }
        return sb.toString();
    }

    private static String defaultClause(RdbColumn column) {
        String value = column.getDefaultValue();
        if (value != null) {
            if (Boolean.TRUE.equals(column.getDefaultValueIsFunc())) {
                return "DEFAULT " + value;
            }
            String columnType = attr(column, MyUmiAttributeNames.COLUMN_TYPE).toLowerCase(Locale.ROOT);
            if (isHexLiteral(value) && columnType.startsWith("bit")) {
                // The MySQL metadata adapter stores BIT defaults as 0x..; quoting that as a
                // string is rejected by the server (Invalid default value, 1067).
                return "DEFAULT b'" + hexToBitLiteral(value) + "'";
            }
            if (isHexLiteral(value) && (columnType.startsWith("binary") || columnType.startsWith("varbinary"))) {
                // Hex literal, not a string: DEFAULT 0x.. is valid for binary columns.
                return "DEFAULT " + value;
            }
            return "DEFAULT " + quote(value);
        }
        if (column.hasConstraint(NonNull.class)) {
            return null;
        }
        return "DEFAULT NULL";
    }

    private static boolean isHexLiteral(String value) {
        return value.startsWith("0x") || value.startsWith("0X");
    }

    /** 0x00 → "0", 0x05 → "101": fit the bit literal to the value without exceeding bit(n). */
    private static String hexToBitLiteral(String hexValue) {
        String bits = HexadecimalUtils.hex2bit(hexValue.substring(2));
        if (StringUtils.isBlank(bits)) {
            return "0";
        }
        int firstOne = 0;
        while (firstOne < bits.length() - 1 && bits.charAt(firstOne) == '0') {
            firstOne++;
        }
        return bits.substring(firstOne);
    }

    // ==================== keys / indexes / fks ====================

    private static String uniqueKeyDefinition(RdbUniqueKey uk) {
        return "UNIQUE KEY " + qi(uk.getName()) + " (" + columnList(uk.getColumnList()) + ")";
    }

    private static String indexDefinition(RdbIndex index) {
        boolean unique = index.getType() == RdbIndexType.Unique;
        return (unique ? "UNIQUE KEY " : "KEY ") + qi(index.getName()) + " (" + columnList(index.getColumnList()) + ")";
    }

    private static String foreignKeyDefinition(RdbForeignKey fk) {
        StringBuilder sb = new StringBuilder();
        sb.append("CONSTRAINT ").append(qi(fk.getName()))
            .append(" FOREIGN KEY (").append(columnList(fk.getColumnList())).append(")")
            .append(" REFERENCES ").append(qi(fk.getReferenceTable()))
            .append(" (").append(columnList(referenceColumns(fk))).append(")");
        if (fk.getDeleteRule() != null) {
            sb.append(" ON DELETE ").append(fk.getDeleteRule().getTypeName());
        }
        if (fk.getUpdateRule() != null) {
            sb.append(" ON UPDATE ").append(fk.getUpdateRule().getTypeName());
        }
        return sb.toString();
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

    /**
     * Normalized name → definition map covering both unique keys and plain
     * indexes. Unique keys win when the plugin reports the same index twice.
     */
    private static Map<String, String> indexDefinitions(RdbTable table) {
        Map<String, String> definitions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (RdbUniqueKey uk : sortedUks(table)) {
            if (StringUtils.isNotBlank(uk.getName()) && !isPrimary(uk.getName())) {
                definitions.put(uk.getName(), "UNIQUE|" + columnList(uk.getColumnList()));
            }
        }
        for (RdbIndex index : sortedIndexes(table)) {
            if (StringUtils.isBlank(index.getName()) || isPrimary(index.getName())) {
                continue;
            }
            if (!definitions.containsKey(index.getName())) {
                String kind = index.getType() == RdbIndexType.Unique ? "UNIQUE" : "KEY";
                definitions.put(index.getName(), kind + "|" + columnList(index.getColumnList()));
            }
        }
        return definitions;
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

    // ==================== table options ====================

    private static String tableOptions(RdbTable table) {
        List<String> options = new ArrayList<>();
        String engine = attr(table, MyUmiAttributeNames.ENGINE);
        if (StringUtils.isNotBlank(engine)) {
            options.add("ENGINE=" + engine);
        }
        String charset = attr(table, MyUmiAttributeNames.CHARACTER_SET);
        if (StringUtils.isNotBlank(charset)) {
            options.add("DEFAULT CHARSET=" + charset);
        }
        String collation = attr(table, MyUmiAttributeNames.COLLATION);
        if (StringUtils.isNotBlank(collation)) {
            options.add("COLLATE=" + collation);
        }
        if (StringUtils.isNotBlank(table.getComment())) {
            options.add("COMMENT=" + quote(table.getComment()));
        }
        return options.isEmpty() ? "" : " " + String.join(" ", options);
    }

    private static List<String> changedTableOptions(RdbTable pre, RdbTable prod) {
        List<String> options = new ArrayList<>();
        if (!equalsIgnoreCase(attr(pre, MyUmiAttributeNames.ENGINE), attr(prod, MyUmiAttributeNames.ENGINE))
            && StringUtils.isNotBlank(attr(prod, MyUmiAttributeNames.ENGINE))) {
            options.add("ENGINE=" + attr(prod, MyUmiAttributeNames.ENGINE));
        }
        if (!equalsIgnoreCase(attr(pre, MyUmiAttributeNames.CHARACTER_SET), attr(prod, MyUmiAttributeNames.CHARACTER_SET))
            && StringUtils.isNotBlank(attr(prod, MyUmiAttributeNames.CHARACTER_SET))) {
            options.add("DEFAULT CHARSET=" + attr(prod, MyUmiAttributeNames.CHARACTER_SET));
        }
        if (!equalsIgnoreCase(attr(pre, MyUmiAttributeNames.COLLATION), attr(prod, MyUmiAttributeNames.COLLATION))
            && StringUtils.isNotBlank(attr(prod, MyUmiAttributeNames.COLLATION))) {
            options.add("COLLATE=" + attr(prod, MyUmiAttributeNames.COLLATION));
        }
        if (!StringUtils.equals(pre.getComment(), prod.getComment())) {
            options.add("COMMENT=" + quote(prod.getComment()));
        }
        return options;
    }

    /**
     * The {@code ddl_sql} value stored for a table that cannot be generated: a single
     * comment line carrying the reason, so the patrol report can explain the gap long
     * after the {@link RdbTable} snapshots are gone. Returns null when no reason exists.
     */
    public static String unsupportedComment(List<String> reasons) {
        if (reasons == null || reasons.isEmpty()) {
            return null;
        }
        return UNSUPPORTED_PREFIX + String.join("; ", reasons);
    }

    /** True when {@code ddlSql} is a {@link #unsupportedComment(List)} marker, not real DDL. */
    public static boolean isUnsupportedNote(String ddlSql) {
        return ddlSql != null && ddlSql.startsWith(UNSUPPORTED_PREFIX);
    }

    /** The reason carried by an unsupported marker; empty for null or real DDL. */
    public static String unsupportedReason(String ddlSql) {
        if (!isUnsupportedNote(ddlSql)) {
            return "";
        }
        return ddlSql.substring(UNSUPPORTED_PREFIX.length()).trim();
    }

    private static void addReason(List<String> reasons, String reason) {
        if (reasons != null && !reasons.contains(reason)) {
            reasons.add(reason);
        }
    }

    // ==================== helpers ====================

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

    private static String qi(String identifier) {
        if (identifier == null) {
            return "";
        }
        return "`" + identifier.replace("`", "``") + "`";
    }

    private static String quote(String value) {
        if (value == null) {
            return "''";
        }
        return "'" + value.replace("\\", "\\\\").replace("'", "''") + "'";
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

    private static String ukKey(String name) {
        return columnKey(name);
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return StringUtils.equalsIgnoreCase(a, b);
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
}
