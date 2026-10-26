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
package com.clougence.clouddm.console.web.service.permpgroup.impl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.model.fo.permpgroup.PermGroupMemberFO;
import com.clougence.clouddm.console.web.model.vo.permpgroup.DingDeptVO;
import com.clougence.clouddm.console.web.service.permpgroup.PermGroupDeptService;
import com.clougence.clouddm.console.web.service.permpgroup.PermGroupService;
import com.clougence.clouddm.console.web.util.DingDeptClaimParser;
import com.clougence.clouddm.platform.dal.access.PermGroupDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.clouddm.platform.dal.model.dingdept.DmDingtalkDeptDO;
import com.clougence.clouddm.platform.dal.model.monitor.AuditChannel;
import com.clougence.clouddm.platform.dal.model.monitor.AuditType;
import com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel;
import com.clougence.clouddm.platform.dal.model.permpgroup.DmPermGroupDO;
import com.clougence.clouddm.platform.dal.model.permpgroup.PermGroupStatus;
import com.clougence.rdp.service.RdpOpAuditService;
import com.clougence.rdp.service.model.AuditChainMO;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * DingTalk department → permission-group mapping (design §5/§8/§14, task
 * 10-25-dept-permgroup-mapping). Dormant by construction: every entry point short-circuits unless
 * the login surfaced dept claims (only the OIDC provider fills UserData.deptIds today), so
 * existing providers and the INTERNAL provisioning path observe zero behavior change. Since R16
 * (2026-10-26) the reconcile runs on EVERY dept-bearing login — first provisioning (empty current
 * membership ⇒ the old grant-only outcome) and existing-user relogins (diff-based add / default-
 * group abdication / backfill) alike; users without dept claims stay fully dormant (R16④).
 */
@Service
@Slf4j
public class PermGroupDeptServiceImpl implements PermGroupDeptService {

    /**
     * Synthetic audit URI for the session-less auto grant (the ReleaseSegmentService
     * GHOST_AUDIT_URI precedent — no HTTP request exists at provisioning time). The /system/
     * prefix also matches AuditChannel.inferFromUri's SYSTEM_AUTO arm; the channel is nonetheless
     * passed explicitly (design §8 step 7).
     */
    private static final String AUTO_GRANT_AUDIT_URI = "/system/auto/permGroup/memberAdd";
    /** Audit-detail marker distinguishing auto grants from console memberAdd. */
    private static final String AUTO_GRANT_VIA       = "OIDC_DEPT_AUTO_GRANT";
    /** Synthetic audit URI for the R16② default-group abdication revoke (mirrors the grant URI). */
    private static final String AUTO_REVOKE_AUDIT_URI = "/system/auto/permGroup/memberRemove";
    /** Audit-detail marker distinguishing the R16 auto revoke from console memberRemove. */
    private static final String AUTO_REVOKE_VIA       = "OIDC_DEPT_AUTO_REVOKE";
    /** Audit-detail reason: the group was hit by a group↔dept binding. */
    private static final String GRANT_REASON_BOUND_MATCH = "BOUND_MATCH";
    /** Audit-detail reason: no binding hit — default-group fallback/backfill (design §14.1). */
    private static final String GRANT_REASON_FALLBACK    = "FALLBACK";
    /** Max dept ids rendered inline in one log line — the parser caps item length but not count (anti log inflation). */
    private static final int    LOG_DEPT_PREVIEW_LIMIT = 10;

    @Resource
    private PermGroupDal      permGroupDal;
    @Resource
    private SystemDal         systemDal;
    @Resource
    private PermGroupService  permGroupService;
    @Resource
    private RdpOpAuditService rdpOpAuditService;

