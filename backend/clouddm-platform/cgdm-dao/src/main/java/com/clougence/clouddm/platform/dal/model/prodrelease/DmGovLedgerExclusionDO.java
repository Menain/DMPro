/*
 * Copyright 2026 杭州开云集致科技有限公司
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.platform.dal.model.prodrelease;

import java.util.Date;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/**
 * A ticket an administrator removed from the change ledger (uk_ticket).
 * <p>
 * The ledger is a computed projection, so this row is the only durable form of "this
 * ticket must not be offered for release merge any more" — typically because the change
 * was already executed on PROD by hand. Revoked rows keep their history and no longer
 * block anything; re-excluding the same ticket revives the row.
 */
@Getter
@Setter
@TableName(value = "dm_gov_ledger_exclusion")
public class DmGovLedgerExclusionDO {

    @TableId(type = IdType.AUTO)
    private Long   id;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtCreate;

    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NOT_NULL)
    private Date   gmtModified;

    private Long   ticketId;

    /** Tenant of the ticket at exclusion time — audit aid, never a filter for the console list. */
    private String primaryUid;

    private String operatorUid;

    private String reason;

    /** 0 = active exclusion (blocks ledger + merge); 1 = restored. */
    private Integer revoked;

    private String revokedBy;

    private Date   revokedAt;

    private String revokeReason;
}
