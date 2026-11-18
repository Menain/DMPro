package com.clougence.clouddm.platform.dal.mapper.executionunit;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO;

public interface DmSqlExecutionPlanMapper extends BaseMapper<DmSqlExecutionPlanDO> {
    DmSqlExecutionPlanDO queryByScopeKey(@Param("scopeKey") String scopeKey);

    DmSqlExecutionPlanDO queryForUpdate(@Param("id") long id);

    List<DmSqlExecutionPlanDO> queryBySourceGroupId(@Param("sourceGroupId") long sourceGroupId);

    int beginAttempt(@Param("id") long id, @Param("revision") int revision,
                     @Param("attemptId") String attemptId);

    int updateState(@Param("id") long id, @Param("revision") int revision,
                    @Param("attemptId") String attemptId, @Param("stateJson") String stateJson,
                    @Param("status") String status);

    int finishAttempt(@Param("id") long id, @Param("revision") int revision,
                      @Param("attemptId") String attemptId, @Param("stateJson") String stateJson,
                      @Param("status") String status);

    int replaceRevision(@Param("id") long id, @Param("expectedRevision") int expectedRevision,
                        @Param("planJson") String planJson, @Param("stateJson") String stateJson,
                        @Param("fullSql") String fullSql, @Param("sqlHash") String sqlHash,
                        @Param("status") String status);

    int verifyState(@Param("id") long id, @Param("revision") int revision,
                    @Param("stateJson") String stateJson, @Param("status") String status);

    int adminState(@Param("id") long id, @Param("revision") int revision,
                   @Param("stateJson") String stateJson, @Param("status") String status);
}
