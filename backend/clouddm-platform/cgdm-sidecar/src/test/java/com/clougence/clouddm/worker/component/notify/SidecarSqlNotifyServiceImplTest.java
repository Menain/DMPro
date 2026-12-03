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
package com.clougence.clouddm.worker.component.notify;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.console.sqlaudit.SqlExecNotifyDTO;
import com.clougence.clouddm.api.console.sqlaudit.SqlStatus;
import com.clougence.clouddm.api.console.sqlaudit.Type;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultMessage;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultPhase;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultPhaseType;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSet;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultSetCount;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultType;
import com.clougence.clouddm.sdk.execute.session.MessageLevel;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.utils.JsonUtils;

/** 查询类 SQL 的审计结果必须带“返回总条数”，且只写一条 SQL_END。 */
public class SidecarSqlNotifyServiceImplTest {

    private static final String            SESSION_ID = "session-1";
    private static final String            QUERY_ID   = "query-1";

    private Path                           cacheFile;
    private FileChannel                    channel;
    private SidecarSqlNotifyServiceImpl    service;
    private QueryRequest                   query;

    @Before
    public void setUp() throws Exception {
        this.cacheFile = Files.createTempFile("sql-notify", ".cache");
        this.channel = FileChannel.open(this.cacheFile, StandardOpenOption.READ, StandardOpenOption.WRITE);
        this.service = new SidecarSqlNotifyServiceImpl();
        ReflectionTestUtils.setField(this.service, "cacheChannel", this.channel);
        ReflectionTestUtils.setField(this.service, "confirmedOffset", 0L);

        this.query = new QueryRequest();
        this.query.setQueryId(QUERY_ID);
        this.query.setQueryBody("select * from t");
    }

    @After
    public void tearDown() throws Exception {
        this.channel.close();
        Files.deleteIfExists(this.cacheFile);
    }

    @Test
    public void selectRecordsTotalFetchedRowsInSqlEnd() throws Exception {
        this.service.finishForQuery(this.query, resultSet(3), false);
        this.service.finishForQuery(this.query, rowsCount(7), false);
        // 流式/分页期间的行数只累计，不得提前生成 SQL_END。
        assertTrue(this.events().isEmpty());

        this.service.finishForQuery(this.query, phaseAfter(), false);

        List<SqlExecNotifyDTO> events = this.events();
        assertEquals(1, events.size());
        SqlExecNotifyDTO event = events.get(0);
        assertEquals(Type.SQL_END, event.getType());
        assertEquals(SqlStatus.SUCCESS, event.getStatus());
        assertEquals(QUERY_ID, event.getQueryId());
        assertEquals(SESSION_ID, event.getSessionId());
        assertEquals(7L, event.getAffectLine());
    }

    @Test
    public void emptyResultStillRecordsZeroRows() throws Exception {
        this.service.finishForQuery(this.query, resultSet(0), false);
        this.service.finishForQuery(this.query, phaseAfter(), false);

        List<SqlExecNotifyDTO> events = this.events();
        assertEquals(1, events.size());
        assertEquals(SqlStatus.SUCCESS, events.get(0).getStatus());
        assertEquals(0L, events.get(0).getAffectLine());
    }

    @Test
    public void progressInfoDoesNotCompleteAudit() throws Exception {
        ResultMessage progress = new ResultMessage();
        progress.setResultType(ResultType.Message);
        progress.setSessionId(SESSION_ID);
        progress.setQueryId(QUERY_ID);
        progress.setLevel(MessageLevel.Info);
        progress.setMessage("Waiting for receive result. (3.0 seconds have passed.)");
        progress.setNotify(false);

        this.service.finishForQuery(this.query, progress, false);
        assertTrue("执行中的进度提示不能把 SQL 提前记成完成", this.events().isEmpty());
    }

    @Test
    public void failureDropsCachedRowsAndRecordsFailure() throws Exception {
        this.service.finishForQuery(this.query, resultSet(5), false);
        this.service.finishForQuery(this.query, errorMessage("boom"), false);

        List<SqlExecNotifyDTO> events = this.events();
        assertEquals(1, events.size());
        assertEquals(SqlStatus.FAILURE, events.get(0).getStatus());
        assertEquals(0L, events.get(0).getAffectLine());
        assertTrue(events.get(0).getMessage().contains("boom"));
    }

    private ResultSet resultSet(int fetchCount) {
        ResultSet result = new ResultSet();
        result.setResultType(ResultType.ResultSet);
        result.setSessionId(SESSION_ID);
        result.setQueryId(QUERY_ID);
        result.setFetchCount(fetchCount);
        return result;
    }

    private ResultSetCount rowsCount(int fetchCount) {
        ResultSetCount result = new ResultSetCount();
        result.setResultType(ResultType.ResultSetRows);
        result.setSessionId(SESSION_ID);
        result.setQueryId(QUERY_ID);
        result.setFetchCount(fetchCount);
        return result;
    }

    private ResultPhase phaseAfter() {
        ResultPhase result = new ResultPhase();
        result.setResultType(ResultType.Phase);
        result.setSessionId(SESSION_ID);
        result.setQueryId(QUERY_ID);
        result.setPhaseType(ResultPhaseType.After);
        return result;
    }

    private ResultMessage errorMessage(String message) {
        ResultMessage result = new ResultMessage();
        result.setResultType(ResultType.Message);
        result.setSessionId(SESSION_ID);
        result.setQueryId(QUERY_ID);
        result.setLevel(MessageLevel.Error);
        result.setMessage(message);
        return result;
    }

    private List<SqlExecNotifyDTO> events() throws IOException {
        this.channel.force(false);
        long size = this.channel.size();
        List<SqlExecNotifyDTO> events = new ArrayList<>();
        long position = 0;
        while (position + Integer.BYTES <= size) {
            ByteBuffer length = ByteBuffer.allocate(Integer.BYTES);
            this.channel.read(length, position);
            length.flip();
            int dataLength = length.getInt();
            ByteBuffer content = ByteBuffer.allocate(dataLength);
            this.channel.read(content, position + Integer.BYTES);
            events.add(JsonUtils.toObj(new String(content.array(), StandardCharsets.UTF_8), SqlExecNotifyDTO.class));
            position += Integer.BYTES + dataLength;
        }
        return events;
    }
}