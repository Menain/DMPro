package com.clougence.clouddm.api.sidecar.autoexec;

import java.util.List;
import java.util.Map;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlUnitResultDTO {
    private Long jobId;
    private String unitId;
    private String attemptId;
    private Integer unitVersion;
    private String status;
    private String message;
    private long startedAt;
    private long finishedAt;
    private Long startedAtMicros;
    private Long finishedAtMicros;
    private boolean rollbackConfirmed;
    private List<SqlUnitStatementResultDTO> statements;
    /** Console-captured post-DDL schema fingerprints; never accepted from a worker. */
    private Map<String, String> schemaCheckpoints;
    /** Console-decided production executor of this unit (gh-ost / DML batch); null = run by the worker. */
    private SqlUnitRouteDTO route;
}
