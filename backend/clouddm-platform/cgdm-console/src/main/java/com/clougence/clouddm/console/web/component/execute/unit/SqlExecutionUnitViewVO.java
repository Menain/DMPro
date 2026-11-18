package com.clougence.clouddm.console.web.component.execute.unit;

import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitResultDTO;
import com.clougence.clouddm.sdk.execute.unit.SqlExecutionUnit;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlExecutionUnitViewVO {
    private SqlExecutionUnit       unit;
    private String                 status;
    private boolean                editable;
    private SqlUnitResultDTO       result;
    /** Present only while a routed unit runs, so the page can show the executor's own progress. */
    private SqlUnitRouteProgressVO routeProgress;
}
