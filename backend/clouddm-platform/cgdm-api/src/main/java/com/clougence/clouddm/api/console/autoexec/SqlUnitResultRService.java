package com.clougence.clouddm.api.console.autoexec;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.comm.RSocketApiClass;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;

@RSocketApiClass
public interface SqlUnitResultRService {
    boolean startUnit(WorkerIdentity identity, Long jobId, String unitId, Integer unitVersion, String attemptId);
    boolean progressUnit(WorkerIdentity identity, SqlUnitResultDTO result);
    boolean finishUnit(WorkerIdentity identity, SqlUnitResultDTO result);
    boolean finishUnitJob(WorkerIdentity identity, Long jobId, String attemptId, String status, String message);
}
