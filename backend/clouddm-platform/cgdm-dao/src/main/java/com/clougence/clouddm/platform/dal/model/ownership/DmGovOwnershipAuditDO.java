package com.clougence.clouddm.platform.dal.model.ownership;

import java.util.Date;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName("dm_gov_ownership_audit")
public class DmGovOwnershipAuditDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ticketId;
    private String actorUid;
    private String beforeOwnership;
    private String afterOwnership;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtCreate;
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date gmtModified;
}
