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
package com.clougence.rdp.component.openapi;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单节点内的签名 nonce 去重表，用于拒绝同一签名在有效时间窗内被重放。
 *
 * <p>nonce 只有在签名、时间戳、请求体摘要全部校验通过后才会登记，避免未认证的请求把表刷满。
 * 条目在超过重放窗口后惰性清理；多控制台节点部署时各节点独立去重，如需跨节点重放防护，
 * 应把本类替换为共享存储（Redis/DB）。</p>
 */
public final class SignatureNonceGuard {

    /** 与 timestamp 允许偏差保持一致：超出该窗口的签名本身已过期。 */
    private static final long                   TTL_MILLIS = 5L * 60 * 1000;

    private static final int                    MAX_ENTRIES = 100_000;

    private static final Map<String, Long>      SEEN        = new ConcurrentHashMap<>();

    private SignatureNonceGuard(){
    }

    /**
     * @return true 表示该 nonce 首次出现（请求可继续），false 表示窗口内重复（疑似重放）。
     */
    public static boolean accept(String namespace, String accessKeyId, String nonce) {
        long now = System.currentTimeMillis();
        if (SEEN.size() >= MAX_ENTRIES) {
            purgeExpired(now);
            if (SEEN.size() >= MAX_ENTRIES) {
                // 极端流量下保证内存有界：淘汰任意一条，接受本次请求。被淘汰的 nonce 仍受
                // timestamp 时间窗约束，最坏情况下重放窗口缩短而非无限增长。
                Iterator<String> it = SEEN.keySet().iterator();
                if (it.hasNext()) {
                    SEEN.remove(it.next());
                }
            }
        }
        String key = namespace + ':' + accessKeyId + ':' + nonce;
        return SEEN.putIfAbsent(key, now + TTL_MILLIS) == null;
    }

    private static void purgeExpired(long now) {
        SEEN.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}