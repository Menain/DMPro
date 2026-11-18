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
    private Long releaseId;
    private Date expireAt;
    private Date gmtCreate;
}
