package com.clougence.clouddm.api.sidecar.autoexec;

import lombok.Getter;
import lombok.Setter;

/** Production executor chosen for one release unit right before it runs; frozen until the unit finishes. */
@Getter
@Setter
public class SqlUnitRouteDTO {
    public static final String TYPE_GHOST     = "GHOST";
    public static final String TYPE_DML_BATCH = "DML_BATCH";

    private String  type;
    private String  tableName;
    /** Rows that triggered the route: TABLE_ROWS for gh-ost, the statement estimate (or TABLE_ROWS) for batches. */
    private Long    rows;
    private Long    rowThreshold;
    private String  keyColumn;
    private String  keyType;
    private Boolean idempotent;
    /** dm_exec_async_task id of the running executor. */
    private Long    taskId;
    /** gh-ost session id (async task bizId). */
    private String  sessionId;
}
