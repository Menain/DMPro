package com.clougence.clouddm.platform.dal.mapper.executionunit;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionVerificationDO;

/** Human verification is appended rather than rewriting original execution results. */
public interface DmSqlExecutionVerificationMapper {
    int insert(DmSqlExecutionVerificationDO row);

    List<DmSqlExecutionVerificationDO> queryByPlanId(@Param("planId") long planId);
}
