package com.clougence.clouddm.platform.dal.model.executionunit;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("dm_sql_execution_attempt")
public class DmSqlExecutionAttemptDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtCreate;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtModified;
    private String attemptId;
    private Long planId;
    private Integer revision;
    private Long jobId;
    private String workerSeqNumber;
    private String status;
    private String currentUnitId;
    private Integer currentUnitVersion;
    private String unitResultsJson;
    private Date startedAt;
    private Date finishedAt;
    private String operatorUid;
}
