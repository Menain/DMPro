/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.platform.dal.mapper.pocsync;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.clougence.clouddm.platform.dal.model.pocsync.PocSyncSourceStmtDO;

/**
 * Read-only source projection. Existing governance tables are only SELECTed here; the POC sync
 * feature never updates them.
 */
public interface DmPocSyncSourceMapper {

    /**
     * Production release statements that are eligible to seed a POC target: release DONE, statement
     * SUCCESS, same tenant, same source db, and release id above the binding baseline.
     */
    List<PocSyncSourceStmtDO> queryDdlSources(@Param("primaryUid") String primaryUid,
                                              @Param("sourceDsId") long sourceDsId,
                                              @Param("sourceDbName") String sourceDbName,
                                              @Param("baselineReleaseId") long baselineReleaseId);

    /**
     * Highest eligible release id above the baseline for one source db. Used as a cheap
     * "is there anything new" check so a scheduled tick with no new release creates no task.
     */
    Long queryMaxSourceReleaseId(@Param("primaryUid") String primaryUid,
                                 @Param("sourceDsId") long sourceDsId,
                                 @Param("sourceDbName") String sourceDbName,
                                 @Param("baselineReleaseId") long baselineReleaseId);

    /** Highest release id of the tenant — used as the default baseline of a new binding. */
    Long queryMaxReleaseId(@Param("primaryUid") String primaryUid);
}