    @Override
    public void upsertDictOnLogin(String puid, String rawDeptIds, String rawDeptNames) {
        LinkedHashMap<String, String> dict = DingDeptClaimParser.zip(
            DingDeptClaimParser.parseIds(rawDeptIds), DingDeptClaimParser.parseNames(rawDeptNames));
        if (dict.isEmpty()) {
            return;
        }
        Date now = new Date();
        for (Map.Entry<String, String> entry : dict.entrySet()) {
            // name==null (names absent or count-misaligned — R2 degradation) keeps the previously
            // precipitated name via the XML's COALESCE; last_seen always refreshes
            permGroupDal.dingtalkDeptMapper().upsertOnLogin(puid, entry.getKey(), entry.getValue(), now);
        }
        log.info("[PermGroupDept] dept dictionary upserted {} entries for tenant {}: {}", dict.size(), puid, previewDeptIds(dict.keySet()));
    }

    @Override
    public List<DingDeptVO> listDict(String puid) {
        List<DmDingtalkDeptDO> rows = permGroupDal.dingtalkDeptMapper().listByTenant(puid);
        List<DingDeptVO> vos = new ArrayList<>();
        for (DmDingtalkDeptDO row : rows) {
            DingDeptVO vo = new DingDeptVO();
            vo.setDeptId(row.getDeptId());
            vo.setDeptName(row.getDeptName());
            vo.setLastSeen(row.getLastSeen());
            vos.add(vo);
        }
        return vos;
    }

