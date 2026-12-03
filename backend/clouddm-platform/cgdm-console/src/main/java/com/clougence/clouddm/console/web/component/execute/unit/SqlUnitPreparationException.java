package com.clougence.clouddm.console.web.component.execute.unit;

import lombok.Getter;

/**
 * A statement of a planned unit could not be turned into an executable request before dispatch —
 * statement analysis rejected the shape (an unexpected expression rewrite, a lineage gap) after the
 * plan had already been accepted at submit time.
 * <p>
 * Carries the unit identity so the dispatch failure can be recorded on THAT unit: without it the
 * exception escaped before the unit was ever claimed, every unit stayed PENDING, and the detail page
 * showed no failing statement at all.
 */
@Getter
public class SqlUnitPreparationException extends RuntimeException {

    private final String unitId;
    private final int    statementOrder;

    public SqlUnitPreparationException(String unitId, int statementOrder, String message) {
        super(message);
        this.unitId = unitId;
        this.statementOrder = statementOrder;
    }
}
