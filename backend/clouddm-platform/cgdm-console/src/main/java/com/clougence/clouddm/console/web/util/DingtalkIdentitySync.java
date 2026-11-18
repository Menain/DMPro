package com.clougence.clouddm.console.web.util;

import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.sdk.service.config.UserData;
import com.clougence.utils.StringUtils;

import java.util.List;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class DingtalkIdentitySync {

    @Resource
    private AuthDal authDal;

    public void sync(String uid, UserData data) {
        if (data == null) {
            return;
        }
        String userId = StringUtils.trimToEmpty(data.getDingtalkUserId()).trim();
        if (userId.isEmpty() || userId.length() > 128) {
            userId = null;
        }
        String deptId = firstValidDeptId(data.getDeptIds());
        if (userId == null && deptId == null) {
            return;
        }
        try {
            DmAuthUserDO storedUser = authDal.userMapper().queryByUid(uid);
            if (storedUser == null) {
                log.warn("DingTalk identity synchronization skipped: user not found, uid={}", uid);
                return;
            }
            if (userId != null && userId.equals(storedUser.getDingtalkUserId())) {
                userId = null;
            }
            if (deptId != null && deptId.equals(storedUser.getDingtalkDeptId())) {
                deptId = null;
            }
            if (userId == null && deptId == null) {
                return;
            }
            authDal.userMapper().updateDingtalkIdentity(uid, userId, deptId);
        } catch (Exception e) {
            log.error("DingTalk identity synchronization failed for uid={}", uid, e);
        }
    }

    private static String firstValidDeptId(String rawDeptIds) {
        List<String> candidates = DingDeptClaimParser.parseIds(rawDeptIds);
        for (String candidate : candidates) {
            if (!candidate.matches("[1-9][0-9]*")) {
                continue;
            }
            try {
                Long.parseLong(candidate);
                return candidate;
            } catch (NumberFormatException ignored) {
                // The bridge requires a signed 64-bit numeric department ID.
            }
        }
        return null;
    }
}
