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

import java.util.Date;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.console.web.util.RandomStrUtils;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthCsrfTokenDO;
import com.clougence.utils.StringUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class CsrfTokenServiceImpl implements CsrfTokenService, UnifiedPostConstruct {

    /** Column-width caps of the dept carry-through columns (V202610250002) — the write-point truncation of design §13.4. */
    private static final int DEPT_IDS_COLUMN_WIDTH   = 1024;
    private static final int DEPT_NAMES_COLUMN_WIDTH = 2048;

    @Resource
    private AuthDal authDal;
    private Thread  cleanerTokenThread;

    @Override
    public void init() throws Exception {
        if (this.cleanerTokenThread == null) {
            this.cleanerTokenThread = ThreadUtils.runDaemonThread(this::cleanerToken);
        }
    }

    @Override
    public void stop() {

    }

    private void cleanerToken() {
        int dataTimeout = 5 * 60;
        int interval = 60;
        Thread.currentThread().setName("csrfToken-cleaner-interval-" + interval + "-timeout-" + dataTimeout);

        log.info("[RdpCsrfTokenService] Init csrfTokenCleaner worker intervalSec " + interval + ", tokenTimeoutSec " + dataTimeout);
        while (true) {
            try {
                int updated = authDal.csrfTokenMapper().deleteBeforeTime(new Date(System.currentTimeMillis() - (dataTimeout * 1000)));
                log.info("[RdpCsrfTokenService] CsrfTokenCleaner " + updated + " expired tokens were deleted.");
            } catch (Exception e) {
                log.error("[RdpCsrfTokenService] CsrfTokenCleaner failed " + e.getMessage(), e);
            } finally {
                ThreadUtils.safeSleep(interval * 1000);
            }
        }
    }

    @Override
    public DmAuthCsrfTokenDO pullToken(String state) {
        DmAuthCsrfTokenDO tokenDO = this.authDal.csrfTokenMapper().queryByToken(state);
        this.authDal.csrfTokenMapper().deleteByToken(state);
        return tokenDO;
    }

    @Override
    public String pushToken(String secretToken) {
        return pushToken(secretToken, null, null);
    }

    @Override
    public String pushToken(String secretToken, String deptIds, String deptNames) {
        return pushToken(secretToken, deptIds, deptNames, null);
    }

    @Override
    public String pushToken(String secretToken, String deptIds, String deptNames, String dingtalkUserId) {
        DmAuthCsrfTokenDO tokenDO = new DmAuthCsrfTokenDO();
        tokenDO.setToken(RandomStrUtils.fixedLenRandomStr(32));
        tokenDO.setJumpUrl(null);
        tokenDO.setSecretToken(secretToken);
        tokenDO.setDeptIds(normalizeDeptColumn(deptIds, DEPT_IDS_COLUMN_WIDTH));
        tokenDO.setDeptNames(normalizeDeptColumn(deptNames, DEPT_NAMES_COLUMN_WIDTH));
        tokenDO.setDingtalkUserId(normalizeDeptColumn(dingtalkUserId, 128));
        this.authDal.csrfTokenMapper().insert(tokenDO);
        return tokenDO.getToken();
    }

    /** Blank → NULL (no empty-string rows), then cap to the column width (char semantics match varchar(N) under utf8mb4). */
    private static String normalizeDeptColumn(String value, int columnWidth) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        return value.length() > columnWidth ? value.substring(0, columnWidth) : value;
    }

    @Override
    public String randomTokenWithoutSave() {
        return RandomStrUtils.fixedLenRandomStr(32);
    }

    @Override
    public void storeJumpUrl(String token, String jumpUrl) {
        if (StringUtils.isBlank(token)) {
            return;
        }

        DmAuthCsrfTokenDO dbToken = this.authDal.csrfTokenMapper().queryByToken(token);
        if (dbToken == null) {
            DmAuthCsrfTokenDO tokenDO = new DmAuthCsrfTokenDO();
            tokenDO.setToken(token);
            tokenDO.setJumpUrl(jumpUrl);
            tokenDO.setSecretToken("");
            this.authDal.csrfTokenMapper().insert(tokenDO);
        } else {
            dbToken.setJumpUrl(jumpUrl);
            this.authDal.csrfTokenMapper().updateToken(token, dbToken);
        }
    }

    @Override
    public void storeSecretToken(String token, String secretToken) {
        storeSecretToken(token, secretToken, null, null);
    }

    /**
     * storeSecretToken dept-preservation verification (design §13.2 / task G3, checked 2026-10-25):
     * the mapper's updateToken SET clause only rewrites gmt_modified/jump_url/secret_token, so an
     * EXISTING row keeps its dept columns on any update (they are never erased). The loss risk is
     * the dbToken==null arm — the retry restore runs after pullToken already deleted the row, so
     * the row is RE-INSERTED here: without the dept parameters the carry-through would vanish for
     * the retry. LoginServiceImpl therefore calls this overload with the (possibly back-filled)
     * dept values; the legacy two-arg signature delegates with nulls and every other caller keeps
     * its exact previous behavior.
     */
    @Override
    public void storeSecretToken(String token, String secretToken, String deptIds, String deptNames) {
        storeSecretToken(token, secretToken, deptIds, deptNames, null);
    }

    @Override
    public void storeSecretToken(String token, String secretToken, String deptIds, String deptNames, String dingtalkUserId) {
        if (StringUtils.isBlank(token)) {
            return;
        }

        DmAuthCsrfTokenDO dbToken = this.authDal.csrfTokenMapper().queryByToken(token);
        if (dbToken == null) {
            DmAuthCsrfTokenDO tokenDO = new DmAuthCsrfTokenDO();
            tokenDO.setToken(token);
            tokenDO.setJumpUrl(null);
            tokenDO.setSecretToken(secretToken);
            tokenDO.setDeptIds(normalizeDeptColumn(deptIds, DEPT_IDS_COLUMN_WIDTH));
            tokenDO.setDeptNames(normalizeDeptColumn(deptNames, DEPT_NAMES_COLUMN_WIDTH));
            tokenDO.setDingtalkUserId(normalizeDeptColumn(dingtalkUserId, 128));
            this.authDal.csrfTokenMapper().insert(tokenDO);
        } else {
            // updateToken never writes the dept columns — an existing row's carry-through survives as-is
            dbToken.setSecretToken(secretToken);
            this.authDal.csrfTokenMapper().updateToken(token, dbToken);
        }
    }

    @Override
    public String randomToken() {
        String random = RandomStrUtils.fixedLenRandomStr(32);

        DmAuthCsrfTokenDO tokenDO = new DmAuthCsrfTokenDO();
        tokenDO.setToken(random);
        tokenDO.setJumpUrl(null);
        tokenDO.setSecretToken(random);
        this.authDal.csrfTokenMapper().insert(tokenDO);
        return random;
    }
}
