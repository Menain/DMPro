/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.console.web.component.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.io.Reader;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.governance.GovSplitResult;
import com.clougence.clouddm.console.web.component.governance.GovStmtRow;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.platform.dal.model.dbchange.ChangeType;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

public class GovStmtSplitServiceImplTest {

    private GovStmtSplitServiceImpl service;
    private QueryAnalysisService     queryAnalysisService;

    @Before
    public void setUp() {
        service = new GovStmtSplitServiceImpl();
        queryAnalysisService = mock(QueryAnalysisService.class);
        ReflectionTestUtils.setField(service, "queryAnalysisService", queryAnalysisService);
    }

    @Test
    public void pureDdl_changeTypeDdl() {
        mockSplit(createScript(0, Set.of(SplitQueryType.CREATE_TABLE), "CREATE TABLE foo (id INT)"));
        GovSplitResult result = service.split(mockDsConfig(), "CREATE TABLE foo (id INT)");
        assertEquals(ChangeType.DDL, result.getChangeType());
        assertEquals(1, result.getStmts().size());
        assertEquals(1, result.getStmts().get(0).getStmtIndex());
        assertEquals("CREATE TABLE foo (id INT)", result.getStmts().get(0).getStmtText());
        assertEquals(GovSqlHashUtils.hash("CREATE TABLE foo (id INT)"), result.getStmts().get(0).getStmtHash());
        assertEquals(ChangeType.DDL, result.getStmts().get(0).getChangeType());
    }

    @Test
    public void pureDml_changeTypeDml() {
        mockSplit(createScript(0, Set.of(SplitQueryType.INSERT), "INSERT INTO foo VALUES (1)"));
        GovSplitResult result = service.split(mockDsConfig(), "INSERT INTO foo VALUES (1)");
        assertEquals(ChangeType.DML, result.getChangeType());
        assertEquals(ChangeType.DML, result.getStmts().get(0).getChangeType());
    }

    @Test
    public void mixedDdlDml_changeTypeMixed_perStmtTypes() {
        mockSplit(
            createScript(0, Set.of(SplitQueryType.CREATE_TABLE), "CREATE TABLE foo (id INT)"),
            createScript(1, Set.of(SplitQueryType.INSERT), "INSERT INTO foo VALUES (1)")
        );
        GovSplitResult result = service.split(mockDsConfig(), "CREATE TABLE foo (id INT);\nINSERT INTO foo VALUES (1)");
        assertEquals(ChangeType.MIXED, result.getChangeType());
        assertEquals(2, result.getStmts().size());
        assertEquals(1, result.getStmts().get(0).getStmtIndex());
        assertEquals(2, result.getStmts().get(1).getStmtIndex());
        // Per-statement types: stmt 1 is DDL, stmt 2 is DML
        assertEquals(ChangeType.DDL, result.getStmts().get(0).getChangeType());
        assertEquals(ChangeType.DML, result.getStmts().get(1).getChangeType());
    }

    @Test
    public void selectStatement_acceptedAsDml() {
        // SELECT 归入 DML/DQL 家族：工单的 changeType 与 RiskAssessor 的统计口径一致，纯查询可以成单。
        mockSplit(createScript(0, Set.of(SplitQueryType.SELECT), "SELECT * FROM foo"));
        GovSplitResult result = service.split(mockDsConfig(), "SELECT * FROM foo");
        assertEquals(ChangeType.DML, result.getChangeType());
        assertEquals(1, result.getStmts().size());
        assertEquals(ChangeType.DML, result.getStmts().get(0).getChangeType());
        assertFalse("SELECT 是 DML 家族的语句，不按 readOnly 处理", result.getStmts().get(0).isReadOnly());
    }

    @Test
    public void metadataRead_rejectedWhenAlone() {
        // A read-only statement only ever accompanies a change: on its own it would turn the ticket
        // into a plain query executed through the change process.
        mockSplit(createScript(0, Set.of(SplitQueryType.METADATA), "SHOW COLUMNS FROM foo"));
        try {
            service.split(mockDsConfig(), "SHOW COLUMNS FROM foo");
            fail("Should reject a metadata read with no DDL/DML");
        } catch (ErrorMessageException e) {
            assertTrue(e.getMessage().contains("at least one"));
        }
    }

    @Test
    public void metadataRead_acceptedAlongsideDdl_flaggedReadOnly() {
        mockSplit(
            createScript(0, Set.of(SplitQueryType.METADATA), "DESC TABLE foo"),
            createScript(1, Set.of(SplitQueryType.ALTER_TABLE), "ALTER TABLE foo ADD COLUMN bar INT")
        );
        GovSplitResult result = service.split(mockDsConfig(), "DESC TABLE foo;\nALTER TABLE foo ADD COLUMN bar INT");
        assertEquals(ChangeType.DDL, result.getChangeType());
        assertEquals(2, result.getStmts().size());
        GovStmtRow read = result.getStmts().get(0);
        assertTrue(read.isReadOnly());
        assertNull("只读语句不冒充 DDL/DML 变更", read.getChangeType());
        assertFalse(result.getStmts().get(1).isReadOnly());
        assertEquals(ChangeType.DDL, result.getStmts().get(1).getChangeType());
    }

