package com.clougence.clouddm.console.web.model.fo.openapi;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DbChangeReleaseLinkRegisterFO {

    @NotBlank
    private String token;
}
