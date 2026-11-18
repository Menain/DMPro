package com.clougence.clouddm.api.sidecar.autoexec;

import com.clougence.clouddm.comm.RSocketApiClass;
import com.clougence.clouddm.comm.model.RSocketSendDTO;

/** Separate protocol: an older worker cannot silently execute a unit plan as legacy SQL. */
@RSocketApiClass
public interface SqlUnitExecRService {
    void dispatchUnitJob(RSocketSendDTO dto, SqlUnitJobDTO job);
    void pauseUnitJob(RSocketSendDTO dto, Long jobId);
    boolean isUnitJobStopped(RSocketSendDTO dto, Long jobId, String attemptId);
}
