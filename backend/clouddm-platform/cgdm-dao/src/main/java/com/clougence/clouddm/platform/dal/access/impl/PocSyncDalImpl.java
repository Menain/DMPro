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
package com.clougence.clouddm.platform.dal.access.impl;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.platform.dal.access.PocSyncDal;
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

import jakarta.annotation.Resource;

@Service
public class PocSyncDalImpl implements PocSyncDal {

    @Resource
    private DmPocSyncBindingMapper    bindingMapper;
    @Resource
    private DmPocSyncTaskMapper       taskMapper;
    @Resource
    private DmPocSyncStmtMapper       stmtMapper;
    @Resource
    private DmPocSyncSourceMapper     sourceMapper;
    @Resource
    private DmPocReleaseMapper        releaseMapper;
    @Resource
    private DmPocReleaseStmtMapper    releaseStmtMapper;
    @Resource
    private DmPocReleaseUnitMapper    releaseUnitMapper;
    @Resource
    private DmPocReleaseUnitTargetMapper unitTargetMapper;
    @Resource
    private DmPocPatrolRunMapper      patrolRunMapper;
    @Resource
    private DmPocPatrolItemMapper     patrolItemMapper;

    @Override
    public DmPocSyncBindingMapper bindingMapper() {
        return bindingMapper;
    }

    @Override
    public DmPocSyncTaskMapper taskMapper() {
        return taskMapper;
    }

    @Override
    public DmPocSyncStmtMapper stmtMapper() {
        return stmtMapper;
    }

    @Override
    public DmPocSyncSourceMapper sourceMapper() {
        return sourceMapper;
    }

    @Override
    public DmPocReleaseMapper releaseMapper() {
        return releaseMapper;
    }

    @Override
    public DmPocReleaseStmtMapper releaseStmtMapper() {
        return releaseStmtMapper;
    }

    @Override
    public DmPocReleaseUnitMapper releaseUnitMapper() {
        return releaseUnitMapper;
    }

    @Override
    public DmPocReleaseUnitTargetMapper unitTargetMapper() {
        return unitTargetMapper;
    }

    @Override
    public DmPocPatrolRunMapper patrolRunMapper() {
        return patrolRunMapper;
    }

    @Override
    public DmPocPatrolItemMapper patrolItemMapper() {
        return patrolItemMapper;
    }
}