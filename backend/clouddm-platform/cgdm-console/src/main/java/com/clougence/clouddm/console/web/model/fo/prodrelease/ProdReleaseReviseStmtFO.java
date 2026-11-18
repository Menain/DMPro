package com.clougence.clouddm.console.web.model.fo.prodrelease;

import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ProdReleaseReviseStmtFO {
    @Positive private long stmtId;
    @NotNull @Positive private Integer expectedRevision;
    @NotEmpty @Valid private List<UnitChange> unitChanges;
    @NotBlank private String reason;

    @Getter
    @Setter
    public static class UnitChange {
        @NotBlank private String unitId;
        private String sql;
        private boolean delete;
    }
}
