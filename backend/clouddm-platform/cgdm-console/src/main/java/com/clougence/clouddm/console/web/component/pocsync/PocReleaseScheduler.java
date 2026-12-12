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
package com.clougence.clouddm.console.web.component.pocsync;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * Refreshes the POC capture kill switch. POC releases are no longer created on a timer: the first
 * production statement of a project group that maps to a POC binding opens the group's ticket.
 */
@Slf4j
@Service
public class PocReleaseScheduler implements UnifiedPostConstruct {

    private static final String CFG_ENABLED = "pocSyncEnabled";

    @Resource
    private SystemDal                systemDal;
    @Resource
    private PocReleaseCaptureService captureService;

    private ScheduledThreadPoolExecutor tickExecutor;

    @Override
    public void init() {
        tickExecutor = new ScheduledThreadPoolExecutor(1,
            ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "PocSyncConfig-%s"));
        tickExecutor.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.MINUTES);
    }

    @Override
    public void stop() {
        if (tickExecutor != null) {
            tickExecutor.shutdownNow();
        }
    }

    void tick() {
        try {
            Boolean enabled = this.systemDal.fetchSystemConf(CFG_ENABLED, Boolean.class, true);
            this.captureService.setEnabled(enabled == null || enabled);
        } catch (Throwable e) {
            log.warn("[PocSync] config refresh failed: {}", e.getMessage());
        }
    }
}