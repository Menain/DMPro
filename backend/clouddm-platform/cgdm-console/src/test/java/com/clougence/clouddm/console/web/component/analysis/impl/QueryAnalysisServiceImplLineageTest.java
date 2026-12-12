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
package com.clougence.clouddm.console.web.component.analysis.impl;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.StringReader;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.AnalysisQueryOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisFeature;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.sql.SqlEngineSpi;
import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.analysis.behavior.BehaviorAnalysisSpi;
import com.clougence.clouddm.sdk.sql.analysis.lineage.LineageAnalysisSpi;
import com.clougence.clouddm.sdk.sql.analysis.lineage.LineageColumn;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

/**
 * 结果列名唯一性约束只作用于会返回结果集的顶层查询；DML 里内嵌的 SELECT
 * （如 INSERT ... SELECT）不产出结果集，允许表达式列重名。
 */
public class QueryAnalysisServiceImplLineageTest {

    @Test
    public void insertSelectWithDuplicatedExpressionColumnsIsAccepted() {
        QueryRequest request = analyze("{INSERT, SELECT}", "INSERT INTO t SELECT 'a', 'a'");

        assertNotNull(request);
        assertTrue(request.getColumnList().containsKey("tool_name"));
    }

    @Test
    public void replaceSelectWithDuplicatedExpressionColumnsIsAccepted() {
        QueryRequest request = analyze("{MERGE, SELECT}", "REPLACE INTO t SELECT 'a', 'a'");

        assertNotNull(request);
    }

    @Test
    public void selectIntoOutfileWithDuplicatedExpressionColumnsIsAccepted() {
        QueryRequest request = analyze("{DATA_EXPORT, SELECT}", "SELECT 'a', 'a' INTO OUTFILE '/tmp/x' FROM t");

        assertNotNull(request);
    }

    @Test
    public void pureSelectWithDuplicatedColumnsIsStillRejected() {
        try {
            analyze("{SELECT}", "SELECT 'a' AS tool_name, 'a' AS tool_name FROM DUAL");
            fail("duplicated result columns must still be rejected for a plain SELECT");
        } catch (ErrorMessageException e) {
            assertNotNull(e.getMessage());
        }
    }

    @Test
    public void selectWithLockModifierIsStillTreatedAsResultSet() {
        try {
            analyze("{SELECT, QUERY_LOCK}", "SELECT 'a' AS tool_name, 'a' AS tool_name FROM t FOR UPDATE");
            fail("duplicated result columns must still be rejected for SELECT ... FOR UPDATE");
        } catch (ErrorMessageException e) {
            assertNotNull(e.getMessage());
        }
    }

    private static QueryRequest analyze(String typeSpec, String sql) {
        Set<SplitQueryType> typeSet = new LinkedHashSet<>();
        for (String name : typeSpec.replace("{", "").replace("}", "").split(",")) {
            typeSet.add(SplitQueryType.valueOf(name.trim()));
        }

        DmDsConfigService configService = mock(DmDsConfigService.class);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi splitSpi = mock(SplitAnalysisSpi.class);
        BehaviorAnalysisSpi behaviorSpi = mock(BehaviorAnalysisSpi.class);
        LineageAnalysisSpi lineageSpi = mock(LineageAnalysisSpi.class);

        SplitScript script = new SplitScript(typeSet, sql, List.of());
        when(configService.fetchSqlEngineSpi(any())).thenReturn(engine);
        when(configService.fetchSqlParserParameters(any(), any())).thenReturn(SqlParserParameters.empty());
        when(engine.splitAnalysisSpi(any())).thenReturn(splitSpi);
        when(engine.behaviorAnalysisSpi(any())).thenReturn(behaviorSpi);
        when(engine.lineageAnalysisSpi(any())).thenReturn(lineageSpi);
        when(splitSpi.splitScriptStream(any(), any(), anyInt(), anyInt())).thenReturn(Stream.of(script));
        when(behaviorSpi.analysisBehaviorStream(any(), any(), anyInt(), anyInt())).thenReturn(Stream.empty());
        when(lineageSpi.analyze(anyString(), any())).thenReturn(List.of(column("tool_name"), column("tool_name")));

        QueryAnalysisServiceImpl service = new QueryAnalysisServiceImpl();
        ReflectionTestUtils.setField(service, "configService", configService);

        AnalysisQueryOptions options = AnalysisQueryOptions.builder()
            .dataSourceId(1L)
            .currentUid("u")
            .skip(QueryAnalysisFeature.REWRITE, QueryAnalysisFeature.MASKING)
            .build();
        try (Stream<QueryRequest> requests = service.analysisRequestsStream(mock(DataSourceConfig.class), new StringReader(sql), List.of(), 1, 0, options)) {
            return requests.findFirst().orElse(null);
        }
    }

    private static LineageColumn column(String name) {
        return new LineageColumn(name, List.of());
    }
}
