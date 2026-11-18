package com.clougence.clouddm.platform.dal.model.prodrelease;

/** A release execution request either runs all tickets or one confirmed source ticket. */
public enum ReleaseExecutionMode {
    AUTO,
    PER_TICKET_CONFIRM
}
