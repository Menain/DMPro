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
@TableName("dm_sql_execution_plan")
public class DmSqlExecutionPlanDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtCreate;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtModified;
    private String scopeKey;
    private String executionScope;
    private Long sourceGroupId;
    private Long dsId;
    private String dbName;
    private Integer revision;
    private String planJson;
    private String stateJson;
    private String status;
    private String activeAttemptId;
    private String sqlHash;
    private String fullSql;
}
