package com.clougence.clouddm.platform.dal.model.approval;

import java.util.Date;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DmTicketSelectionLinkDO {
    private String selectionHash;
    private String primaryUid;
    private String ticketIdsJson;
    private String tokenHash;
    private String tokenCipher;
    private Date expireAt;
}
