package com.clougence.sql.mysql;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnitPlan;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.clouddm.sdk.service.execute.MetaCol;
import com.clougence.clouddm.sdk.service.execute.MetaObj;
import com.clougence.clouddm.sdk.service.execute.MetaService;
import com.clougence.clouddm.sdk.service.secrules.RuleDomain;
import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.analysis.behavior.StatementBehavior;
import com.clougence.clouddm.sdk.sql.editor.rewrite.RewriteContext;
import com.clougence.dslpaser.antlr.AntlerSyntaxException;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.sql.mysql.parser.MyDslProvider;
import com.clougence.sql.mysql.parser.MySqlParserConfig;
import com.clougence.sql.mysql.parser.MySqlParserConfig.Feature;
import com.clougence.sql.mysql.parser.MySqlVersion;

public class MySqlVersionConfigurationTest {

    @Test
    public void versionsAreOrderedAndLatestIsTheDefault() {
        Assertions.assertTrue(MySqlVersion.ge(MySqlVersion.MYSQL_8_0, MySqlVersion.MYSQL_5_7));
        Assertions.assertTrue(MySqlVersion.le(MySqlVersion.MYSQL_8_0, MySqlVersion.MYSQL_8_4));
        Assertions.assertTrue(MySqlVersion.ge(MySqlVersion.MYSQL_8_0, MySqlVersion.MYSQL_5_7) && MySqlVersion.le(MySqlVersion.MYSQL_8_0, MySqlVersion.MYSQL_8_4));
        Assertions.assertEquals(MySqlVersion.MYSQL_9_7, MySqlVersion.LATEST);
        Assertions.assertEquals(MySqlVersion.LATEST, new MyDslProvider(MySqlParserConfig.unknownSqlMode(null)).version());
        Assertions.assertEquals(90700, new MyDslProvider(MySqlParserConfig.unknownSqlMode(null)).exactVersion());
    }

