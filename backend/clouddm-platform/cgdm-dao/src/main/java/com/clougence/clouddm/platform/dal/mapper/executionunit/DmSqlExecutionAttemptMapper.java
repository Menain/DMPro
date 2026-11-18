package com.clougence.clouddm.platform.dal.mapper.executionunit;

import java.util.Date;
import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionAttemptDO;

public interface DmSqlExecutionAttemptMapper {
    int insert(DmSqlExecutionAttemptDO row);

    DmSqlExecutionAttemptDO queryByAttemptId(@Param("attemptId") String attemptId);

    DmSqlExecutionAttemptDO queryForUpdate(@Param("attemptId") String attemptId);

    DmSqlExecutionAttemptDO queryByJobId(@Param("jobId") long jobId);

    List<DmSqlExecutionAttemptDO> queryByPlanId(@Param("planId") long planId);

    /** Plan row must also be locked and its current unit state checked by the caller. */
    int claimUnit(@Param("attemptId") String attemptId, @Param("revision") int revision,
                  @Param("workerSeqNumber") String workerSeqNumber,
                  @Param("unitId") String unitId, @Param("unitVersion") int unitVersion);

    int progressUnit(@Param("attemptId") String attemptId, @Param("revision") int revision,
                     @Param("workerSeqNumber") String workerSeqNumber,
                     @Param("unitId") String unitId, @Param("unitVersion") int unitVersion,
                     @Param("unitResultsJson") String unitResultsJson);

    int reportUnit(@Param("attemptId") String attemptId, @Param("revision") int revision,
                   @Param("workerSeqNumber") String workerSeqNumber,
                   @Param("unitId") String unitId, @Param("unitVersion") int unitVersion,
                   @Param("unitResultsJson") String unitResultsJson);

    int finish(@Param("attemptId") String attemptId, @Param("revision") int revision,
               @Param("workerSeqNumber") String workerSeqNumber, @Param("status") String status,
               @Param("unitResultsJson") String unitResultsJson, @Param("finishedAt") Date finishedAt);
}