    /**
     * TRANSACTION CONTEXT (design §8 rule 8 — verification result, checked 2026-10-25; re-verified
     * for the R16 Callback wiring point 2026-10-26):
     * BOTH wiring points run with NO surrounding transaction — LoginServiceImpl carries zero
     * @Transactional annotations (login/loginByProvider/addProviderUser are all plain),
     * DmHomeController.login is plain, and the provisioning transaction itself
     * (RdpUserServiceImpl.addSubAccountForBind, REQUIRED) has already COMMITTED by the time
     * addProviderUser returns; CallbackController likewise carries zero @Transactional and the
     * direct-login transaction (loginRegService.login) has committed before the success branch
     * runs. This method therefore deliberately carries NO @Transactional: each
     * permGroupService.addMembers/removeMembers call runs in its own REQUIRED transaction through
     * the service proxy, so one group's failure can never mark a shared transaction rollback-only
     * (no UnexpectedRollbackException path) and can never roll back the committed provisioning or
     * login (R5/R16⑥). Should a future caller introduce an outer transaction, REQUIRES_NEW
     * becomes mandatory here.
     */
    @Override
    public void reconcileOnLogin(String puid, String uid, String rawDeptIds, String rawDeptNames) {
        try {
            List<String> deptIds = DingDeptClaimParser.parseIds(rawDeptIds);
            if (deptIds.isEmpty()) {
                // R4/R16④ dormancy gate: no dept claim (non-OIDC providers, unset claims) → zero
                // action. INFO on purpose (R15: the claim-absence short-circuit MUST stay
                // visible) — this line is the negative signal that the IdP surfaced no usable
                // dept claims at all, the key diagnostic when the Logto claim mapping is
                // misconfigured. R16⑤'s zero-noise ruling covers the steady-state relogin
                // no-ops below (claim-bearing user, membership already aligned), NOT this gate.
                log.info("[PermGroupDept] dept claims absent or yielded no usable dept ids — reconcile skipped for user {}", uid);
                return;
            }

            List<Long> matched = matchBoundGroups(puid, deptIds);
            Set<Long> current = new LinkedHashSet<>(permGroupDal.permGroupMemberMapper().listGroupIdsByUid(uid));

            if (!matched.isEmpty()) {
                // R16① add the difference only — members already in a matched group are untouched
                List<Long> toAdd = new ArrayList<>();
                for (Long groupId : matched) {
                    if (!current.contains(groupId)) {
                        toAdd.add(groupId);
                    }
                }
                // R16② default-group abdication. The default group D is resolved LAZILY, only when
                // a removal could apply at all (current ∖ matched non-empty): with current ⊆
                // matched, D ∈ current would imply D ∈ matched and the removal condition (D∉H) can
                // never hold. Outcome-identical to resolving D unconditionally (design §14.1) while
                // keeping the steady-state repeated login free of the config read AND free of the
                // misconfigured-default warn spam (R16⑤ zero noise).
                Long defaultGroupId = null;
                boolean removeDefault = false;
                boolean removalPossible = current.stream().anyMatch(g -> !matched.contains(g));
                if (removalPossible) {
                    defaultGroupId = resolveGrantableDefaultGroupId(puid);
                    // unconditional revoke (user ruling 2026-10-26): the member table has no source
                    // column — a manually-added D membership is revoked exactly like an auto one
                    removeDefault = defaultGroupId != null && current.contains(defaultGroupId) && !matched.contains(defaultGroupId);
                }
                if (toAdd.isEmpty() && !removeDefault) {
                    // steady state: zero change → zero audit, zero info (R16⑤)
                    log.debug("[PermGroupDept] reconcile no-op for user {} — matched groups {} already covered by membership {}",
                        uid, matched, current);
                    return;
                }
                List<String> auditDeptNames = auditNames(deptIds, rawDeptNames);
                log.info("[PermGroupDept] login reconcile for user {}: dept ids {} matched groups {}, current membership {}, toAdd {}, default group to remove {}",
                    uid, previewDeptIds(deptIds), matched, current, toAdd, removeDefault ? defaultGroupId : null);
                for (Long groupId : toAdd) {
                    try {
                        addSingleMember(puid, uid, groupId);
                        log.info("[PermGroupDept] user {} added to permission group {} via dept reconcile", uid, groupId);
                        auditAutoGrant(puid, groupId, uid, deptIds, auditDeptNames, GRANT_REASON_BOUND_MATCH);
                    } catch (Exception e) {
                        // R5: a failing group is skipped — the remaining actions still get their chance
                        log.error("[PermGroupDept] reconcile add to group {} failed for user {} — group skipped (login unaffected)",
                            groupId, uid, e);
                    }
                }
                if (removeDefault) {
                    try {
                        removeSingleMember(puid, uid, defaultGroupId);
                        log.info("[PermGroupDept] user {} removed from default permission group {} — bound groups {} take over", uid, defaultGroupId, matched);
                        auditAutoRevoke(puid, defaultGroupId, uid, deptIds, auditDeptNames);
                    } catch (Exception e) {
                        // R5/R16⑥: a failed removal is skipped — the adds above are already committed
                        log.error("[PermGroupDept] reconcile removal from default group {} failed for user {} — skipped (login unaffected)",
                            defaultGroupId, uid, e);
                    }
                }
            } else {
                Long defaultGroupId = resolveGrantableDefaultGroupId(puid);
                if (defaultGroupId == null) {
                    log.debug("[PermGroupDept] no bound group matched dept ids {} for user {} and no valid default group configured — no-op",
                        previewDeptIds(deptIds), uid);
                    return;
                }
                if (current.contains(defaultGroupId)) {
                    // includes the admin-manual-removal-then-relogin case staying a no-op only while
                    // the membership exists; once removed it is backfilled below (R16③)
                    log.debug("[PermGroupDept] no bound group matched dept ids {} for user {} — already in default group {}, no-op",
                        previewDeptIds(deptIds), uid, defaultGroupId);
                    return;
                }
                List<String> auditDeptNames = auditNames(deptIds, rawDeptNames);
                log.info("[PermGroupDept] no bound group matched dept ids {} for user {} — fallback to default group {}",
                    previewDeptIds(deptIds), uid, defaultGroupId);
                try {
                    addSingleMember(puid, uid, defaultGroupId);
                    log.info("[PermGroupDept] user {} added to default permission group {} via dept reconcile fallback", uid, defaultGroupId);
                    auditAutoGrant(puid, defaultGroupId, uid, deptIds, auditDeptNames, GRANT_REASON_FALLBACK);
                } catch (Exception e) {
                    log.error("[PermGroupDept] reconcile fallback add to default group {} failed for user {} — skipped (login unaffected)",
                        defaultGroupId, uid, e);
                }
            }
        } catch (Exception e) {
            // R5/R16⑥ belt-and-braces: provisioning/login are committed and must proceed
            log.error("[PermGroupDept] reconcileOnLogin failed for user {} — provisioning/login unaffected", uid, e);
        }
    }

