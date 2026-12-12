package com.clougence.clouddm.platform.dal.model.prodrelease;

import java.util.Date;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DmReleasePublicTokenDO {

    private String tokenHash;
    private String tokenCipher;
    private String primaryUid;
    private Long   releaseId;
    /** Selected source tickets, stored before the release exists so one token can serve both pages. */
    private String ticketIdsJson;
    /** Normalized (tenant + sorted ticket IDs) hash used to reuse an unbound token. */
    private String selectionHash;
    private Date   expireAt;
    private Date   gmtCreate;
}
