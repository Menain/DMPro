package com.clougence.clouddm.console.web.model.fo.ownership;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OwnershipConfigFO {
    private Long id;
    private Long projectId;
    @NotBlank
    @Size(max = 64)
    private String code;
    @NotBlank
    @Size(max = 128)
    private String name;
    @NotNull
    private Boolean enabled;
}
