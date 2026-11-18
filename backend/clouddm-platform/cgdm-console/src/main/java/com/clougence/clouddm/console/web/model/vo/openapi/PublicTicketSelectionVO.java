package com.clougence.clouddm.console.web.model.vo.openapi;

import java.util.List;

/** Explicit public projection; excludes account IDs, connection configuration and internal execution records. */
public record PublicTicketSelectionVO(String riskLevel, long expiresAt, List<Ticket> tickets) {
    public record Ticket(String ticketId, String title, String ticketType, String status,
                         String projectName, String projectGroupName, String riskLevel, List<Group> groups) {}
    public record Group(String groupId, String dbName, String sqlContent, String execStatus) {}
}
