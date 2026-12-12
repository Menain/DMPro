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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.console.web.component.alert.AlertContext;
import com.clougence.clouddm.console.web.component.alert.AlertPushService;
import com.clougence.clouddm.console.web.component.alert.AlertScene;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocReleaseDO;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * POC sync notifications over the platform's scene-based alert channel (tenant IM robots).
 * <p>
 * Fires on two facts only: a project-group POC release stopped on a failed statement, and a
 * PROD→POC patrol run finished with unexplained drift. Switch {@code pocNotifyEnabled} (default
 * true) is an additional local gate; {@code alertPushEnable} still applies inside the channel.
 * Never throws — notification failure must not affect execution or patrol.
 */
@Slf4j
@Service
public class PocNotifyService {

    private static final String CFG_ENABLED               = "pocNotifyEnabled";
    private static final String CFG_RELEASE_FAILED        = "pocNotifyReleaseFailed";
    private static final String CFG_PATROL_DRIFT          = "pocNotifyPatrolDrift";

    @Resource
    private AlertPushService   alertPushService;
    @Resource
    private SystemDal          systemDal;
    @Resource
    private AuthDal            authDal;

    public void releaseFailed(String puid, DmPocReleaseDO release, String error) {
        try {
            if (!isEnabled() || !fetchBoolean(CFG_RELEASE_FAILED) || release == null) {
                return;
            }
            AlertContext ctx = new AlertContext();
            ctx.setPocReleaseNo(release.getReleaseNo());
            ctx.setPocProjectGroup(projectGroup(release));
            ctx.setPocDetail(truncate(error, 500));
            ctx.setAtTarget(adminAtTargets(puid));
            this.alertPushService.pushAlert(puid, AlertScene.POC_RELEASE_FAILED, ctx);
        } catch (Throwable e) {
            log.warn("[PocSync] release-failure notification degraded: {}", e.getMessage());
        }
    }

    public void patrolDrift(String puid, long runId, int unexplained) {
        try {
            if (!isEnabled() || !fetchBoolean(CFG_PATROL_DRIFT) || unexplained <= 0) {
                return;
            }
            AlertContext ctx = new AlertContext();
            ctx.setPocRunId(runId);
            ctx.setPocUnexplained(unexplained);
            ctx.setAtTarget(adminAtTargets(puid));
            this.alertPushService.pushAlert(puid, AlertScene.POC_PATROL_DRIFT, ctx);
        } catch (Throwable e) {
            log.warn("[PocSync] patrol-drift notification degraded: {}", e.getMessage());
        }
    }

    /**
     * Mention targets = the tenant primary account and its maintainers that have a DingTalk user
     * id bound. Other IM providers ignore the field (their ids differ); the copy is still
     * broadcast to every enabled robot.
     */
    private List<String> adminAtTargets(String puid) {
        List<String> targets = new ArrayList<>();
        try {
            DmAuthUserDO primary = this.authDal.userMapper().queryByUid(puid);
            if (primary == null) {
                return targets;
            }
            LinkedHashSet<String> dingIds = new LinkedHashSet<>();
            addDingId(dingIds, primary);
            List<DmAuthUserDO> maintainers = this.authDal.userMapper().listMaintainers();
            if (maintainers != null) {
                for (DmAuthUserDO maintainer : maintainers) {
                    if (primary.getId() != null && primary.getId().equals(maintainer.getParentId())) {
                        addDingId(dingIds, maintainer);
                    }
                }
            }
            targets.addAll(dingIds);
        } catch (Exception e) {
            log.warn("[PocSync] resolve admin DingTalk ids failed: {}", e.getMessage());
        }
        return targets;
    }

    private static void addDingId(LinkedHashSet<String> ids, DmAuthUserDO user) {
        if (StringUtils.isNotBlank(user.getDingtalkUserId())) {
            ids.add(user.getDingtalkUserId());
        }
    }

    private static String projectGroup(DmPocReleaseDO release) {
        if (StringUtils.isNotBlank(release.getProjectGroupName())) {
            return release.getProjectGroupName();
        }
        return release.getProjectGroupId() == null ? "-" : String.valueOf(release.getProjectGroupId());
    }

    private boolean isEnabled() {
        return fetchBoolean(CFG_ENABLED);
    }

    private boolean fetchBoolean(String key) {
        try {
            Boolean enabled = this.systemDal.fetchSystemConf(key, Boolean.class);
            return enabled == null || enabled;
        } catch (Exception e) {
            return true;
        }
    }

    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}