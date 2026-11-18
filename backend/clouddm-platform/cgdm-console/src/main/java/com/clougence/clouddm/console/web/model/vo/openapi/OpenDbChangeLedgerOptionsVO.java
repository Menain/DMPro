package com.clougence.clouddm.console.web.model.vo.openapi;

import java.util.List;

/** String IDs preserve precision; each key and title share the same array index. */
public record OpenDbChangeLedgerOptionsVO(List<String> keyList, List<String> valueList) {}
