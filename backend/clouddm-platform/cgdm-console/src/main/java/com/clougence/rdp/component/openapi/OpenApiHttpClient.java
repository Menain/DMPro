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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.clougence.rdp.component.openapi.exception.ClientException;
import com.clougence.rdp.component.openapi.exception.ServerException;
import com.clougence.utils.ExceptionUtils;
import com.fasterxml.uuid.Generators;

import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

/**
 * @author bucketli 2021/11/10 11:59:18
 */
@Slf4j
public class OpenApiHttpClient {

    public static final MediaType JSON             = MediaType.get("application/json; charset=utf-8");

    public static final MediaType FILE             = MediaType.get("application/x-www-form-urlencoded");

    private final String          host;

    private final Integer         openApiTimeout;

    private final String          accessKey;

    private final String          secretKey;

    private static final String   SIGNATURE_METHOD = "HmacSHA1";

    public OpenApiHttpClient(String host, Integer openApiTimeout, String accessKey, String secretKey){
        this.host = host;
        this.openApiTimeout = openApiTimeout;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    public String doJsonPost(String uri, String content) throws Exception {
        Response response = null;
        try {
            // D-09 (MCP→open API forwarding, hard-cut 5-param contract): the bytes digested for
            // BodyDigest are exactly the bytes sent as the request body (the RequestBody is built
            // from this same array), so the server's OpenApiSessionManager digest recomputation
            // over the cached raw body compares like with like.
            byte[] bodyBytes = content != null ? content.getBytes(StandardCharsets.UTF_8) : new byte[0];
            Map<String, String> commonParams = genCommonParams(bodyBytes);
            String url = genFullUrl(uri, commonParams);

            OkHttpClient client = new OkHttpClient();
            RequestBody body = RequestBody.create(JSON, bodyBytes);
            Request request = new Request.Builder().url(url).post(body).build();
            response = client.newCall(request).execute();
            if (response.code() >= 200 && response.code() < 300) {
                return Objects.requireNonNull(response.body()).string();
            } else {
                throw new ServerException(String.valueOf(response.code()), Objects.requireNonNull(response.body()).string());
            }
        } catch (IOException e) {
            String msg = "failed to request to open api endpoint(" + host + "),msg:" + ExceptionUtils.getRootCauseMessage(e);
            log.error(msg, e);
            throw new ClientException(e);
        } finally {
            if (response != null) {
                response.close();
            }
        }
    }

    protected String genFullUrl(String uri, Map<String, String> commonParams) {
        String paramStr = OpenApiSigner.genSortedParamsStr(commonParams);
        return "http://" + host + uri + "?" + paramStr;
    }

    protected Map<String, String> genCommonParams(byte[] body) {
        String nonce = Generators.timeBasedGenerator().generate().toString();
        Map<String, String> commonParams = new HashMap<>();
        commonParams.put("SignatureMethod", SIGNATURE_METHOD);
        commonParams.put("SignatureNonce", nonce);
        commonParams.put("AccessKeyId", accessKey);
        // Server-side hard cut to the 5-param signature set (OpenApiSessionManager.preHandle;
        // docs/governance/openapi-orchestration.md §3): Timestamp = epoch millis as a decimal
        // string (±5min freshness window), BodyDigest = SHA-256 lowercase hex of the request
        // body bytes. Both are computed through OpenApiSigner — the very helpers the server
        // validation uses (single source of truth, no parallel re-implementation). The old
        // 3-param shape is rejected by the server's COMMON_PARAMS_HAS_EMTPY guard (HTTP 499).
        commonParams.put("Timestamp", String.valueOf(System.currentTimeMillis()));
        commonParams.put("BodyDigest", OpenApiSigner.digestBody(body));

        String paramStr = OpenApiSigner.composeStringToSign(commonParams);
        String signature = OpenApiSigner.signString(paramStr, secretKey);

        commonParams.put("Signature", signature);

        return commonParams;
    }
}
