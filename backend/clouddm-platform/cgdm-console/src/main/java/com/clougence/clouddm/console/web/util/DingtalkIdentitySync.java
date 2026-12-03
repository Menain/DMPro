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
        syncAvatar(uid, data.getAvatar());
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

    /** 仅接受 http(s) 绝对地址，长度不超过列宽；非法或为空则保持库中原值不变。 */
    private void syncAvatar(String uid, String rawAvatar) {
        String avatar = StringUtils.trimToEmpty(rawAvatar).trim();
        if (avatar.isEmpty() || avatar.length() > 1024) {
            return;
        }
        String lower = avatar.toLowerCase();
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return;
        }
        try {
            DmAuthUserDO storedUser = authDal.userMapper().queryByUid(uid);
            if (storedUser == null || avatar.equals(storedUser.getAvatar())) {
                return;
            }
            authDal.userMapper().updateAvatar(uid, avatar);
        } catch (Exception e) {
            log.error("Avatar synchronization failed for uid={}", uid, e);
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
