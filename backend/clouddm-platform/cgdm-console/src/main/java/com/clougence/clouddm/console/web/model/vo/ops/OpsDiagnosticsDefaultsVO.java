package com.clougence.clouddm.console.web.model.vo.ops;

import lombok.Data;

/**
 * Admin-managed landing defaults for the four read-only diagnostics pages
 * (slow SQL, sessions, lock analysis, space usage). A null member means "no default":
 * the page keeps its previous behavior.
 */
@Data
public class OpsDiagnosticsDefaultsVO {

    /** Slow SQL: preselected instance. */
    private Long    slowSqlDsId;
    /** Slow SQL: default look-back window in minutes (one of the quick-time options). */
    private Integer slowSqlTimeRangeMinutes;

    /** Session management: preselected instance. */
    private Long    sessionDsId;
    /** Lock analysis: preselected instance. */
    private Long    lockAnalysisDsId;
    /** Space usage: preselected instance. */
    private Long    spaceDsId;
}