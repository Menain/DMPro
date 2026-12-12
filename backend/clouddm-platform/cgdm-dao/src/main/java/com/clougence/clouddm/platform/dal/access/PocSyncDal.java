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
package com.clougence.clouddm.platform.dal.access;

import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocPatrolItemMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocPatrolRunMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseUnitMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocReleaseUnitTargetMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncBindingMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncSourceMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncStmtMapper;
import com.clougence.clouddm.platform.dal.mapper.pocsync.DmPocSyncTaskMapper;

/**
 * Dal aggregation for the standalone POC env sync feature.
 */
public interface PocSyncDal {

    DmPocSyncBindingMapper bindingMapper();

    DmPocSyncTaskMapper taskMapper();

    DmPocSyncStmtMapper stmtMapper();

    DmPocSyncSourceMapper sourceMapper();

    DmPocReleaseMapper releaseMapper();

    DmPocReleaseStmtMapper releaseStmtMapper();

    DmPocReleaseUnitMapper releaseUnitMapper();

    DmPocReleaseUnitTargetMapper unitTargetMapper();

    DmPocPatrolRunMapper patrolRunMapper();

    DmPocPatrolItemMapper patrolItemMapper();
}