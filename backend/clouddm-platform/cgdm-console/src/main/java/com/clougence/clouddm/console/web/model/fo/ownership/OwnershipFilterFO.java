package com.clougence.clouddm.console.web.model.fo.ownership;


import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OwnershipFilterFO {
    private Long projectId;
    private Long projectGroupId;
    private Boolean unassignedOnly;
}
