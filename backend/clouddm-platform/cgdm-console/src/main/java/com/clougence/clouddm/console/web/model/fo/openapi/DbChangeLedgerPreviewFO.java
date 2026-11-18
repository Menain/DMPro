package com.clougence.clouddm.console.web.model.fo.openapi;

import java.util.List;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DbChangeLedgerPreviewFO {
    @NotEmpty
    @Size(max = 50)
    private List<@NotNull @Positive Long> ticketIds;
}
