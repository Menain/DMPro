/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.clougence.clouddm.console.web.service.upload.model;

import lombok.Data;

@Data
public class SqlFilePreviewVO {

    private int     startLine;
    private int     totalLines;
    private String  content;
    private boolean eof;
}
