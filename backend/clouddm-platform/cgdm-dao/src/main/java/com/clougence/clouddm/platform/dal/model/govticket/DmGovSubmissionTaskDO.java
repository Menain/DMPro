package com.clougence.clouddm.platform.dal.model.govticket;

import java.util.Date;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DmGovSubmissionTaskDO {
    private Long id;
    private Date gmtCreate;
    private Date gmtModified;
    private String taskKey;
    private String kind;
    private Long ticketId;
    private String primaryUid;
    private String operatorUid;
    private String payload;
    private String status;
    private String claimToken;
    private Date leaseUntil;
    private String errorMessage;
}