    /** Idempotent materializing add — all via the existing group-membership engine, never duplicated here. */
    private void addSingleMember(String puid, String uid, Long groupId) {
        PermGroupMemberFO fo = new PermGroupMemberFO();
        fo.setGroupId(groupId);
        fo.setUids(Collections.singletonList(uid));
        // idempotent (DuplicateKeyException skip) + materializing expansion
        permGroupService.addMembers(puid, puid, fo);
    }

    /**
     * Default-group abdication revoke (R16②) — the existing removeMembers engine deletes the
     * member row and reclaims exactly this group's grant_record-ledger dm_auth_res rows, never
     * touching unmarked rows. Call shape mirrors the PermissionGroupController.memberRemove
     * precedent (puid, puid, fo).
     */
    private void removeSingleMember(String puid, String uid, Long groupId) {
        PermGroupMemberFO fo = new PermGroupMemberFO();
        fo.setGroupId(groupId);
        fo.setUids(Collections.singletonList(uid));
        permGroupService.removeMembers(puid, puid, fo);
    }

    /** Binding match (union over departments) + existence/ACTIVE/tenant filter (R4/R5). */
    private List<Long> matchBoundGroups(String puid, List<String> deptIds) {
        List<Long> targetGroupIds = new ArrayList<>();
        LinkedHashSet<Long> candidates = new LinkedHashSet<>(permGroupDal.permGroupDeptMapper().listGroupIdsByDepts(puid, deptIds));
        for (Long groupId : candidates) {
            if (isGrantableGroup(groupId, puid)) {
                targetGroupIds.add(groupId);
            }
        }
        return targetGroupIds;
    }

    private boolean isGrantableGroup(Long groupId, String puid) {
        DmPermGroupDO group = permGroupDal.permGroupMapper().selectById(groupId);
        if (group == null) {
            log.warn("[PermGroupDept] target permission group {} not found (concurrent delete?) — skipped", groupId);
            return false;
        }
        if (!PermGroupStatus.ACTIVE.name().equals(group.getStatus())) {
            log.warn("[PermGroupDept] target permission group {} is not ACTIVE — skipped", groupId);
            return false;
        }
        if (!StringUtils.equals(group.getCreatorUid(), puid)) {
            log.warn("[PermGroupDept] target permission group {} does not belong to tenant {} — skipped", groupId, puid);
            return false;
        }
        return true;
    }

