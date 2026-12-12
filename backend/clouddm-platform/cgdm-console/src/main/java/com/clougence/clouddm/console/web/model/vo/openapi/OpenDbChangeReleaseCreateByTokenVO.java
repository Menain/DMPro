package com.clougence.clouddm.console.web.model.vo.openapi;

import java.util.List;

/**
 * ticketId is the release approval ID; sourceTicketIds are the frozen source selection;
 * releaseLink is the anonymous static read-only page (null when no public base URL is set).
 */
public record OpenDbChangeReleaseCreateByTokenVO(
    String creationResult, Long releaseId, String releaseNo, Long ticketId, List<Long> sourceTicketIds,
    String releaseLink) {}
