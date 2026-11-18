package com.clougence.clouddm.console.web.model.vo.openapi;

import java.util.List;

/** ticketId is the release approval ID; sourceTicketIds are the frozen source selection. */
public record OpenDbChangeReleaseCreateByTokenVO(
    String creationResult, Long releaseId, String releaseNo, Long ticketId, List<Long> sourceTicketIds) {}