    /**
     * The global default-group fallback (R6): RootUserConfig.oidcDeptDefaultPermGroupId, stored
     * as the group PK string via the SSO settings page. Unset/blank/malformed → null (feature off);
     * existence/ACTIVE/tenant validity is checked by the caller through isGrantableGroup.
     */
    private Long resolveDefaultGroupId() {
        String raw = systemDal.fetchSystemConf(RootUserConfig.Fields.oidcDeptDefaultPermGroupId);
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            log.warn("[PermGroupDept] default permission group config is not a group id — treated as unset");
            return null;
        }
    }

    /** Configured default group D, valid (exists + ACTIVE + same tenant) or null (design §14.1: 无效视为 null). */
    private Long resolveGrantableDefaultGroupId(String puid) {
        Long defaultGroupId = resolveDefaultGroupId();
        if (defaultGroupId == null) {
            return null;
        }
        return isGrantableGroup(defaultGroupId, puid) ? defaultGroupId : null;
    }

    /** Names join the audit detail only when positionally aligned with the ids (R2 zip rule). */
    private List<String> auditNames(List<String> deptIds, String rawDeptNames) {
        List<String> names = DingDeptClaimParser.parseNames(rawDeptNames);
        if (names.size() == deptIds.size()) {
            return names;
        }
        return Collections.emptyList();
    }

    /**
     * Bounded inline rendering of dept ids for log lines — wide claims/dictionaries print only the
     * first {@link #LOG_DEPT_PREVIEW_LIMIT} entries plus the total (organizational information
     * only, R11).
     */
    private static String previewDeptIds(Collection<String> deptIds) {
        if (deptIds.size() <= LOG_DEPT_PREVIEW_LIMIT) {
            return String.valueOf(deptIds);
        }
        return new ArrayList<>(deptIds).subList(0, LOG_DEPT_PREVIEW_LIMIT) + " ...(" + deptIds.size() + " total)";
    }

    /**
     * R7 — one ADD_PERM_GROUP_MEMBER audit row per auto-granted group, modeled line-by-line on
     * ReleaseSegmentService.auditGhostLaunch: the subject is the REAL root uid (never a "SYSTEM"
     * literal — logOperation resolves queryByUid(uid).getUsername() and would NPE-drop the row),
     * the URI is the synthetic constant, remoteAddr null, explicit SYSTEM_AUTO channel, and the
     * detail object carries organizational information only (groupId/memberUid/dept ids+names/
     * reason — R11: never personal fields). Audit failure is logged and NEVER affects the committed
     * membership.
     *
     * @param reason BOUND_MATCH (binding hit) or FALLBACK (default-group backfill, R16③)
     */
    private void auditAutoGrant(String puid, Long groupId, String newUserUid, List<String> deptIds, List<String> deptNames, String reason) {
        try {
            Map<String, Object> auditObj = new LinkedHashMap<>();
            auditObj.put("groupId", groupId);
            auditObj.put("memberUid", newUserUid);
            auditObj.put("triggerDeptIds", deptIds);
            auditObj.put("triggerDeptNames", deptNames);
            auditObj.put("reason", reason);
            auditObj.put("via", AUTO_GRANT_VIA);
            rdpOpAuditService.logAndAddOperationAudit(puid, puid, AUTO_GRANT_AUDIT_URI, null, groupId, auditObj,
                SecurityLevel.HIGH, AuditType.ADD_PERM_GROUP_MEMBER, ResourceType.PERM_GROUP,
                AuditChainMO.ofChannel(AuditChannel.SYSTEM_AUTO));
        } catch (Exception e) {
            log.warn("[PermGroupDept] ADD_PERM_GROUP_MEMBER audit failed for auto grant to group {} (membership kept)", groupId, e);
        }
    }

    /**
     * R16② — the REMOVE_PERM_GROUP_MEMBER mirror of {@link #auditAutoGrant} for the default-group
     * abdication: same subject/channel/synthetic-URI discipline, detail carries organizational
     * information only (R11), audit failure is logged and NEVER affects the committed removal.
     */
    private void auditAutoRevoke(String puid, Long groupId, String uid, List<String> deptIds, List<String> deptNames) {
        try {
            Map<String, Object> auditObj = new LinkedHashMap<>();
            auditObj.put("groupId", groupId);
            auditObj.put("memberUid", uid);
            auditObj.put("triggerDeptIds", deptIds);
            auditObj.put("triggerDeptNames", deptNames);
            auditObj.put("via", AUTO_REVOKE_VIA);
            rdpOpAuditService.logAndAddOperationAudit(puid, puid, AUTO_REVOKE_AUDIT_URI, null, groupId, auditObj,
                SecurityLevel.HIGH, AuditType.REMOVE_PERM_GROUP_MEMBER, ResourceType.PERM_GROUP,
                AuditChainMO.ofChannel(AuditChannel.SYSTEM_AUTO));
        } catch (Exception e) {
            log.warn("[PermGroupDept] REMOVE_PERM_GROUP_MEMBER audit failed for auto revoke from group {} (removal kept)", groupId, e);
        }
    }
}
