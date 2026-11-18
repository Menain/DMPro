package com.clougence.clouddm.console.web.model.fo.openapi;

import com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Authenticated DingTalk-originated creation; selectionToken is never a release publicLinkToken. */
@Getter
@Setter
public class DbChangeReleaseCreateByTokenFO {
    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9_-]{43}", message = "selectionToken must be a valid ticket selection token")
    private String selectionToken;
    @NotBlank
    @Size(max = 256)
    private String externalFlowId;
    @NotNull
    private ReleaseExecutionMode executionMode;
    @Size(max = 256)
    private String title;
    @Size(max = 2048)
    private String changeDesc;
    /** DingTalk process applicant userid. */
    @Size(max = 256)
    private String dingtalkUserId;
    @Size(max = 256)
    private String creatorAccount;
}
