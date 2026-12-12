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
package com.clougence.clouddm.console.web.component.auth;

import java.util.List;

import org.springframework.stereotype.Component;

import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.util.RdpAuthUtils;
import com.clougence.clouddm.sdk.security.auth.AuthKind;
import com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Read access for the ops diagnostic pages (session management, lock analysis, table space usage).
 * <p>
 * A datasource is readable when the caller holds {@code DM_DAUTH_QUERY} on it, or when it is a
 * production datasource paired with a PRE datasource the caller can read. Production datasources
 * grant nobody direct access by design; the pair's PRE side is the authorization surface, the same
 * reachability rule used by the governance OpenAPI and the slow SQL pages.
 */
@Slf4j
@Component
public class DiagnosticDsAccessService {

    @Resource
    private DmAuthServiceForBiz dmAuthServiceForBiz;
    @Resource
    private DbPairService      dbPairService;

    public boolean canView(String puid, String uid, long dsId) {
        if (hasQueryAuth(puid, uid, dsId)) {
            return true;
        }
        List<Long> preDsIds = dbPairService.preDsIdsPairedToProd(dsId);
        if (preDsIds == null) {
            return false;
        }
        for (Long preDsId : preDsIds) {
            if (preDsId != null && hasQueryAuth(puid, uid, preDsId)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasQueryAuth(String puid, String uid, long dsId) {
        try {
            return dmAuthServiceForBiz.checkResPathChildrenWithoutError(puid, uid, dsId, AuthKind.DataSource,
                RdpAuthUtils.genEmptyResPath(), SecDataAuthLabel.DM_DAUTH_QUERY);
        } catch (Exception e) {
            log.warn("diagnostic view authorization check failed, uid={}, dsId={}", uid, dsId, e);
            return false;
        }
    }
}