    @Test
    public void parsesGrammarAndExactVersionsIndependently() {
        MyDslProvider provider = new MyDslProvider(MySqlParserConfig.unknownSqlMode("8.0.22-commercial"));
        Assertions.assertEquals(MySqlVersion.MYSQL_8_0, provider.version());
        Assertions.assertEquals(80022, provider.exactVersion());
        Assertions.assertEquals(80410, MySqlVersion.parseExactVersion("8.4.10-log"));
        Assertions.assertEquals(90701, MySqlVersion.parseExactVersion("9.7.1"));
        Assertions.assertEquals(100000, MySqlVersion.parseExactVersion("10.0.0"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> MySqlVersion.parseExactVersion("mysql-8.0.22"));
    }

    @Test
    public void engineKeepsItsExplicitParserVersion() {
        MySqlEngineSpi engine = new MySqlEngineSpi(null);
        MyDslProvider provider = (MyDslProvider) engine.dslProvider(new SqlParserParameters(Map.of(SqlParserParameters.VERSION, "5.7.44")));
        Assertions.assertEquals(MySqlVersion.MYSQL_5_7, provider.version());
        Assertions.assertEquals(50744, provider.exactVersion());

        SqlParserParameters overrideParameters = new SqlParserParameters(
            Map.of(SqlParserParameters.VERSION, "8.0.22", SqlParserParameters.GRAMMAR_VERSION, "5.7", SqlParserParameters.EXACT_VERSION, "50744"));
        MyDslProvider overrideProvider = (MyDslProvider) engine.dslProvider(overrideParameters);
        Assertions.assertEquals(MySqlVersion.MYSQL_5_7, overrideProvider.version());
        Assertions.assertEquals(50744, overrideProvider.exactVersion());
    }

    @Test
    public void engineUsesLatestWhenVersionIsNull() {
        MySqlEngineSpi engine = new MySqlEngineSpi(null);
        MyDslProvider provider = (MyDslProvider) engine.dslProvider(SqlParserParameters.empty());
        Assertions.assertEquals(MySqlVersion.LATEST, provider.version());
        Assertions.assertEquals(MySqlVersion.LATEST.exactVersion(), provider.exactVersion());
    }

    @Test
    public void parserParameterCacheUsesSortedStringKey() {
        MySqlEngineSpi engine = new MySqlEngineSpi(null);
        Map<String, String> values = new LinkedHashMap<>();
        values.put(SqlParserParameters.VERSION, "8.4.10");
        values.put(SqlParserParameters.GRAMMAR_VERSION, "8.4");
        values.put("cacheMarker", "first");
        Map<String, String> reorderedValues = new LinkedHashMap<>();
        reorderedValues.put(SqlParserParameters.GRAMMAR_VERSION, "8.4");
        reorderedValues.put("cacheMarker", "first");
        reorderedValues.put(SqlParserParameters.VERSION, "8.4.10");
        Map<String, String> differentValues = new LinkedHashMap<>(values);
        differentValues.put("cacheMarker", "second");

        MyDslProvider provider = (MyDslProvider) engine.dslProvider(new SqlParserParameters(values));
        MyDslProvider reorderedProvider = (MyDslProvider) engine.dslProvider(new SqlParserParameters(reorderedValues));
        MyDslProvider differentProvider = (MyDslProvider) engine.dslProvider(new SqlParserParameters(differentValues));

        Assertions.assertSame(provider, reorderedProvider);
        Assertions.assertNotSame(provider, differentProvider);
    }

    @Test
    public void engineMapsSqlModeParametersToParserProperties() {
        MySqlEngineSpi engine = new MySqlEngineSpi(null);

        MyDslProvider unknownProvider = (MyDslProvider) engine.dslProvider(new SqlParserParameters(Map.of(SqlParserParameters.VERSION, "8.4.10")));
        Assertions.assertFalse(unknownProvider.config().isSqlModeKnown());

        MyDslProvider emptyProvider = (MyDslProvider) engine.dslProvider(parserParameters(""));
        Assertions.assertTrue(emptyProvider.config().isSqlModeKnown());
        Assertions.assertTrue(emptyProvider.config().features().isEmpty());

        String sqlMode = "ANSI,NO_BACKSLASH_ESCAPES";
        SqlParserParameters configuredParameters = parserParameters(sqlMode);
        Assertions.assertEquals(sqlMode, configuredParameters.get(SqlParserParameters.SQL_MODE));
        MyDslProvider configuredProvider = (MyDslProvider) engine.dslProvider(configuredParameters);
        Assertions.assertEquals(java.util.EnumSet.of(Feature.ANSI_QUOTES, Feature.PIPES_AS_CONCAT, Feature.IGNORE_SPACE, Feature.NO_BACKSLASH_ESCAPES), configuredProvider.config()
            .features());
    }

    @Test
    public void allAnalysisSpisUseTheSameSqlModeParameters() {
        MySqlEngineSpi engine = new MySqlEngineSpi(metaService());
        SqlParserParameters ansiQuotes = parserParameters("ANSI_QUOTES");
        SqlParserParameters knownEmpty = parserParameters("");
        String sql = "SELECT * FROM \"table1\";";

        Map<UmiTypes, Object> levels = Map.of(UmiTypes.Catalog, "catalog1", UmiTypes.Schema, "schema1");
        Assertions.assertDoesNotThrow(() -> {
            try (StringReader reader = new StringReader(sql);
                    Stream<StatementBehavior> stream = engine.behaviorAnalysisSpi(ansiQuotes).analysisBehaviorStream(reader, levels, 0, 0)) {
                return stream.toList();
            }
        });
        Assertions.assertThrows(AntlerSyntaxException.class, () -> {
            try (StringReader reader = new StringReader(sql);
                    Stream<StatementBehavior> stream = engine.behaviorAnalysisSpi(knownEmpty).analysisBehaviorStream(reader, levels, 0, 0)) {
                stream.toList();
            }
        });

        Assertions.assertDoesNotThrow(() -> {
            try (StringReader reader = new StringReader(sql);
                    Stream<RuleDomain> stream = engine.secDomainResolveSpi(ansiQuotes).resolveDomainStream(DataSourceType.MySQL, reader, 0, 0, null)) {
                return stream.toList();
            }
        });
        Assertions.assertThrows(AntlerSyntaxException.class, () -> {
            try (StringReader reader = new StringReader(sql);
                    Stream<RuleDomain> stream = engine.secDomainResolveSpi(knownEmpty).resolveDomainStream(DataSourceType.MySQL, reader, 0, 0, null)) {
                stream.toList();
            }
        });

        var columnContextInfo = com.clougence.clouddm.sdk.sql.analysis.lineage.LineageContext.builder().levelsParam(levels).build();
        Assertions.assertDoesNotThrow(() -> {
            return engine.lineageAnalysisSpi(ansiQuotes).analyze(sql, columnContextInfo);
        });
        Assertions.assertThrows(AntlerSyntaxException.class, () -> {
            engine.lineageAnalysisSpi(knownEmpty).analyze(sql, columnContextInfo);
        });

        RewriteContext rewriteContext = new RewriteContext();
        rewriteContext.setFetchLimit(10);
        rewriteContext.setParameters(ansiQuotes);
        Assertions.assertTrue(engine.rewriteSpi(ansiQuotes).rewriteLimit(null, sql, rewriteContext).contains("LIMIT 10"));
        rewriteContext.setParameters(knownEmpty);
        Assertions.assertThrows(AntlerSyntaxException.class, () -> {
            engine.rewriteSpi(knownEmpty).rewriteLimit(null, sql, rewriteContext);
        });
    }

    @Test
    public void executionPlanSeparatesStatementsAndCompleteTransactions() {
        SqlExecutionUnitPlan plan = executionPlan("UPDATE a SET n=1; START TRANSACTION; UPDATE b SET n=2; DELETE FROM c; COMMIT; "
            + "DELETE FROM d; BEGIN WORK; INSERT INTO e VALUES (1); ROLLBACK WORK;");
        Assertions.assertEquals(2, plan.getModelVersion());
        Assertions.assertEquals(List.of("STATEMENT", "TRANSACTION", "STATEMENT", "TRANSACTION"),
            plan.getUnits().stream().map(unit -> unit.getKind()).toList());
        Assertions.assertEquals(List.of(1, 2, 3, 4), plan.getUnits().stream().map(unit -> unit.getUnitOrder()).toList());
        Assertions.assertEquals(4, plan.getUnits().get(1).getStatements().size());
        Assertions.assertEquals("BEGIN", plan.getUnits().get(1).getStatements().get(0).getControl());
        Assertions.assertEquals("COMMIT", plan.getUnits().get(1).getStatements().get(3).getControl());
        Assertions.assertEquals("ROLLBACK", plan.getUnits().get(3).getStatements().get(2).getControl());
        Assertions.assertEquals(9, plan.getUnits().get(3).getStatements().get(2).getStatementOrder());
        Assertions.assertTrue(plan.getUnits().stream().allMatch(unit -> unit.getUnitId() == null));
    }

    @Test
    public void executionPlanDoesNotTreatStringsCommentsOrIdentifiersAsBoundaries() {
        SqlExecutionUnitPlan plan = executionPlan("/* BEGIN; */ INSERT INTO t(v) VALUES ('COMMIT; BEGIN');\n"
            + "-- ROLLBACK;\nUPDATE t SET v='START TRANSACTION' WHERE `begin`=1;");
        Assertions.assertEquals(2, plan.getUnits().size());
        Assertions.assertTrue(plan.getUnits().stream().allMatch(unit -> "STATEMENT".equals(unit.getKind())));
        Assertions.assertTrue(plan.getUnits().get(0).getStatements().get(0).getSql().contains("'COMMIT; BEGIN'"));
        Assertions.assertTrue(plan.getUnits().get(1).getStatements().get(0).getBodyStartCodeLine() >= 2);
    }

    @Test
    public void executionPlanRejectsBrokenTransactionBoundaries() {
        Assertions.assertEquals("NESTED_TRANSACTION", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("BEGIN; UPDATE t SET n=1; START TRANSACTION; COMMIT;")).getReason());
        SqlExecutionPlanException unclosed = Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("UPDATE t SET n=0;\nBEGIN; UPDATE t SET n=1;"));
        Assertions.assertEquals("UNCLOSED_TRANSACTION", unclosed.getReason());
        Assertions.assertEquals(2, unclosed.getStatementOrder());
        Assertions.assertTrue(unclosed.getLine() >= 2);
        Assertions.assertEquals("ORPHAN_TRANSACTION_END", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("COMMIT;")).getReason());
        Assertions.assertEquals("ORPHAN_TRANSACTION_END", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("ROLLBACK;")).getReason());
    }

    @Test
    public void executionPlanRejectsExtendedTransactionControl() {
        for (String sql : List.of("BEGIN; COMMIT AND CHAIN;", "BEGIN; ROLLBACK TO SAVEPOINT point1;",
            "SAVEPOINT point1;", "XA START 'one';", "START TRANSACTION READ ONLY;")) {
            Assertions.assertEquals("UNSUPPORTED_TRANSACTION_CONTROL", Assertions.assertThrows(SqlExecutionPlanException.class,
                () -> executionPlan(sql), sql).getReason());
        }
    }

    @Test
    public void executionPlanRejectsImplicitCommitAndSessionDependencies() {
        Assertions.assertEquals("TRANSACTION_NON_DML", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("BEGIN; ALTER TABLE t ADD COLUMN c INT; COMMIT;")).getReason());
        for (String sql : List.of("SET autocommit=0;", "SET @v=1;", "USE app;", "CREATE TEMPORARY TABLE tmp (id INT);",
            "SELECT @v;", "SELECT GET_LOCK('resource', 1);", "LOCK TABLES t WRITE;",
            "SELECT LAST_INSERT_ID();", "SELECT ROW_COUNT();", "DROP TEMPORARY TABLE tmp;")) {
            Assertions.assertEquals("SESSION_DEPENDENCY", Assertions.assertThrows(SqlExecutionPlanException.class,
                () -> executionPlan(sql), sql).getReason());
        }
        Assertions.assertEquals(2, executionPlan("CREATE TABLE t (id INT); ALTER TABLE t ADD COLUMN c INT;").getUnits().size());
    }

    @Test
    public void executionPlanAllowsSessionFunctionsInsideSelfContainedTransaction() {
        // 事务单元内 BEGIN..COMMIT 与语句跑在同一会话上，行数、自增值等会话状态取值确定。
        SqlExecutionUnitPlan plan = executionPlan("BEGIN; INSERT INTO t(id) VALUES (1); SELECT LAST_INSERT_ID();"
            + " SELECT ROW_COUNT(); COMMIT;");
        Assertions.assertEquals(1, plan.getUnits().size());
        Assertions.assertEquals("TRANSACTION", plan.getUnits().get(0).getKind());
        Assertions.assertEquals(List.of(1, 2, 3, 4, 5),
            plan.getUnits().get(0).getStatements().stream().map(sql -> sql.getStatementOrder()).toList());
        // 事务结束后换回独立语句单元，会话状态不再可复现。
        Assertions.assertEquals("SESSION_DEPENDENCY", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("BEGIN; INSERT INTO t(id) VALUES (1); COMMIT; INSERT INTO u(id) VALUES (ROW_COUNT());")).getReason());
        Assertions.assertEquals("SESSION_DEPENDENCY", Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("BEGIN; SET autocommit=0; COMMIT;")).getReason());
    }

    @Test
    public void executionPlanRejectsProcedureBodiesRatherThanInferringTransactions() {
        Assertions.assertThrows(SqlExecutionPlanException.class,
            () -> executionPlan("CREATE PROCEDURE p() BEGIN UPDATE t SET n=1; END;"));
        Assertions.assertThrows(SqlExecutionPlanException.class, () -> executionPlan("CALL p();"));
    }

    @Test
    public void executionUnitCapabilityIsExplicitAndKeepsSplitSpiFunctional() {
        SplitAnalysisSpi unsupported = (reader, args, line, column) -> Stream.empty();
        Assertions.assertFalse(unsupported.supportsExecutionUnits());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> unsupported.planExecutionUnits(List.of()));
        Assertions.assertTrue(new MySqlEngineSpi(null).splitAnalysisSpi(SqlParserParameters.empty()).supportsExecutionUnits());
    }

    private static SqlExecutionUnitPlan executionPlan(String sql) {
        SplitAnalysisSpi spi = new MySqlEngineSpi(null).splitAnalysisSpi(parserParameters(""));
        try (StringReader reader = new StringReader(sql); var scripts = spi.splitScriptStream(reader, List.of(), 1, 0)) {
            return spi.planExecutionUnits(scripts.toList());
        }
    }

    private static SqlParserParameters parserParameters(String sqlMode) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(SqlParserParameters.VERSION, "8.4.10");
        values.put(SqlParserParameters.SQL_MODE, sqlMode);
        return new SqlParserParameters(values);
    }

    private static MetaService metaService() {
        return new MetaService() {
            @Override
            public List<MetaCol> fetchTableColumns(String uid, long dsId, Map<UmiTypes, Object> levelsParam, String tableName) {
                MetaCol column = new MetaCol();
                column.setTable(tableName);
                column.setColumn("id");
                return List.of(column);
            }

            @Override
            public List<MetaObj> cachedObjectNames(String puid, String uid, long dsId, List<UmiTypes> levels, Map<UmiTypes, Object> levelsParam) {
                return List.of();
            }
        };
    }

}
