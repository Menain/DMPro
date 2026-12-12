/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.execute.unit;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Process-local LRU cache for execution-unit previews of release statements that have no durable
 * execution plan yet. The preview is a pure function of (data source, SQL); parsing a long SQL on
 * every release-detail request (the detail page polls) is the dominant cost this cache removes.
 * <p>
 * Keys are {@code dsId + ":" + sqlHash}. Values are read-only {@link SqlExecutionViewVO} instances:
 * after construction nobody mutates them (the detail assembly only serializes them), so a hit can
 * be returned directly.
 * <p>
 * The cache is bounded by entry count and total SQL characters (and by a TTL), so a handful of
 * mega statements cannot hold the heap. Multi-node deployments keep one cache per node — the value
 * is deterministic, so there is no consistency requirement.
 */
@Component
public class SqlUnitPreviewCache {

    public static final int  MAX_ENTRIES     = 8;
    public static final long TTL_MS          = 10 * 60_000L;
    public static final long MAX_TOTAL_CHARS = 16L * 1024 * 1024;

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long                               totalChars;

    /** @return the cached preview, or null when absent/expired. */
    public synchronized SqlExecutionViewVO get(String key, long now) {
        pruneExpired(now);
        Entry entry = this.entries.get(key);
        return entry == null ? null : entry.view;
    }

    public synchronized void put(String key, SqlExecutionViewVO view, int sqlChars, long now) {
        Entry previous = this.entries.remove(key);
        if (previous != null) {
            this.totalChars -= previous.sqlChars;
        }
        this.entries.put(key, new Entry(view, Math.max(0, sqlChars), now));
        this.totalChars += Math.max(0, sqlChars);
        evictOverflow();
    }

    public synchronized void clear() {
        this.entries.clear();
        this.totalChars = 0;
    }

    public synchronized int size() {
        return this.entries.size();
    }

    private void pruneExpired(long now) {
        Iterator<Map.Entry<String, Entry>> it = this.entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry entry = it.next().getValue();
            if (now - entry.createdAt >= TTL_MS) {
                it.remove();
                this.totalChars -= entry.sqlChars;
            }
        }
    }

    private void evictOverflow() {
        Iterator<Map.Entry<String, Entry>> it = this.entries.entrySet().iterator();
        while ((this.entries.size() > MAX_ENTRIES || this.totalChars > MAX_TOTAL_CHARS) && it.hasNext()) {
            Entry entry = it.next().getValue();
            it.remove();
            this.totalChars -= entry.sqlChars;
        }
    }

    private static final class Entry {

        final SqlExecutionViewVO view;
        final int                sqlChars;
        final long               createdAt;

        Entry(SqlExecutionViewVO view, int sqlChars, long createdAt){
            this.view = view;
            this.sqlChars = sqlChars;
            this.createdAt = createdAt;
        }
    }
}
