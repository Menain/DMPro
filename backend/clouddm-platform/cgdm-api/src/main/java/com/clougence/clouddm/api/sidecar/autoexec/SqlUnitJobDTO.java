package com.clougence.clouddm.api.sidecar.autoexec;

import java.util.List;
import com.clougence.clouddm.sdk.execute.session.SessionContextDTO;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlUnitJobDTO {
    private Integer modelVersion = 2;
    private boolean releaseJob;
    private Long jobId;
    private Long dsId;
    private String attemptId;
    private SessionContextDTO contextDTO;
    private List<SqlUnitTaskDTO> units;
}
