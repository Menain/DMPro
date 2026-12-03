package com.clougence.sql.mysql.parser;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.sql.mysql.MySqlEngineSpi;

/**
 * A table-description statement reads schema metadata, not rows: it must classify as METADATA so
 * request analysis never sends it to the lineage/rewrite path (which has no query node to work on
 * and throws "SQL does not contain a supported MySQL query"). These assertions pin the split-time
 * type, which is the input every downstream decision reads.
 */
public class MySplitDescribeTypeTest {

    @Test
    public void describeTableIsMetadataNotSelect() {
        Assertions.assertEquals(Set.of(SplitQueryType.METADATA), typesOf("desc TABLE atomicity_docparsing_test"));
        Assertions.assertEquals(Set.of(SplitQueryType.METADATA), typesOf("describe TABLE atomicity_docparsing_test"));
        Assertions.assertEquals(Set.of(SplitQueryType.METADATA), typesOf("DESC atomicity_docparsing_test"));
    }

    @Test
    public void explainOverStatementStaysSelect() {
        // EXPLAIN over a statement is a query-plan read: it still needs the query tree.
        Assertions.assertEquals(Set.of(SplitQueryType.SELECT), typesOf("EXPLAIN SELECT * FROM t"));
    }

    @Test
    public void privilegeReadsDoNotRideTheMetadataBucket() {
        Assertions.assertEquals(Set.of(SplitQueryType.PRIVILEGE_READ), typesOf("SHOW GRANTS FOR 'u'@'%'"));
        Assertions.assertEquals(Set.of(SplitQueryType.PRIVILEGE_READ), typesOf("SHOW PRIVILEGES"));
    }

    private static Set<SplitQueryType> typesOf(String sql) {
        SplitAnalysisSpi spi = new MySqlEngineSpi(null).splitAnalysisSpi(parserParameters());
        try (StringReader reader = new StringReader(sql); var scripts = spi.splitScriptStream(reader, List.of(), 1, 0)) {
            List<SplitScript> split = scripts.toList();
            Assertions.assertEquals(1, split.size(), "one statement expected for: " + sql);
            return split.get(0).getType();
        }
    }

    private static final Map<String, String> PARSER_VALUES = new LinkedHashMap<>();

    private static SqlParserParameters parserParameters() {
        // Table-form describe exists from 8.0 on; pin a version that carries the rule.
        PARSER_VALUES.put(SqlParserParameters.VERSION, "8.4.10");
        return new SqlParserParameters(PARSER_VALUES);
    }
}
