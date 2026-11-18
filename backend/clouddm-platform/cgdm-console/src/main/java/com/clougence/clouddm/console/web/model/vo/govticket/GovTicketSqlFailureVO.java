package com.clougence.clouddm.console.web.model.vo.govticket;

import lombok.Getter;
import lombok.Setter;

/** A failed SQL execution in the current database-group job. */
@Getter
@Setter
public class GovTicketSqlFailureVO {
    private Long taskId;
    private Integer executeOrder;
    private String execSql;
    private String errorMessage;
}
