/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 */
package com.clougence.clouddm.console.web.service.upload.impl;

public record SqlFilePreviewData(int startLine, int totalLines, String content, boolean eof) {
}
