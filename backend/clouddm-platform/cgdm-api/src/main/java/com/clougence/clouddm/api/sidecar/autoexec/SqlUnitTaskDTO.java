package com.clougence.clouddm.api.sidecar.autoexec;

import java.util.List;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlUnitTaskDTO {
    private String unitId;
    private String attemptId;
    private Integer unitVersion;
    private String kind;
    private List<SqlUnitStatementDTO> statements;
    private List<SqlUnitTableDTO> transactionalTables;
}
