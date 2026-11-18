/*
 * Copyright 2026 杭州开云集致科技有限公司
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.model.vo.ticket;

import java.util.List;

import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RdpTicketBaseInfoVO {
    private Long projectId;
    private String projectName;
    private Long projectGroupId;
    private String projectGroupName;


    private Long                      id;
    private String                    bizId;
    private String                    gmtCreate;
    private String                    gmtModified;
    private String                    userName;
    private Long                      dataSourceId;
    private String                    dataSourceInstName;
    private String                    dataSourceDesc;
    private DataSourceType            dataSourceType;
    private String                    dsOwnerUid;
    private String                    dsEnvName;
    private String                    targetInfo;
    private ApprovalType              approType;
    private String                    approTypeName;
    private ApprovalBiz               approBiz;
    private String                    approIdentity;
    private String                    approTemplateName;
    private String                    approComment;
    private String                    description;
    private String                    statusMessage;
    private String                    ticketTitle;
    private ApprovalStatus            ticketStatus;
    private String                    finishTime;
    private List<RdpTicketProcessVO> ticketProcessVOList;
    private boolean                   canApproval;
    private boolean                   canClose;
    private boolean                   canExecute;
    private boolean                   canAutoExec;
    private String                    pcUrl;
    private String                    mobileUrl;
    private String                    ticketMessage;

    // v2 governance ticket extension (from ticketInfo JSON)
    private String                    ticketType;
    private String                    serviceName;

    // P3 production release extension (from ticketInfo JSON, approBiz=DM_PROD_RELEASE)
    private Long                      releaseId;
    private String                    releaseNo;

    // DingTalk bridge outbound extension (task 10-09, design §3.1) — additive passthrough of the
    // dm_approval outbound columns. Only External-channel rows ever carry values; every other row
    // keeps them NULL in DB (the frontend hides the panel by approType). approIdentity (already
    // above) doubles as the flowId display. Console-only: the open /tickets/detail VO maps
    // field-by-field into OpenDbChangeTicketDetailVO and never picks these up (frozen open surface).
    private String                    outboundStatus;   // NULL/NOT_STARTED | STARTING | STARTED | FAILED
    private String                    outboundError;    // latest failure cause (truncated at write time)

}
