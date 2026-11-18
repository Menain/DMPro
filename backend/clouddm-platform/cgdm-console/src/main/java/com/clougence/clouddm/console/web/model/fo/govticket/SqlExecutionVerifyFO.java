package com.clougence.clouddm.console.web.model.fo.govticket;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlExecutionVerifyFO {
    @NotNull private Long planId;
    @NotNull private Integer expectedRevision;
    @NotBlank private String unitId;
    @NotBlank private String decision;
    @NotBlank private String reason;
}
