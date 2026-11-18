package com.clougence.clouddm.console.web.model.fo.ownership;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OwnershipCorrectFO {
    @NotNull
    private Long ticketId;
    @NotNull
    private Long projectGroupId;
    private Long currentProjectGroupId;
}
