package com.clougence.clouddm.api.sidecar.status;

import lombok.Data;

@Data
public class DatabaseLoadDTO {
    private String status;
    private Long connections;
    private Long activeSessions;
    private Long maxConnections;
    private long sampledAt;
}
