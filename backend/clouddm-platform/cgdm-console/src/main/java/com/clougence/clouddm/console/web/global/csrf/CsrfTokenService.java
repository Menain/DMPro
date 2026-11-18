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
package com.clougence.clouddm.console.web.global.csrf;

import com.clougence.clouddm.platform.dal.model.auth.DmAuthCsrfTokenDO;

public interface CsrfTokenService {

    DmAuthCsrfTokenDO pullToken(String state);

    String pushToken(String secretToken);

    /**
     * Additive overload (design §13.2, R14): pushes the secret token together with the raw
     * DingTalk department claim values observed on the callback, so they travel server-side on
     * the one-shot row into the completion replay. Blank values are normalized to NULL and both
     * values are truncated to their column widths (dept_ids varchar(1024) / dept_names
     * varchar(2048)). Every non-OIDC caller keeps using {@link #pushToken(String)} — identical
     * behavior, dept columns NULL.
     */
    String pushToken(String secretToken, String deptIds, String deptNames);
    String pushToken(String secretToken, String deptIds, String deptNames, String dingtalkUserId);

    String randomToken();

    String randomTokenWithoutSave();

    void storeJumpUrl(String token, String jumpUrl);

    void storeSecretToken(String token, String secretToken);

    /**
     * Additive overload (design §13.2, R14) for the registration-failure retry restore: the row
     * was already deleted by {@link #pullToken(String)}, so the restore RE-INSERTS — without this
     * overload the carried dept claims would be lost for the retry. Normalization/truncation as
     * in {@link #pushToken(String, String, String)}. When the row unexpectedly still exists, the
     * update path leaves its dept columns untouched (the mapper's updateToken never writes them).
     */
    void storeSecretToken(String token, String secretToken, String deptIds, String deptNames);
    void storeSecretToken(String token, String secretToken, String deptIds, String deptNames, String dingtalkUserId);
}
