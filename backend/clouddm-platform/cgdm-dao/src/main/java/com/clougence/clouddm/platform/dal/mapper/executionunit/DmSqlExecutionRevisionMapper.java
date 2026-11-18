package com.clougence.clouddm.platform.dal.mapper.executionunit;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionRevisionDO;

/** Immutable approved SQL and plan history: insert/read only. */
public interface DmSqlExecutionRevisionMapper {
    int insert(DmSqlExecutionRevisionDO row);

    List<DmSqlExecutionRevisionDO> queryByPlanId(@Param("planId") long planId);
}
