package com.clougence.clouddm.worker.component.autoexec;

import static org.junit.Assert.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.console.autoexec.SqlUnitResultRService;
import com.clougence.clouddm.api.sidecar.autoexec.*;
import com.clougence.clouddm.api.sidecar.session.execute.AsyncWaitResult;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultCount;
import com.clougence.clouddm.sdk.execute.resultset.echo.ResultMessage;
import com.clougence.clouddm.sdk.execute.session.MessageLevel;
import com.clougence.clouddm.sdk.execute.session.QueryRequest;
import com.clougence.clouddm.sdk.execute.session.SessionCallback;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.worker.component.session.SessionAgent;

public class SqlUnitJobTest {
    private SqlUnitJob worker;
    private SessionAgent session;
    private SqlUnitResultRService results;
    private WorkerIdentity identity;
    private Connection connection;
    private PreparedStatement probe;
    private ResultSet rows;
    private final List<String> executed = new ArrayList<>();
    private final AtomicInteger index = new AtomicInteger();

    @Before
    public void setUp() throws Exception {
        worker = new SqlUnitJob();
        session = mock(SessionAgent.class);
        results = mock(SqlUnitResultRService.class);
        identity = mock(WorkerIdentity.class);
        ReflectionTestUtils.setField(worker, "resultService", results);
        when(results.startUnit(any(), anyLong(), anyString(), anyInt(), anyString())).thenReturn(true);
        when(results.progressUnit(any(), any())).thenReturn(true);
        when(results.finishUnit(any(), any())).thenReturn(true);
        when(results.finishUnitJob(any(), anyLong(), anyString(), anyString(), nullable(String.class))).thenReturn(true);
        AsyncWaitResult accepted = new AsyncWaitResult();
        accepted.setSuccess(true);
        when(session.submitQueries(anyString(), anyList())).thenAnswer(call -> {
            List<QueryRequest> requests = call.getArgument(1);
            executed.add(requests.get(0).getQueryBody());
            index.incrementAndGet();
            return accepted;
        });
        when(session.popList()).thenAnswer(call -> {
            ResultCount count = new ResultCount();
            count.setUpdateCount(1);
            return List.of(count);
        });
        connection = mock(Connection.class);
        probe = mock(PreparedStatement.class);
        rows = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(probe);
        when(probe.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("InnoDB");
        when(rows.getLong(1)).thenReturn(0L);
        when(session.executeQuery(any(SessionCallback.class))).thenAnswer(call -> {
            SessionCallback<?> callback = call.getArgument(0);
            return callback.doCallback(connection);
        });
    }

    @Test
    public void capturesEpochMicrosecondsForUnitAndStatementResults() {
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1")), session, identity);
        SqlUnitResultDTO result = terminal();
        assertNotNull(result.getStartedAtMicros());
        assertTrue(result.getFinishedAtMicros() >= result.getStartedAtMicros());
        assertTrue(Math.abs(result.getStartedAtMicros() / 1000 - result.getStartedAt()) < 1000);
        assertNotNull(result.getStatements().get(0).getStartedAtMicros());
        assertTrue(result.getStatements().get(0).getFinishedAtMicros() >= result.getStatements().get(0).getStartedAtMicros());
    }

    @Test
    public void ordinaryUnitsHaveNoImplicitTransactionAndPersistBeforeNext() throws Exception {
        List<String> events = new ArrayList<>();
        doAnswer(call -> { events.add("persist"); return true; }).when(results).finishUnit(any(), any());
        AsyncWaitResult accepted = new AsyncWaitResult();
        accepted.setSuccess(true);
        doAnswer(call -> { events.add("execute"); return accepted; }).when(session).submitQueries(anyString(), anyList());
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1"), statementUnit("b", "UPDATE b SET x=2")), session, identity);
        assertEquals(List.of("execute", "persist", "execute", "persist"), events);
        verify(session, never()).setAutoCommit(false);
        verify(session, never()).commit();
        verify(session, never()).rollback();
        verify(session, times(1)).setAutoCommit(true);
        verify(session).close();
    }

    @Test
    public void failedTransactionRollsBackWholeUnitAndStopsSuffix() throws Exception {
        when(session.getLastExecutionFailure()).thenAnswer(call -> {
            if (index.get() == 3) return new SQLException("duplicate", "23000");
            return null;
        });
        worker.execute(job(transactionUnit("tx"), statementUnit("suffix", "DELETE FROM c")), session, identity);
        assertEquals(List.of("BEGIN", "UPDATE a SET x=1", "UPDATE b SET x=2"), executed);
        verify(session).rollback();
        verify(session, never()).commit();
        SqlUnitResultDTO result = terminal();
        assertEquals("ROLLED_BACK", result.getStatus());
        assertTrue(result.isRollbackConfirmed());
        assertEquals("ROLLED_BACK", result.getStatements().get(1).getStatus());
        assertEquals("FAILED", result.getStatements().get(2).getStatus());
        assertEquals("PENDING", result.getStatements().get(3).getStatus());
    }

    @Test
    public void commitResponseLostDoesNotRollbackOrRestoreAutocommit() throws Exception {
        doThrow(new IllegalStateException(new SQLException("lost commit", "08006"))).when(session).commit();
        worker.execute(job(transactionUnit("tx"), statementUnit("suffix", "DELETE FROM c")), session, identity);
        assertEquals("UNKNOWN", terminal().getStatus());
        verify(session, never()).rollback();
        verify(session, times(1)).setAutoCommit(true);
        assertEquals(3, executed.size());
    }

    @Test
    public void failedRollbackRemainsUnknown() throws Exception {
        when(session.getLastExecutionFailure()).thenAnswer(call -> index.get() == 2 ? new SQLException("bad", "42000") : null);
        doThrow(new IllegalStateException("rollback lost")).when(session).rollback();
        worker.execute(job(transactionUnit("tx")), session, identity);
        assertEquals("UNKNOWN", terminal().getStatus());
        assertFalse(terminal().isRollbackConfirmed());
        verify(session, times(1)).setAutoCommit(true);
    }

    @Test
    public void appliedFirstTransactionIsNotMarkedRolledBackWhenSecondFails() throws Exception {
        when(session.getLastExecutionFailure()).thenAnswer(call -> index.get() == 5 ? new SQLException("bad", "42000") : null);
        worker.execute(job(transactionUnit("one"), transactionUnit("two")), session, identity);
        ArgumentCaptor<SqlUnitResultDTO> captured = ArgumentCaptor.forClass(SqlUnitResultDTO.class);
        verify(results, times(2)).finishUnit(eq(identity), captured.capture());
        assertEquals("SUCCESS", captured.getAllValues().get(0).getStatus());
        assertEquals("SUCCESS", captured.getAllValues().get(0).getStatements().get(1).getStatus());
        assertEquals("ROLLED_BACK", captured.getAllValues().get(1).getStatus());
        verify(session, times(1)).commit();
        verify(session, times(1)).rollback();
    }

    @Test
    public void lostTerminalAcknowledgementCannotExecuteNextUnit() throws Exception {
        when(results.finishUnit(any(), any())).thenThrow(new IllegalStateException("ack lost"));
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1"), statementUnit("b", "UPDATE b SET x=2")), session, identity);
        assertEquals(List.of("UPDATE a SET x=1"), executed);
        verify(results).finishUnitJob(eq(identity), eq(12L), eq("attempt"), eq("UNKNOWN"), anyString());
    }

    @Test
    public void deniedStartGrantDoesNotExecuteSql() throws Exception {
        when(results.startUnit(any(), anyLong(), anyString(), anyInt(), anyString())).thenReturn(false);
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1")), session, identity);
        assertTrue(executed.isEmpty());
        verify(session).close();
        verify(results, never()).finishUnit(any(), any());
    }

    @Test
    public void lostProgressAcknowledgementHaltsAndDoesNotRetryTransaction() throws Exception {
        when(results.progressUnit(any(), any())).thenThrow(new IllegalStateException("progress lost"));
        worker.execute(job(transactionUnit("tx")), session, identity);
        assertEquals(List.of("BEGIN"), executed);
        verify(session).rollback();
        assertEquals("UNKNOWN", terminal().getStatus());
    }

    @Test
    public void explicitRollbackDoesNotClaimSuccess() throws Exception {
        SqlUnitTaskDTO tx = transactionUnit("tx");
        tx.getStatements().get(3).setControl("ROLLBACK");
        worker.execute(job(tx), session, identity);
        assertEquals("USER_ROLLED_BACK", terminal().getStatus());
        assertEquals("ROLLED_BACK", terminal().getStatements().get(1).getStatus());
        verify(session, never()).commit();
    }

    @Test
    public void unknownAffectedRowCountIsNotConvertedToZero() throws Exception {
        ResultCount count = new ResultCount();
        count.setUpdateCount(-1);
        when(session.popList()).thenReturn(List.of(count));
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1")), session, identity);
        assertNull(terminal().getStatements().get(0).getAffectedRows());
    }

    @Test
    public void transactionMetadataFailureExecutesNothing() throws Exception {
        when(rows.getString(1)).thenReturn("MyISAM");
        worker.execute(job(transactionUnit("tx")), session, identity);
        assertTrue(executed.isEmpty());
        assertEquals("FAILED", terminal().getStatus());
        verify(session, never()).rollback();
    }

    @Test
    public void definiteOrdinaryDmlRejectionMayBeRevisedWithoutBlindRetry() throws Exception {
        when(session.getLastExecutionFailure()).thenReturn(new SQLException("duplicate", "23000"));
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1"), statementUnit("later", "UPDATE b SET x=2")), session, identity);
        assertEquals("FAILED", terminal().getStatus());
        assertEquals(1, executed.size());
        verify(session, never()).rollback();
    }

    @Test
    public void resultStreamDatabaseErrorIsClassifiedAsFailedForCorrection() throws Exception {
        ResultMessage error = new ResultMessage();
        error.setLevel(MessageLevel.Error);
        error.setMessage("Unknown column 'missing' in 'field list'");
        when(session.popList()).thenReturn(List.of(error));
        worker.execute(job(statementUnit("a", "UPDATE a SET missing=1"), statementUnit("later", "UPDATE b SET x=2")), session, identity);
        assertEquals("FAILED", terminal().getStatus());
        assertEquals("FAILED", terminal().getStatements().get(0).getStatus());
        assertEquals(1, executed.size());
    }

    @Test
    public void ordinaryDdlFailureRemainsUnknownEvenWithTransactionalTarget() throws Exception {
        SqlUnitTaskDTO unit = statementUnit("ddl", "ALTER TABLE a ADD COLUMN x INT");
        unit.getStatements().get(0).getRequest().setQueryTypes(EnumSet.of(SplitQueryType.ALTER_TABLE));
        when(session.getLastExecutionFailure()).thenReturn(new SQLException("DDL rejected", "42000"));
        worker.execute(job(unit), session, identity);
        assertEquals("UNKNOWN", terminal().getStatus());
    }

    @Test
    public void rejectedStatementOnMissingTableIsFailedForCorrection() throws Exception {
        when(rows.next()).thenReturn(false);
        when(session.getLastExecutionFailure()).thenReturn(new SQLException("Table 'db.a' doesn't exist", "42S02"));
        worker.execute(job(statementUnit("a", "INSERT INTO a VALUES (1)"), statementUnit("later", "UPDATE b SET x=2")), session, identity);
        assertEquals("FAILED", terminal().getStatus());
        assertEquals("FAILED", terminal().getStatements().get(0).getStatus());
        assertEquals(1, executed.size());
    }

    @Test
    public void rejectedDdlOnMissingTableIsFailedForCorrection() throws Exception {
        SqlUnitTaskDTO unit = statementUnit("ddl", "ALTER TABLE a ADD COLUMN x INT");
        unit.getStatements().get(0).getRequest().setQueryTypes(EnumSet.of(SplitQueryType.ALTER_TABLE));
        when(rows.next()).thenReturn(false);
        when(session.getLastExecutionFailure()).thenReturn(new SQLException("Table 'db.a' doesn't exist", "42S02"));
        worker.execute(job(unit), session, identity);
        assertEquals("FAILED", terminal().getStatus());
    }

    @Test
    public void nontransactionalOrdinaryDmlFailureRemainsUnknown() throws Exception {
        when(rows.getString(1)).thenReturn("MyISAM");
        when(session.getLastExecutionFailure()).thenReturn(new SQLException("duplicate", "23000"));
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1")), session, identity);
        assertEquals("UNKNOWN", terminal().getStatus());
    }

    @Test
    public void triggerSideEffectsKeepFailedTransactionUnknownAfterRollback() throws Exception {
        when(rows.getLong(1)).thenReturn(1L);
        when(session.getLastExecutionFailure()).thenAnswer(call -> index.get() == 2 ? new SQLException("bad", "42000") : null);
        worker.execute(job(transactionUnit("tx")), session, identity);
        verify(session).rollback();
        assertEquals("UNKNOWN", terminal().getStatus());
        assertTrue(terminal().isRollbackConfirmed());
    }

    @Test
    public void explicitRollbackFailureIsNotAutomaticallyRetried() throws Exception {
        SqlUnitTaskDTO tx = transactionUnit("tx");
        tx.getStatements().get(3).setControl("ROLLBACK");
        doThrow(new IllegalStateException("rollback result lost")).when(session).rollback();
        worker.execute(job(tx), session, identity);
        verify(session, times(1)).rollback();
        assertEquals("UNKNOWN", terminal().getStatus());
    }

    @Test
    public void pauseDuringOrdinarySqlStopsSuffixAndRequiresVerification() throws Exception {
        AsyncWaitResult accepted = new AsyncWaitResult();
        accepted.setSuccess(true);
        doAnswer(call -> { worker.pause(); return accepted; }).when(session).submitQueries(anyString(), anyList());
        worker.execute(job(statementUnit("a", "UPDATE a SET x=1"), statementUnit("b", "UPDATE b SET x=2")), session, identity);
        assertEquals("UNKNOWN", terminal().getStatus());
        verify(session, times(1)).submitQueries(anyString(), anyList());
    }

    @Test
    public void stoppedProofFencesDelayedDispatchBeforeCreatingSession() {
        SqlUnitJobManager manager = new SqlUnitJobManager();
        org.springframework.context.ApplicationContext application = mock(org.springframework.context.ApplicationContext.class);
        ReflectionTestUtils.setField(manager, "applicationContext", application);
        assertTrue(manager.isStopped(12L, "attempt"));
        manager.submit(job(statementUnit("a", "UPDATE a SET x=1")));
        verifyNoInteractions(application);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void queuedOrRunningWorkerPreventsStoppedProof() {
        SqlUnitJobManager manager = new SqlUnitJobManager();
        java.util.Map<Long, SqlUnitJob> active = (java.util.Map<Long, SqlUnitJob>) ReflectionTestUtils.getField(manager, "active");
        active.put(12L, worker);
        assertFalse(manager.isStopped(12L, "attempt"));
        active.remove(12L);
        assertTrue(manager.isStopped(12L, "attempt"));
    }

    private SqlUnitResultDTO terminal() {
        ArgumentCaptor<SqlUnitResultDTO> captured = ArgumentCaptor.forClass(SqlUnitResultDTO.class);
        verify(results, atLeastOnce()).finishUnit(eq(identity), captured.capture());
        return captured.getValue();
    }

    @Test
    public void concurrencyIncreaseStartsQueuedJobWithoutFillingQueue() throws Exception {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        java.util.concurrent.CountDownLatch firstStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch secondStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try {
            executor.resize(1);
            executor.execute(1L, () -> { firstStarted.countDown(); awaitExecutionLatch(release); });
            assertTrue(firstStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
            executor.execute(2L, () -> { secondStarted.countDown(); awaitExecutionLatch(release); });
            assertEquals(1, executor.snapshot().getRunning());
            assertEquals(1, executor.snapshot().getQueued());
            assertEquals(2, executor.snapshot().getDatabases().size());
            executor.resize(2);
            assertTrue(secondStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(2, executor.snapshot().getRunning());
            assertEquals(0, executor.snapshot().getQueued());
        } finally {
            release.countDown();
            executor.stop();
        }
    }

    @Test
    public void concurrencyDecreaseLetsRunningJobsFinishBeforeStartingQueuedJob() throws Exception {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch releaseFirst = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseSecond = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch firstFinished = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch thirdStarted = new java.util.concurrent.CountDownLatch(1);
        try {
            executor.resize(2);
            executor.execute(1L, () -> { started.countDown(); awaitExecutionLatch(releaseFirst); firstFinished.countDown(); });
            executor.execute(1L, () -> { started.countDown(); awaitExecutionLatch(releaseSecond); });
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            executor.resize(1);
            executor.execute(1L, thirdStarted::countDown);
            assertEquals(2, executor.snapshot().getRunning());
            assertEquals(1, executor.snapshot().getConcurrency());
            releaseFirst.countDown();
            assertTrue(firstFinished.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse("remaining running job must retain the only slot", thirdStarted.await(150, java.util.concurrent.TimeUnit.MILLISECONDS));
            releaseSecond.countDown();
            assertTrue(thirdStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            releaseFirst.countDown();
            releaseSecond.countDown();
            executor.stop();
        }
    }

    @Test
    public void sharedQueueIsBoundedAndRejectedTaskDoesNotRemainInMetrics() throws Exception {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        try {
            executor.resize(1);
            executor.execute(1L, () -> { started.countDown(); awaitExecutionLatch(release); });
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            for (int i = 0; i < 200; i++) executor.execute(2L, () -> {});
            assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> executor.execute(3L, () -> fail("rejected job ran")));
            var stats = executor.snapshot();
            assertEquals(1, stats.getRunning());
            assertEquals(200, stats.getQueued());
            assertEquals(1, stats.getRejected());
            assertFalse(stats.getDatabases().stream().anyMatch(db -> Long.valueOf(3L).equals(db.getDsId())));
            assertEquals(1, stats.getConcurrency());
        } finally {
            release.countDown();
            executor.stop();
        }
    }

    @Test
    public void configuredThirtyRunsThirtyTasksAndQueuesTheNext() throws Exception {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        var started = new java.util.concurrent.CountDownLatch(30);
        var release = new java.util.concurrent.CountDownLatch(1);
        var nextStarted = new java.util.concurrent.CountDownLatch(1);
        try {
            executor.resize(30);
            for (int i = 0; i < 30; i++) {
                executor.execute(1L, () -> { started.countDown(); awaitExecutionLatch(release); });
            }
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            executor.execute(2L, nextStarted::countDown);
            assertEquals(30, executor.snapshot().getConcurrency());
            assertEquals(30, executor.snapshot().getRunning());
            assertEquals(1, executor.snapshot().getQueued());
            assertEquals(1L, nextStarted.getCount());
            release.countDown();
            assertTrue(nextStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.stop();
        }
    }

    @Test
    public void configRefreshRetainsLimitOnFailureAndUsesDefaultWhenUnset() {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        var configs = mock(com.clougence.clouddm.api.console.configs.ConfigRService.class);
        ReflectionTestUtils.setField(executor, "configService", configs);
        try {
            var config = new com.clougence.clouddm.sdk.service.config.ConfigData();
            config.setConfigName("sqlExecutionConcurrency");
            config.setConfigValue("30");
            var queueConfig = new com.clougence.clouddm.sdk.service.config.ConfigData();
            queueConfig.setConfigName("sqlExecutionQueueCapacity");
            queueConfig.setConfigValue("400");
            when(configs.fetchSettings(anyList())).thenReturn(List.of(config, queueConfig));
            ReflectionTestUtils.invokeMethod(executor, "refreshConfig");
            assertEquals(30, executor.snapshot().getConcurrency());
            assertEquals(400, executor.snapshot().getQueueCapacity());
            assertNotNull(executor.snapshot().getConfigSyncedAt());
            when(configs.fetchSettings(anyList())).thenThrow(new RuntimeException("offline"));
            ReflectionTestUtils.invokeMethod(executor, "refreshConfig");
            assertEquals(30, executor.snapshot().getConcurrency());
            doReturn(List.of()).when(configs).fetchSettings(anyList());
            ReflectionTestUtils.invokeMethod(executor, "refreshConfig");
            assertEquals(15, executor.snapshot().getConcurrency());
            assertEquals(200, executor.snapshot().getQueueCapacity());
            assertThrows(IllegalArgumentException.class, () -> executor.resize(0));
            assertThrows(IllegalArgumentException.class, () -> executor.resize(-1));
            executor.resize(30);
            assertEquals(30, executor.snapshot().getConcurrency());
            executor.resize(100);
            assertEquals(100, executor.snapshot().getConcurrency());
        } finally {
            executor.stop();
        }
    }

    @Test
    public void queueResizeRetainsAcceptedJobsAndAppliesNewCapacityWithoutRestart() throws Exception {
        SqlExecutionExecutor executor = new SqlExecutionExecutor();
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var completed = new java.util.concurrent.CountDownLatch(4);
        try {
            executor.configure(1, 3);
            executor.execute(1L, () -> { started.countDown(); awaitExecutionLatch(release); });
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            for (int i = 0; i < 3; i++) executor.execute(1L, completed::countDown);
            executor.configure(1, 1);
            assertEquals(3, executor.snapshot().getQueued());
            assertEquals(1, executor.snapshot().getQueueCapacity());
            assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> executor.execute(1L, () -> fail("must stay bounded")));
            executor.configure(1, 4);
            executor.execute(1L, completed::countDown);
            assertEquals(4, executor.snapshot().getQueued());
            assertThrows(IllegalArgumentException.class, () -> executor.configure(2, 0));
            assertThrows(IllegalArgumentException.class, () -> executor.configure(2, 10001));
            assertEquals(1, executor.snapshot().getConcurrency());
            assertEquals(4, executor.snapshot().getQueueCapacity());
            release.countDown();
            assertTrue(completed.await(5, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.stop();
        }
    }

    private static void awaitExecutionLatch(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("execution latch timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    public void databaseLoadUsesReadOnlyMetricsAndExcludesSamplerFromActiveCount() throws Exception {
        var provider = new com.clougence.clouddm.worker.provider.WorkerStatusRServiceProvider();
        var rm = mock(com.clougence.clouddm.worker.component.resource.OnlineDsResourceManager.class);
        var config = new com.clougence.clouddm.base.metadata.ds.DataSourceConfig();
        config.setDataSourceType(com.clougence.clouddm.base.metadata.ds.DataSourceType.MySQL);
        var jdbc = mock(Connection.class);
        var statement = mock(java.sql.Statement.class);
        var statusRows = mock(ResultSet.class);
        var maxRows = mock(ResultSet.class);
        var resource = new com.clougence.drivers.DsObject<Connection>(new java.util.Properties(), jdbc, null);
        doReturn(resource).when(rm).requestResource(config);
        when(jdbc.createStatement()).thenReturn(statement);
        when(statement.executeQuery(startsWith("SHOW GLOBAL STATUS"))).thenReturn(statusRows);
        when(statement.executeQuery("SELECT @@GLOBAL.max_connections")).thenReturn(maxRows);
        when(statusRows.next()).thenReturn(true, true, false);
        when(statusRows.getString(1)).thenReturn("Threads_connected", "Threads_running");
        when(statusRows.getLong(2)).thenReturn(10L, 3L);
        when(maxRows.next()).thenReturn(true);
        when(maxRows.getLong(1)).thenReturn(100L);
        ReflectionTestUtils.setField(provider, "resourceManager", rm);
        var result = provider.databaseLoad(null, config);
        assertEquals("AVAILABLE", result.getStatus());
        assertEquals(Long.valueOf(10), result.getConnections());
        assertEquals(Long.valueOf(2), result.getActiveSessions());
        assertEquals(Long.valueOf(100), result.getMaxConnections());
        verify(statement).setQueryTimeout(3);
        verify(jdbc).close();
        verify(statement).close();
    }

    @Test
    public void databaseLoadFailureNeverReportsZeroAndUnsupportedTypeNeverConnects() throws Exception {
        var provider = new com.clougence.clouddm.worker.provider.WorkerStatusRServiceProvider();
        var rm = mock(com.clougence.clouddm.worker.component.resource.OnlineDsResourceManager.class);
        var config = new com.clougence.clouddm.base.metadata.ds.DataSourceConfig();
        config.setDataSourceType(com.clougence.clouddm.base.metadata.ds.DataSourceType.Oracle);
        ReflectionTestUtils.setField(provider, "resourceManager", rm);
        assertEquals("UNSUPPORTED", provider.databaseLoad(null, config).getStatus());
        verifyNoInteractions(rm);
        config = new com.clougence.clouddm.base.metadata.ds.DataSourceConfig();
        config.setDataSourceType(com.clougence.clouddm.base.metadata.ds.DataSourceType.MySQL);
        when(rm.requestResource(config)).thenThrow(new SQLException("connection secret"));
        var load = provider.databaseLoad(null, config);
        assertEquals("UNAVAILABLE", load.getStatus());
        assertNull(load.getConnections());
        assertNull(load.getActiveSessions());
        assertNull(load.getMaxConnections());
    }

    private SqlUnitJobDTO job(SqlUnitTaskDTO... units) {
        SqlUnitJobDTO job = new SqlUnitJobDTO();
        job.setJobId(12L);
        job.setAttemptId("attempt");
        job.setUnits(List.of(units));
        return job;
    }

    private SqlUnitTaskDTO statementUnit(String id, String sql) {
        SqlUnitTaskDTO unit = baseUnit(id);
        unit.setKind("STATEMENT");
        unit.setStatements(List.of(statement(1, null, sql)));
        return unit;
    }

    private SqlUnitTaskDTO transactionUnit(String id) {
        SqlUnitTaskDTO unit = baseUnit(id);
        unit.setKind("TRANSACTION");
        unit.setStatements(List.of(statement(1, "BEGIN", "BEGIN"), statement(2, null, "UPDATE a SET x=1"),
            statement(3, null, "UPDATE b SET x=2"), statement(4, "COMMIT", "COMMIT")));
        return unit;
    }

    private SqlUnitTaskDTO baseUnit(String id) {
        SqlUnitTaskDTO unit = new SqlUnitTaskDTO();
        unit.setUnitId(id);
        unit.setAttemptId("attempt");
        unit.setUnitVersion(1);
        SqlUnitTableDTO table = new SqlUnitTableDTO();
        table.setSchemaName("db");
        table.setTableName("a");
        unit.setTransactionalTables(List.of(table));
        return unit;
    }

    private SqlUnitStatementDTO statement(int order, String control, String sql) {
        SqlUnitStatementDTO statement = new SqlUnitStatementDTO();
        statement.setStatementOrder(order);
        statement.setControl(control);
        QueryRequest request = new QueryRequest();
        request.setQueryBody(sql);
        request.setQueryTypes(EnumSet.of(SplitQueryType.UPDATE));
        statement.setRequest(request);
        return statement;
    }
}