    @Test
    public void privilegeRead_rejected() {
        // SHOW GRANTS / SHOW PRIVILEGES parse as PRIVILEGE_READ: read-only, but not a schema-metadata
        // lookup, so the ticket refuses it even beside a real change.
        mockSplit(
            createScript(0, Set.of(SplitQueryType.PRIVILEGE_READ), "SHOW GRANTS FOR 'u'@'%'"),
            createScript(1, Set.of(SplitQueryType.INSERT), "INSERT INTO foo VALUES (1)")
        );
        try {
            service.split(mockDsConfig(), "SHOW GRANTS FOR 'u'@'%';\nINSERT INTO foo VALUES (1)");
            fail("Should reject SHOW GRANTS");
        } catch (ErrorMessageException e) {
            assertTrue(e.getMessage().contains("rejected statement type"));
        }
    }

    @Test
    public void isMetadataReadType_onlyMetadata() {
        assertTrue(GovStmtSplitServiceImpl.isMetadataReadType(SplitQueryType.METADATA));
        assertFalse(GovStmtSplitServiceImpl.isMetadataReadType(SplitQueryType.PRIVILEGE_READ));
        assertFalse(GovStmtSplitServiceImpl.isMetadataReadType(SplitQueryType.PERFORMANCE));
        assertFalse(GovStmtSplitServiceImpl.isMetadataReadType(SplitQueryType.SELECT));
    }

    @Test
    public void emptySplit_rejected() {
        when(queryAnalysisService.analysisSplitStream(any(), any(Reader.class), anyList(), anyInt(), anyInt()))
            .thenReturn(Stream.empty());
        try {
            service.split(mockDsConfig(), "");
            fail("Should reject empty SQL");
        } catch (ErrorMessageException e) {
            assertTrue(e.getMessage().contains("at least one"));
        }
    }

    @Test
    public void multipleDml_statementsIndexedFromOne() {
        mockSplit(
            createScript(0, Set.of(SplitQueryType.INSERT), "INSERT INTO a VALUES (1)"),
            createScript(1, Set.of(SplitQueryType.UPDATE), "UPDATE b SET v = 2"),
            createScript(2, Set.of(SplitQueryType.DELETE), "DELETE FROM c WHERE v = 3")
        );
        GovSplitResult result = service.split(mockDsConfig(), "INSERT INTO a VALUES (1); UPDATE b SET v = 2; DELETE FROM c WHERE v = 3");
        assertEquals(ChangeType.DML, result.getChangeType());
        assertEquals(3, result.getStmts().size());
        assertEquals(1, result.getStmts().get(0).getStmtIndex());
        assertEquals(2, result.getStmts().get(1).getStmtIndex());
        assertEquals(3, result.getStmts().get(2).getStmtIndex());
    }

    @Test
    public void alterTable_treatedAsDdl() {
        mockSplit(createScript(0, Set.of(SplitQueryType.ALTER_TABLE), "ALTER TABLE foo ADD COLUMN bar INT"));
        GovSplitResult result = service.split(mockDsConfig(), "ALTER TABLE foo ADD COLUMN bar INT");
        assertEquals(ChangeType.DDL, result.getChangeType());
    }

    @Test
    public void dropTable_treatedAsDdl() {
        mockSplit(createScript(0, Set.of(SplitQueryType.DROP_TABLE), "DROP TABLE foo"));
        GovSplitResult result = service.split(mockDsConfig(), "DROP TABLE foo");
        assertEquals(ChangeType.DDL, result.getChangeType());
    }

    @Test
    public void merge_treatedAsDml() {
        mockSplit(createScript(0, Set.of(SplitQueryType.MERGE), "MERGE INTO foo USING bar ..."));
        GovSplitResult result = service.split(mockDsConfig(), "MERGE INTO foo USING bar ...");
        assertEquals(ChangeType.DML, result.getChangeType());
    }

    @Test
    public void stmtHash_matchesGovSqlHashUtils() {
        String sql = "CREATE TABLE foo (id INT)";
        mockSplit(createScript(0, Set.of(SplitQueryType.CREATE_TABLE), sql));
        GovSplitResult result = service.split(mockDsConfig(), sql);
        assertEquals(GovSqlHashUtils.hash(sql), result.getStmts().get(0).getStmtHash());
    }

    // --- helpers ---

    private void mockSplit(SplitScript... scripts) {
        when(queryAnalysisService.analysisSplitStream(any(), any(Reader.class), any(), anyInt(), anyInt()))
            .thenReturn(Stream.of(scripts));
    }

    private static SplitScript createScript(long index, Set<SplitQueryType> type, String script) {
        SplitScript s = new SplitScript();
        s.setIndex(index);
        s.setType(type);
        s.setScript(script);
        return s;
    }

    private static DataSourceConfig mockDsConfig() {
        return new DataSourceConfig();
    }
}
