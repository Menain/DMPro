package com.clougence.clouddm.platform.dal.model.ownership;

import java.util.Date;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("dm_gov_project_group")
public class DmGovProjectGroupDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String code;
    private String name;
    private Boolean enabled;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtCreate;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtModified;
}
