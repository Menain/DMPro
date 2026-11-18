package com.clougence.clouddm.api.sidecar.autoexec;

import com.clougence.clouddm.sdk.execute.session.QueryRequest;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlUnitStatementDTO {
    private int statementOrder;
    private String control;
    private QueryRequest request;
}
