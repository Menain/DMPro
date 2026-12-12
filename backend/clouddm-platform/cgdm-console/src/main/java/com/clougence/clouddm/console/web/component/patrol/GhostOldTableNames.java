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
package com.clougence.clouddm.console.web.component.patrol;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises the old tables kept during schema replacement/deprecation:
 * <ul>
 *   <li>gh-ost cut-over leftover: {@code _<original-table>_<yyyyMMddHHmmss>_del};</li>
 *   <li>business deprecation rename: {@code <original-table>_<yyyyMMddHHmmss>_del}.</li>
 * </ul>
 *
 * <p>The timestamp is the cut-over/rename time. Only names that carry a parseable 14-digit
 * timestamp qualify — an arbitrary user table that merely ends in {@code _del} is not treated
 * as a leftover.</p>
 */
public final class GhostOldTableNames {

    private static final Pattern          OLD_TABLE = Pattern.compile("^_?([A-Za-z0-9_$]{1,64})_(\\d{14})_del$");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private GhostOldTableNames(){
    }

    public static boolean isGhostOldTable(String tableName) {
        return cutOverAt(tableName) != null;
    }

    /** Cut-over time encoded in the name, or {@code null} when the name is not a gh-ost old table. */
    public static LocalDateTime cutOverAt(String tableName) {
        if (tableName == null) {
            return null;
        }
        Matcher matcher = OLD_TABLE.matcher(tableName);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return LocalDateTime.parse(matcher.group(2), TIMESTAMP);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** True when the name matches and its cut-over time is strictly older than {@code retentionDays}. */
    public static boolean isExpired(String tableName, LocalDateTime now, int retentionDays) {
        LocalDateTime cutOverAt = cutOverAt(tableName);
        return cutOverAt != null && cutOverAt.isBefore(now.minusDays(retentionDays));
    }
}