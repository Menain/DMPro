package com.clougence.clouddm.platform.dal.model.prodrelease;

import lombok.Getter;
import lombok.Setter;

/** Durable creation receipt, retained independently from expiring preview links. */
@Getter
@Setter
public class DmReleaseSelectionCreateDO {
    private String requestKey;
    private String primaryUid;
    private String externalFlowId;
    private String tokenHash;
    private String requestHash;
    private Long releaseId;
    private Long approvalId;
    private String releaseNo;
    private String sourceTicketIdsJson;
}
