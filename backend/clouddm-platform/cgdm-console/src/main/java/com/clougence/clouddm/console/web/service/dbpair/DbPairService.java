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
package com.clougence.clouddm.console.web.service.dbpair;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairCreateFO;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairListFO;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairUpdateFO;
import com.clougence.clouddm.console.web.model.vo.dbpair.DbPairVO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;

public interface DbPairService {

    // ==================== Pair CRUD ====================

    List<DbPairVO> pairList(String puid, DbPairListFO fo);

    DbPairVO pairCreate(String puid, String uid, DbPairCreateFO fo);

    void pairUpdate(String puid, String uid, DbPairUpdateFO fo);

    void pairDelete(String puid, String uid, long pairId);

    // ==================== V2 ticket read-only queries ====================

    /**
     * Finds an ENABLED pair by pre-production datasource ID and database name.
     * Used by the console DDL intercept to check whether the current connection targets a governed pre-prod DB.
     *
     * @return the matching pair, or {@code null} if not found / disabled
     */
    DmDbPairDO findEnabledByPreDs(long preDsId, String preDbName);

    /**
     * Lists ENABLED mappings in the selected project; group selection includes project-shared mappings.
     * No ownership filter returns an empty list. Disabled ownership and other tenants are excluded.
     *
     * @param side {@code "PRE"} for pre-prod side, {@code "PROD"} for production side, {@code null}/empty for all
     */
    List<DbPairVO> availablePairs(String puid, String side, Long projectId, Long projectGroupId);

    // ==================== access reachability ====================

    /**
     * Returns production datasource IDs reachable through ENABLED pairs whose PRE datasource the
     * caller already holds authorization on.
     * <p>
     * Production datasources grant nobody direct access by design: production changes are applied by
     * the approval pipeline, never by the applicant. A caller who can see a pair's PRE side may
     * therefore read that pair's production side. Pairs without a PRE datasource grant nothing.
     */
    Set<Long> prodDsIdsReachableThrough(Collection<Long> authedDsIds);

    /**
     * Returns the PRE datasource IDs of ENABLED pairs whose production side is {@code prodDsId}.
     * Read-only diagnostics use this to let a caller who can read a pair's PRE side read its
     * production side without granting the production datasource directly.
     */
    List<Long> preDsIdsPairedToProd(long prodDsId);

}
