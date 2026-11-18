package com.clougence.clouddm.console.web.component.execute.unit;

import lombok.Getter;
import lombok.Setter;

/** Live progress of the executor a unit was routed to (gh-ost / DML batch); only filled while the unit runs. */
@Getter
@Setter
public class SqlUnitRouteProgressVO {
    /** dm_exec_async_task status of the routed executor: RUNNING / PAUSE / PAUSING / COMPLETE / FAILURE ... */
    private String  status;
    /** 0-100, present only when the executor reports PROGRESS. */
    private Integer percent;
}
