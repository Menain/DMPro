/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.console.web.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;

import lombok.extern.slf4j.Slf4j;

/**
 * Tolerant parser for the raw DingTalk department claims relayed through OIDC idTokens
 * (design §4, task 10-25-dept-permgroup-mapping). The claim value is assembled by an external
 * IdP (Logto/Casdoor relaying the DingTalk directory) — an UNTRUSTED input whose multi-value
 * shape has no in-repo contract (research E15): single value, comma/semicolon separated
 * (half- and full-width), whitespace separated, or a JSON array string are all accepted.
 * <p>
 * Hard rules:
 * <ul>
 * <li>NEVER throws — any malformed content degrades to an empty/partial result plus a warn log
 *     (login and provisioning must not be breakable by a claim);</li>
 * <li>ids: the root-department sentinel {@code -1} and blank tokens are dropped, values are
 *     trimmed, capped at the dm_dingtalk_dept.dept_id width (64) and order-preserving deduped;</li>
 * <li>names: split on commas/semicolons ONLY — never on whitespace, department names may contain
 *     spaces — trimmed, blanks dropped, capped at the dept_name width (256);</li>
 * <li>{@link #zip}: equal counts pair positionally; any mismatch degrades to id-only entries
 *     (null names — R2 "只沉淀 id" degradation), never a shifted pairing.</li>
 * </ul>
 * Privacy (R11): department ids/names are organizational information — this parser and its
 * outputs never carry personal fields.
 */
@Slf4j
public final class DingDeptClaimParser {

    /** dm_dingtalk_dept.dept_id column width. */
    private static final int    DEPT_ID_MAX_LEN   = 64;
    /** dm_dingtalk_dept.dept_name column width. */
    private static final int    DEPT_NAME_MAX_LEN = 256;
    /** DingTalk root-department sentinel (DingApi setDeptId(-1) precedent) — never a real binding target. */
    private static final String ROOT_DEPT_SENTINEL = "-1";

    private static final Pattern ID_SEPARATOR   = Pattern.compile("[,，;；\\s]+");
    private static final Pattern NAME_SEPARATOR = Pattern.compile("[,，;；]+");

    private DingDeptClaimParser() {
    }

    /**
     * Parse the raw dept-ids claim into normalized department ids. Null/blank/malformed → empty.
     */
    public static List<String> parseIds(String raw) {
        List<String> result = new ArrayList<>();
        if (StringUtils.isBlank(raw)) {
            return result;
        }
        try {
            LinkedHashSet<String> dedup = new LinkedHashSet<>();
            for (String part : splitRaw(raw.trim(), ID_SEPARATOR)) {
                String value = StringUtils.isBlank(part) ? "" : part.trim();
                if (value.isEmpty() || ROOT_DEPT_SENTINEL.equals(value)) {
                    continue;
                }
                if (value.length() > DEPT_ID_MAX_LEN) {
                    value = value.substring(0, DEPT_ID_MAX_LEN);
                }
                dedup.add(value);
            }
            result.addAll(dedup);
        } catch (Exception e) {
            log.warn("[DingDeptClaimParser] dept-ids claim unparsable — treated as empty: {}", e.getMessage());
            return new ArrayList<>();
        }
        return result;
    }

    /**
     * Parse the raw dept-names claim into trimmed names. Split on commas/semicolons only —
     * names may contain whitespace. Null/blank/malformed → empty.
     */
    public static List<String> parseNames(String raw) {
        List<String> result = new ArrayList<>();
        if (StringUtils.isBlank(raw)) {
            return result;
        }
        try {
            for (String part : splitRaw(raw.trim(), NAME_SEPARATOR)) {
                String value = StringUtils.isBlank(part) ? "" : part.trim();
                if (value.isEmpty()) {
                    continue;
                }
                if (value.length() > DEPT_NAME_MAX_LEN) {
                    value = value.substring(0, DEPT_NAME_MAX_LEN);
                }
                result.add(value);
            }
        } catch (Exception e) {
            log.warn("[DingDeptClaimParser] dept-names claim unparsable — treated as empty: {}", e.getMessage());
            return new ArrayList<>();
        }
        return result;
    }

    /**
     * Positional pairing of parsed ids and names into an order-preserving id → name map.
     * Size mismatch (or null names) degrades EVERY entry to a null name — a partial shift is
     * never guessed (R2). Duplicate ids are already removed by {@link #parseIds}.
     */
    public static LinkedHashMap<String, String> zip(List<String> ids, List<String> names) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) {
            return result;
        }
        boolean aligned = names != null && names.size() == ids.size();
        for (int i = 0; i < ids.size(); i++) {
            result.put(ids.get(i), aligned ? names.get(i) : null);
        }
        return result;
    }

    /**
     * Two-level shape tolerance: a leading '[' tries the JSON array form first (the DingTalk
     * dept_id_list caliber — numeric elements coerce to strings); anything else, or a failed
     * JSON parse, falls back to separator splitting.
     */
    private static List<String> splitRaw(String raw, Pattern separator) {
        if (raw.startsWith("[")) {
            try {
                List<String> jsonList = JsonUtils.toListUseType(raw, String.class);
                if (jsonList != null) {
                    return jsonList;
                }
            } catch (Exception ignore) {
                // not a valid JSON array — fall through to separator splitting
            }
        }
        return Arrays.asList(separator.split(raw));
    }
}
