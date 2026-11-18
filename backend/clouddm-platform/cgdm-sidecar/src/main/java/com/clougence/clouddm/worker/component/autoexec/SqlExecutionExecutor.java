package com.clougence.clouddm.worker.component.autoexec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Service;
import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.api.console.configs.ConfigRService;
import com.clougence.clouddm.api.sidecar.status.SqlExecutionStatsDTO;
import com.clougence.clouddm.api.sidecar.status.SqlExecutionStatsDTO.DatabaseQueue;
import com.clougence.utils.ThreadUtils;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/** One bounded queue shared by legacy and execution-unit jobs on this worker. */
@Slf4j
@Service
public class SqlExecutionExecutor implements UnifiedPostConstruct {
    @Resource
    private ConfigRService configService;
    private final Map<Task, Boolean> tasks = new ConcurrentHashMap<>();
    private final AtomicLong rejected = new AtomicLong();
    private final ExecutionQueue queue = new ExecutionQueue();
    // Until the first config sync, 1 is safe even if a previous deployment persisted limit=1.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
        1, 1,
        1, TimeUnit.MINUTES, queue,
        ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "SqlExecution-%s"),
        new ThreadPoolExecutor.AbortPolicy());
    private ScheduledExecutorService refresher;
    private volatile Long configSyncedAt;

    @Override
    public synchronized void init() {
        if (refresher != null) return;
        refresher = Executors.newSingleThreadScheduledExecutor(
            ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "SqlExecutionConfig-%s"));
        refresher.scheduleWithFixedDelay(this::refreshConfig, 5, 10, TimeUnit.SECONDS);
    }

    private void refreshConfig() {
        try {
            int limit = SqlExecutionStatsDTO.DEFAULT_CONCURRENCY;
            int capacity = SqlExecutionStatsDTO.QUEUE_CAPACITY;
            var configs = configService.fetchSettings(List.of(SqlExecutionStatsDTO.CONFIG_NAME, SqlExecutionStatsDTO.QUEUE_CONFIG_NAME));
            for (var config : configs) {
                if (SqlExecutionStatsDTO.CONFIG_NAME.equals(config.getConfigName())) {
                    limit = Integer.parseInt(config.getConfigValue());
                }
                if (SqlExecutionStatsDTO.QUEUE_CONFIG_NAME.equals(config.getConfigName())) {
                    capacity = Integer.parseInt(config.getConfigValue());
                }
            }
            configure(limit, capacity);
            configSyncedAt = System.currentTimeMillis();
        } catch (Exception e) {
            // Preserve the last applied limit when console/config is temporarily unavailable.
            log.warn("Cannot refresh SQL execution concurrency: {}", e.getMessage());
        }
    }

    synchronized void resize(int limit) {
        configure(limit, queue.capacity);
    }

    synchronized void configure(int limit, int capacity) {
        if (limit < 1 || limit > SqlExecutionStatsDTO.MAX_CONCURRENCY) {
            throw new IllegalArgumentException("SQL execution concurrency must be a positive integer");
        }
        if (capacity < 1 || capacity > SqlExecutionStatsDTO.MAX_QUEUE_CAPACITY) {
            throw new IllegalArgumentException("SQL execution queue capacity must be between 1 and 10000");
        }
        queue.setCapacity(capacity);
        if (limit > executor.getMaximumPoolSize()) {
            executor.setMaximumPoolSize(limit);
            executor.setCorePoolSize(limit);
        } else {
            executor.setCorePoolSize(limit);
            executor.setMaximumPoolSize(limit);
        }
    }

    public void execute(Long dsId, Runnable body) {
        Task task = new Task(dsId, body);
        tasks.put(task, false);
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            tasks.remove(task);
            rejected.incrementAndGet();
            throw e;
        }
    }

    public SqlExecutionStatsDTO snapshot() {
        SqlExecutionStatsDTO stats = new SqlExecutionStatsDTO();
        Map<Long, DatabaseQueue> byDs = new java.util.HashMap<>();
        tasks.forEach((task, running) -> {
            DatabaseQueue db = byDs.computeIfAbsent(task.dsId, id -> {
                DatabaseQueue row = new DatabaseQueue();
                row.setDsId(id);
                return row;
            });
            if (running) db.setRunning(db.getRunning() + 1);
            else db.setQueued(db.getQueued() + 1);
        });
        stats.setConcurrency(executor.getMaximumPoolSize());
        stats.setRunning(byDs.values().stream().mapToInt(DatabaseQueue::getRunning).sum());
        stats.setQueued(byDs.values().stream().mapToInt(DatabaseQueue::getQueued).sum());
        stats.setQueueCapacity(queue.capacity);
        stats.setCompleted(executor.getCompletedTaskCount());
        stats.setRejected(rejected.get());
        stats.setDatabases(new ArrayList<>(byDs.values()));
        stats.setSampledAt(System.currentTimeMillis());
        stats.setConfigSyncedAt(configSyncedAt);
        return stats;
    }

    @Override
    public synchronized void stop() {
        if (refresher != null) refresher.shutdown();
        executor.shutdown();
    }

    private final class Task implements Runnable {
        private final Long dsId;
        private final Runnable body;
        private Task(Long dsId, Runnable body) { this.dsId = dsId; this.body = body; }
        @Override
        public void run() {
            tasks.put(this, true);
            try { body.run(); }
            finally { tasks.remove(this); }
        }
    }

    /** ThreadPoolExecutor only admits queued work via offer. Shrinking never drops accepted jobs. */
    private static final class ExecutionQueue extends LinkedBlockingQueue<Runnable> {
        private volatile int capacity = SqlExecutionStatsDTO.QUEUE_CAPACITY;
        private ExecutionQueue() { super(SqlExecutionStatsDTO.MAX_QUEUE_CAPACITY); }
        private synchronized void setCapacity(int capacity) { this.capacity = capacity; }
        @Override
        public synchronized boolean offer(Runnable task) {
            if (size() >= capacity) return false;
            return super.offer(task);
        }
        @Override
        public int remainingCapacity() { return Math.max(0, capacity - size()); }
    }
}
