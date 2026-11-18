package com.clougence.clouddm.api.sidecar.status;

import java.util.List;
import lombok.Data;

@Data
public class SqlExecutionStatsDTO {
    public static final String CONFIG_NAME = "sqlExecutionConcurrency";
    public static final int DEFAULT_CONCURRENCY = 15;
    public static final int MAX_CONCURRENCY = Integer.MAX_VALUE;
    public static final String QUEUE_CONFIG_NAME = "sqlExecutionQueueCapacity";
    public static final int QUEUE_CAPACITY = 200;
    public static final int MAX_QUEUE_CAPACITY = 10000;

    private int concurrency;
    private int running;
    private int queued;
    private int queueCapacity;
    private long completed;
    private long rejected;
    private long sampledAt;
    private Long configSyncedAt;
    private List<DatabaseQueue> databases;

    @Data
    public static class DatabaseQueue {
        private Long dsId;
        private int running;
        private int queued;
    }
}
