package com.clougence.clouddm.platform.dal.model.auth;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.*;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@TableName(value = "dm_auth_csrf_token")
public class DmAuthCsrfTokenDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private String token;

    private String jumpUrl;

    private String secretToken;

    /**
     * Raw dingtalk_dept_ids claim value carried server-side into the completion replay
     * (V202610250002, design §13.2) — NULL for every non-OIDC provider.
     */
    private String deptIds;

    /** Raw dingtalk_dept_names claim value, same carry-through semantics as {@link #deptIds}. */
    private String deptNames;
    private String dingtalkUserId;
}
