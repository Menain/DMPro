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
package com.clougence.clouddm.console.web.component.pocsync;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.function.Consumer;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.model.fo.editor.query.WsQueryFO;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsQueryResult;
import com.clougence.clouddm.console.web.model.vo.editor.query.WsResultType;
import com.clougence.clouddm.console.web.service.editor.DsQueryEditorService;
import com.clougence.clouddm.console.web.service.editor.query.ConsoleQueryService;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;

public class PocSyncSqlExecutorTest {

    private PocSyncSqlExecutor executor;
    private ConsoleQueryService consoleQueryService;
    private SystemDal            systemDal;

    @Before
    public void setUp() {
        executor = new PocSyncSqlExecutor();
        DsQueryEditorService editorService = mock(DsQueryEditorService.class);
        when(editorService.createSession(anyString(), anyList(), anyBoolean(), any())).thenReturn("session-1");
        consoleQueryService = mock(ConsoleQueryService.class);
        systemDal = mock(SystemDal.class);

        ReflectionTestUtils.setField(executor, "queryEditorService", editorService);
        ReflectionTestUtils.setField(executor, "consoleQueryService", consoleQueryService);
        ReflectionTestUtils.setField(executor, "systemDal", systemDal);
    }

    @Test
    public void execute_appliesConfiguredStatementTimeout() {
        when(systemDal.fetchSystemConf(PocSyncDef.CFG_STATEMENT_TIMEOUT_SECONDS, Integer.class)).thenReturn(900);
        completeQueryOnDone();

        executor.execute("p1", targetDs(), "orders_poc", "ALTER TABLE t ADD COLUMN a int");

        assertEquals(Integer.valueOf(900), captureQuery().getQueryTimeoutSec());
    }

    @Test
    public void execute_fallsBackToDefaultTimeoutWhenUnset() {
        when(systemDal.fetchSystemConf(PocSyncDef.CFG_STATEMENT_TIMEOUT_SECONDS, Integer.class)).thenReturn(null);
        completeQueryOnDone();

        executor.execute("p1", targetDs(), "orders_poc", "ALTER TABLE t ADD COLUMN a int");

        assertEquals(Integer.valueOf(PocSyncDef.DEFAULT_STATEMENT_TIMEOUT_SECONDS), captureQuery().getQueryTimeoutSec());
    }

    @SuppressWarnings("unchecked")
    private void completeQueryOnDone() {
        doAnswer(inv -> {
            WsQueryResult done = new WsQueryResult();
            done.setResultType(WsResultType.Done);
            ((Consumer<WsQueryResult>) inv.getArgument(1)).accept(done);
            return null;
        }).when(consoleQueryService).offerQueryRequest(any(WsQueryFO.class), any(Consumer.class));
    }

    private WsQueryFO captureQuery() {
        ArgumentCaptor<WsQueryFO> captor = ArgumentCaptor.forClass(WsQueryFO.class);
        verify(consoleQueryService).offerQueryRequest(captor.capture(), any(Consumer.class));
        return captor.getValue();
    }

    private static DmDsDO targetDs() {
        DmDsDO ds = new DmDsDO();
        ds.setId(22L);
        ds.setDsEnvId(3L);
        return ds;
    }
}
