package com.clougence.clouddm.console.web.model.vo.openapi;

/** Connector risk label matches DingTalk options: 低 / 中 / 高 / 极高. */
public record OpenDbChangeLedgerPreviewVO(String riskLevel, String ticketLink) {}
