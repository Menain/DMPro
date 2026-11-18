package com.clougence.clouddm.worker.provider;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitExecRService;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitJobDTO;
import com.clougence.clouddm.comm.RSocketApiClass;
import com.clougence.clouddm.comm.model.RSocketSendDTO;
import com.clougence.clouddm.worker.component.autoexec.SqlUnitJobManager;

import jakarta.annotation.Resource;

@Service
@RSocketApiClass
public class SqlUnitExecRServiceProvider implements SqlUnitExecRService {
    @Resource
    private SqlUnitJobManager manager;

    @Override
    public void dispatchUnitJob(RSocketSendDTO dto, SqlUnitJobDTO job) {
        this.manager.submit(job);
    }

    @Override
    public boolean isUnitJobStopped(RSocketSendDTO dto, Long jobId, String attemptId) {
        return this.manager.isStopped(jobId, attemptId);
    }

    @Override
    public void pauseUnitJob(RSocketSendDTO dto, Long jobId) {
        this.manager.pause(jobId);
    }
}
