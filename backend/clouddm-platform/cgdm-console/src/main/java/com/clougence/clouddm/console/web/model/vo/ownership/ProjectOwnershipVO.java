package com.clougence.clouddm.console.web.model.vo.ownership;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ProjectOwnershipVO {
    private Long projectId;
    private String projectName;
    private Long projectGroupId;
    private String projectGroupName;
    private Boolean projectEnabled;
    private Boolean groupEnabled;
}
