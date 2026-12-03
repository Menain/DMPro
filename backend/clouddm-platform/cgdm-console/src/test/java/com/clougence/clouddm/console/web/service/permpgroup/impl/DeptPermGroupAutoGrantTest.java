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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.console.web.global.csrf.CsrfTokenServiceImpl;
import com.clougence.clouddm.console.web.model.fo.permpgroup.PermGroupMemberFO;
import com.clougence.clouddm.console.web.service.login.LoginServiceImpl;
import com.clougence.clouddm.console.web.service.permpgroup.PermGroupService;
import com.clougence.clouddm.console.web.util.DingDeptClaimParser;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.PermGroupDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthCsrfTokenMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.mapper.dingdept.DmDingtalkDeptMapper;
import com.clougence.clouddm.platform.dal.mapper.dingdept.DmPermGroupDeptMapper;
import com.clougence.clouddm.platform.dal.mapper.permpgroup.DmPermGroupMapper;
import com.clougence.clouddm.platform.dal.mapper.permpgroup.DmPermGroupMemberMapper;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthCsrfTokenDO;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.monitor.AuditChannel;
import com.clougence.clouddm.platform.dal.model.monitor.AuditType;
import com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel;
import com.clougence.clouddm.platform.dal.model.permpgroup.DmPermGroupDO;
import com.clougence.clouddm.platform.dal.model.permpgroup.PermGroupStatus;
import com.clougence.clouddm.sdk.service.config.UserData;
import com.clougence.clouddm.console.web.util.DingtalkIdentitySync;
import com.clougence.rdp.service.RdpOpAuditService;
import com.clougence.rdp.service.model.AuditChainMO;

/**
 * The ONE authorized backend test class of task 10-25-dept-permgroup-mapping (PRD R13, user
 * approval 2026-10-25). Pins:
 * <ol>
 * <li>claim-parse tolerance — the five observed raw shapes (single value / comma / semicolon,
 *     half- and full-width / whitespace / JSON array string), the -1 root sentinel and blank
 *     filtering, order-preserving dedup, the column-width caps, and the "never throws" rule for
 *     malformed content;</li>
 * <li>zip degradation — equal counts pair positionally; ANY mismatch degrades every entry to a
 *     null name (id-only precipitation), never a shifted pairing;</li>
 * <li>reconcileOnLogin matching semantics (first-provision shape — empty current membership, so
 *     the R16 reconcile reproduces the old grant-only outcome) — no-claim short-circuit (the
 *     dormancy gate for every non-OIDC provider), multi-department union with duplicate-group
 *     dedup, missing / INACTIVE / foreign-tenant group skipping, the default-group fallback
 *     (unset / malformed / inactive → no grant), add-failure isolation (one group's failure
 *     neither propagates nor stops the remaining groups), and audit-failure isolation;</li>
 * <li>audit shape — the real root uid as subject (never a "SYSTEM" literal), the synthetic URI,
 *     ADD_PERM_GROUP_MEMBER + PERM_GROUP + explicit SYSTEM_AUTO channel, and organizational-only
 *     detail keys (R11);</li>
 * <li>upsertDictOnLogin precipitation pairs / id-only degradation / sentinel filtering;</li>
 * <li>R14 dept-claim carry-through (design §13) — the csrf-row back-fill of the completion
 *     replay (blank-field restore, replay-surfaced claims win, null-row/blank-column no-ops,
 *     restored values feeding reconcileOnLogin), the retry-restore RE-INSERT keeping dept
 *     (storeSecretToken after pullToken deleted the row), the existing-row update never erasing
 *     dept, and the write-point blank→NULL normalization + column-width truncation
 *     (dept_ids 1024 / dept_names 2048). The plugin-side access_token claim-source fallback
 *     itself lives in plus-provider-oidc and is out of this module's classpath — pinned there
 *     pending a separate authorized plugin test class.</li>
 * <li>R16 login-time reconcile (design §14) — difference-only adds (already-member groups are
 *     skipped with zero audit), the default-group abdication with the unconditional-revoke
 *     ruling pinned (2026-10-26: a manually-added default-group member is revoked exactly like
 *     an auto one — the member table has no source column), D∈H never removed, the no-match
 *     default-group backfill (R16③) leaving every other membership untouched (bound groups
 *     never revoke each other), the steady-state repeated login staying zero-change/zero-audit
 *     (R16⑤), removal-failure isolation, and the REMOVE audit shape (real root uid subject,
 *     synthetic memberRemove URI, SYSTEM_AUTO channel, org-info-only detail).</li>
 * </ol>
 * Discipline: JUnit4 + hand-written mocks + ReflectionTestUtils — no Spring context, no MockMvc,
 * no mockStatic.
 */
public class DeptPermGroupAutoGrantTest {

    @Test
    public void releaseIdentity_usesFirstBridgeValidDepartment() {
        assertEquals("123", ReflectionTestUtils.invokeMethod(DingtalkIdentitySync.class, "firstValidDeptId", "-1,bad,123,456"));
        assertNull(ReflectionTestUtils.invokeMethod(DingtalkIdentitySync.class, "firstValidDeptId", "-1,abc,0"));
        assertEquals("456", ReflectionTestUtils.invokeMethod(DingtalkIdentitySync.class, "firstValidDeptId", "9223372036854775808,456"));
    }

    @Test
    public void releaseIdentity_updatesChangedDepartmentOnly() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO storedUser = new DmAuthUserDO();
        storedUser.setDingtalkUserId("ding-user");
        storedUser.setDingtalkDeptId("100");
        when(userMapper.queryByUid(NEW_UID)).thenReturn(storedUser);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData data = new UserData();
        data.setDingtalkUserId("ding-user");
        data.setDeptIds("200,300");

        sync.sync(NEW_UID, data);

        verify(userMapper).updateDingtalkIdentity(NEW_UID, null, "200");
    }

    @Test
    public void releaseIdentity_unchangedOrMissingClaimsDoNotUpdateAccount() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO storedUser = new DmAuthUserDO();
        storedUser.setDingtalkUserId("ding-user");
        storedUser.setDingtalkDeptId("100");
        when(userMapper.queryByUid(NEW_UID)).thenReturn(storedUser);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData unchanged = new UserData();
        unchanged.setDingtalkUserId("ding-user");
        unchanged.setDeptIds("100");
        sync.sync(NEW_UID, unchanged);
        sync.sync(NEW_UID, new UserData());

        verify(userMapper, never()).updateDingtalkIdentity(anyString(), any(), any());
    }

    @Test
    public void releaseIdentity_changedUserIdKeepsDepartmentWhenClaimMissing() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO storedUser = new DmAuthUserDO();
        storedUser.setDingtalkUserId("old-user");
        storedUser.setDingtalkDeptId("100");
        when(userMapper.queryByUid(NEW_UID)).thenReturn(storedUser);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData data = new UserData();
        data.setDingtalkUserId("new-user");

        sync.sync(NEW_UID, data);

        verify(userMapper).updateDingtalkIdentity(NEW_UID, "new-user", null);
    }

    @Test
    public void avatarSync_changedHttpsAvatarIsWritten() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO storedUser = new DmAuthUserDO();
        storedUser.setAvatar("https://img.example.com/old.png");
        when(userMapper.queryByUid(NEW_UID)).thenReturn(storedUser);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData data = new UserData();
        data.setAvatar("https://img.example.com/new.png");

        sync.sync(NEW_UID, data);

        verify(userMapper).updateAvatar(NEW_UID, "https://img.example.com/new.png");
    }

    @Test
    public void avatarSync_sameAvatarDoesNotWrite() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO storedUser = new DmAuthUserDO();
        storedUser.setAvatar("https://img.example.com/a.png");
        when(userMapper.queryByUid(NEW_UID)).thenReturn(storedUser);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData data = new UserData();
        data.setAvatar("https://img.example.com/a.png");

        sync.sync(NEW_UID, data);

        verify(userMapper, never()).updateAvatar(anyString(), anyString());
    }

    @Test
    public void avatarSync_blankOrNonHttpAvatarIsIgnored() {
        AuthDal authDal = mock(AuthDal.class);
        DmAuthUserMapper userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DingtalkIdentitySync sync = new DingtalkIdentitySync();
        ReflectionTestUtils.setField(sync, "authDal", authDal);
        UserData blank = new UserData();
        blank.setAvatar("   ");
        UserData script = new UserData();
        script.setAvatar("javascript:alert(1)");

        sync.sync(NEW_UID, blank);
        sync.sync(NEW_UID, script);

        verify(userMapper, never()).updateAvatar(anyString(), anyString());
    }

    private static final String PUID          = "9999999999999999";
    private static final String NEW_UID        = "u-new-1";
    private static final String AUTO_URI       = "/system/auto/permGroup/memberAdd";
    private static final String AUTO_RM_URI    = "/system/auto/permGroup/memberRemove";
    private static final String CONF_KEY       = "oidcDeptDefaultPermGroupId";

    private PermGroupDeptServiceImpl service;
    private PermGroupDal             permGroupDal;
    private DmPermGroupDeptMapper    permGroupDeptMapper;
    private DmPermGroupMapper        permGroupMapper;
    private DmPermGroupMemberMapper  permGroupMemberMapper;
    private DmDingtalkDeptMapper     dingtalkDeptMapper;
    private SystemDal                systemDal;
    private PermGroupService         permGroupService;
    private RdpOpAuditService        rdpOpAuditService;

    @Before
    public void setUp() {
        service = new PermGroupDeptServiceImpl();
        permGroupDal = mock(PermGroupDal.class);
        permGroupDeptMapper = mock(DmPermGroupDeptMapper.class);
        permGroupMapper = mock(DmPermGroupMapper.class);
        permGroupMemberMapper = mock(DmPermGroupMemberMapper.class);
        dingtalkDeptMapper = mock(DmDingtalkDeptMapper.class);
        when(permGroupDal.permGroupDeptMapper()).thenReturn(permGroupDeptMapper);
        when(permGroupDal.permGroupMapper()).thenReturn(permGroupMapper);
        when(permGroupDal.permGroupMemberMapper()).thenReturn(permGroupMemberMapper);
        when(permGroupDal.dingtalkDeptMapper()).thenReturn(dingtalkDeptMapper);
        // R16 current-membership reverse lookup — default stub = empty (the first-provision /
        // new-user shape); reconcile tests with existing memberships re-stub per case
        when(permGroupMemberMapper.listGroupIdsByUid(NEW_UID)).thenReturn(new ArrayList<>());
        systemDal = mock(SystemDal.class);
        permGroupService = mock(PermGroupService.class);
        rdpOpAuditService = mock(RdpOpAuditService.class);
        ReflectionTestUtils.setField(service, "permGroupDal", permGroupDal);
        ReflectionTestUtils.setField(service, "systemDal", systemDal);
        ReflectionTestUtils.setField(service, "permGroupService", permGroupService);
        ReflectionTestUtils.setField(service, "rdpOpAuditService", rdpOpAuditService);
    }

    private DmPermGroupDO group(long id, PermGroupStatus status, String creatorUid) {
        DmPermGroupDO group = new DmPermGroupDO();
        group.setId(id);
        group.setStatus(status.name());
        group.setCreatorUid(creatorUid);
        return group;
    }

    private DmPermGroupDO activeGroup(long id) {
        return group(id, PermGroupStatus.ACTIVE, PUID);
    }

    // ==================== 1. claim-parse tolerance ====================

    @Test
    public void parseIds_fiveRawShapes() {
        assertEquals(List.of("1079"), DingDeptClaimParser.parseIds("1079"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("1079,1080"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("1079，1080"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("1079;1080"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("1079；1080"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("1079 1080"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds(" 1079 \t\n 1080 "));
        // JSON array string — both the string-element and the numeric dept_id_list caliber
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("[\"1079\",\"1080\"]"));
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("[1079,1080]"));
    }

    @Test
    public void parseIds_sentinelAndBlankFiltering() {
        assertEquals(List.of("1079", "1080"), DingDeptClaimParser.parseIds("-1,1079,,   ;1080"));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseIds("-1"));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseIds("[-1]"));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseIds(null));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseIds(""));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseIds("   "));
    }

    @Test
    public void parseIds_orderPreservingDedup() {
        assertEquals(List.of("1080", "1079"), DingDeptClaimParser.parseIds("1080,1079,1080"));
    }

    @Test
    public void parseIds_columnWidthCap() {
        String oversized = "9".repeat(70);
        List<String> parsed = DingDeptClaimParser.parseIds(oversized);
        assertEquals(1, parsed.size());
        assertEquals(64, parsed.get(0).length());
    }

    @Test
    public void parseIds_malformedContent_neverThrows() {
        // unterminated / non-JSON bracket content degrades to separator splitting, never throws
        assertFalse(DingDeptClaimParser.parseIds("[abc").isEmpty());
        assertFalse(DingDeptClaimParser.parseIds("[1079,1080").isEmpty());
        assertFalse(DingDeptClaimParser.parseIds("{\"dept\":1}").isEmpty());
        for (String v : DingDeptClaimParser.parseIds("[1079,1080")) {
            assertTrue(v.length() <= 64);
        }
    }

    @Test
    public void parseNames_splitsOnCommasOnly_neverOnWhitespace() {
        assertEquals(List.of("研发 数据组", "DBA组"), DingDeptClaimParser.parseNames("研发 数据组,DBA组"));
        assertEquals(List.of("研发部", "DBA 组"), DingDeptClaimParser.parseNames("研发部；DBA 组"));
        assertEquals(List.of("a b", "c"), DingDeptClaimParser.parseNames("[\"a b\",\"c\"]"));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseNames(null));
        assertEquals(Collections.emptyList(), DingDeptClaimParser.parseNames(" , ,"));
    }

    @Test
    public void parseNames_columnWidthCap() {
        List<String> parsed = DingDeptClaimParser.parseNames("名".repeat(300));
        assertEquals(1, parsed.size());
        assertEquals(256, parsed.get(0).length());
    }

    // ==================== 2. zip degradation ====================

    @Test
    public void zip_alignedPairsPositionally_misalignedDegradesToNullNames() {
        Map<String, String> aligned = DingDeptClaimParser.zip(List.of("1", "2"), List.of("甲", "乙"));
        assertEquals("甲", aligned.get("1"));
        assertEquals("乙", aligned.get("2"));

        // names shorter / longer / absent — EVERY entry degrades to a null name, never shifted
        Map<String, String> shortNames = DingDeptClaimParser.zip(List.of("1", "2", "3"), List.of("甲", "乙"));
        assertEquals(3, shortNames.size());
        assertNull(shortNames.get("1"));
        assertNull(shortNames.get("2"));
        assertNull(shortNames.get("3"));
        Map<String, String> longNames = DingDeptClaimParser.zip(List.of("1"), List.of("甲", "乙"));
        assertNull(longNames.get("1"));
        assertNull(DingDeptClaimParser.zip(List.of("1"), null).get("1"));
        assertTrue(DingDeptClaimParser.zip(null, List.of("甲")).isEmpty());
        assertTrue(DingDeptClaimParser.zip(Collections.emptyList(), Collections.emptyList()).isEmpty());
    }

    // ============ 3. reconcileOnLogin matching semantics (first-provision shape: empty current) ============

    @Test
    public void noDeptClaim_shortCircuitsFullyDormant() {
        service.reconcileOnLogin(PUID, NEW_UID, null, null);
        service.reconcileOnLogin(PUID, NEW_UID, "", "研发部");
        service.reconcileOnLogin(PUID, NEW_UID, "-1,,  ", null);
        verifyNoInteractions(permGroupDal, permGroupService, systemDal, rdpOpAuditService);
    }

    @Test
    public void multiDept_unionGranted_defaultConfigNeverConsulted() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L, 12L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(activeGroup(12L));

        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> deptCaptor = ArgumentCaptor.forClass(List.class);
        verify(permGroupDeptMapper).listGroupIdsByDepts(eq(PUID), deptCaptor.capture());
        assertEquals(List.of("1079", "1080"), deptCaptor.getValue());

        ArgumentCaptor<PermGroupMemberFO> foCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService, times(2)).addMembers(eq(PUID), eq(PUID), foCaptor.capture());
        assertEquals(Long.valueOf(11L), foCaptor.getAllValues().get(0).getGroupId());
        assertEquals(Long.valueOf(12L), foCaptor.getAllValues().get(1).getGroupId());
        for (PermGroupMemberFO fo : foCaptor.getAllValues()) {
            assertEquals(List.of(NEW_UID), fo.getUids());
        }
        // a non-empty match NEVER falls back to the default-group config — and for the new-user
        // shape (empty current membership) the lazy default-group resolution of R16② never fires
        verifyNoInteractions(systemDal);
        // first provisioning is grant-only: removal requires D∈current, impossible with current=∅
        verify(permGroupService, never()).removeMembers(anyString(), anyString(), any(PermGroupMemberFO.class));
    }

    @Test
    public void duplicateCandidateGroups_deduped() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(Arrays.asList(11L, 11L, 12L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(activeGroup(12L));

        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", null);

        ArgumentCaptor<PermGroupMemberFO> foCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService, times(2)).addMembers(eq(PUID), eq(PUID), foCaptor.capture());
        assertEquals(Long.valueOf(11L), foCaptor.getAllValues().get(0).getGroupId());
        assertEquals(Long.valueOf(12L), foCaptor.getAllValues().get(1).getGroupId());
    }

    @Test
    public void missingInactiveAndForeignGroups_skipped() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList()))
            .thenReturn(new ArrayList<>(List.of(11L, 12L, 13L, 14L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(null); // concurrently deleted
        when(permGroupMapper.selectById(13L)).thenReturn(group(13L, PermGroupStatus.INACTIVE, PUID));
        when(permGroupMapper.selectById(14L)).thenReturn(group(14L, PermGroupStatus.ACTIVE, "other-tenant"));

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        ArgumentCaptor<PermGroupMemberFO> foCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService, times(1)).addMembers(eq(PUID), eq(PUID), foCaptor.capture());
        assertEquals(Long.valueOf(11L), foCaptor.getValue().getGroupId());
        // some groups matched the binding (then filtered) — NO default fallback in this case
        verifyNoInteractions(systemDal);
    }

    @Test
    public void noMatch_fallsBackToConfiguredDefaultGroup() {
        assertEquals("config key pinned", CONF_KEY, RootUserConfig.Fields.oidcDeptDefaultPermGroupId);
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>());
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        ArgumentCaptor<PermGroupMemberFO> foCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService).addMembers(eq(PUID), eq(PUID), foCaptor.capture());
        assertEquals(Long.valueOf(77L), foCaptor.getValue().getGroupId());
        assertEquals(List.of(NEW_UID), foCaptor.getValue().getUids());
    }

    @Test
    public void defaultGroup_unset_malformed_missingOrInactive_neverGrants() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>());

        // unset
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn(null);
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);
        // blank
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("  ");
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);
        // malformed
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("not-a-number");
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);
        // configured group deleted
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(null);
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);
        // configured group disabled
        when(permGroupMapper.selectById(77L)).thenReturn(group(77L, PermGroupStatus.INACTIVE, PUID));
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        verifyNoInteractions(permGroupService, rdpOpAuditService);
    }

    @Test
    public void addMembersFailure_isolatedAndNeverThrown() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L, 12L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(activeGroup(12L));
        doThrow(new RuntimeException("expansion blew up")).when(permGroupService)
            .addMembers(eq(PUID), eq(PUID), org.mockito.ArgumentMatchers.argThat(
                fo -> fo != null && Long.valueOf(11L).equals(fo.getGroupId())));

        // must not throw — R5: provisioning and login are untouchable
        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", null);

        // the failing group is skipped, the remaining one still granted
        verify(permGroupService).addMembers(eq(PUID), eq(PUID), org.mockito.ArgumentMatchers.argThat(
            fo -> fo != null && Long.valueOf(12L).equals(fo.getGroupId())));
        // only the successful grant is audited
        verify(rdpOpAuditService, times(1)).logAndAddOperationAudit(anyString(), anyString(), anyString(), isNull(),
            any(), any(), any(), any(), any(), any(AuditChainMO.class));
    }

    // ==================== 4. audit shape ====================

    @Test
    public void auditShape_realRootUid_syntheticUri_systemAutoChannel_orgInfoOnly() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));

        service.reconcileOnLogin(PUID, NEW_UID, "1079", "研发部");

        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<AuditChainMO> chainCaptor = ArgumentCaptor.forClass(AuditChainMO.class);
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_URI), isNull(),
            eq(11L), objCaptor.capture(), eq(SecurityLevel.HIGH), eq(AuditType.ADD_PERM_GROUP_MEMBER),
            eq(ResourceType.PERM_GROUP), chainCaptor.capture());
        assertEquals(AuditChannel.SYSTEM_AUTO, chainCaptor.getValue().getChannel());

        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) objCaptor.getValue();
        assertEquals(11L, obj.get("groupId"));
        assertEquals(NEW_UID, obj.get("memberUid"));
        assertEquals(List.of("1079"), obj.get("triggerDeptIds"));
        assertEquals(List.of("研发部"), obj.get("triggerDeptNames"));
        assertEquals("BOUND_MATCH", obj.get("reason"));
        assertEquals("OIDC_DEPT_AUTO_GRANT", obj.get("via"));
        // R11: organizational information only — no personal-field keys in the detail object
        assertFalse(obj.containsKey("phone"));
        assertFalse(obj.containsKey("email"));
        assertFalse(obj.containsKey("userName"));
    }

    @Test
    public void misalignedNames_auditOmitsNames() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));

        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", "研发部");

        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_URI), isNull(),
            eq(11L), objCaptor.capture(), eq(SecurityLevel.HIGH), eq(AuditType.ADD_PERM_GROUP_MEMBER),
            eq(ResourceType.PERM_GROUP), any(AuditChainMO.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) objCaptor.getValue();
        assertEquals(Collections.emptyList(), obj.get("triggerDeptNames"));
    }

    @Test
    public void auditFailure_neverThrown_membershipKept() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        doThrow(new RuntimeException("audit sink down")).when(rdpOpAuditService)
            .logAndAddOperationAudit(anyString(), anyString(), anyString(), isNull(), any(), any(), any(), any(), any(),
                any(AuditChainMO.class));

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        verify(permGroupService).addMembers(eq(PUID), eq(PUID), any(PermGroupMemberFO.class));
    }

    // ==================== 5. upsertDictOnLogin precipitation ====================

    @Test
    public void upsertDict_alignedNames_precipitatesPairs() {
        service.upsertDictOnLogin(PUID, "1079,1080", "研发部,DBA 组");

        ArgumentCaptor<String> idCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> nameCaptor = ArgumentCaptor.forClass(String.class);
        verify(dingtalkDeptMapper, times(2)).upsertOnLogin(eq(PUID), idCaptor.capture(), nameCaptor.capture(),
            any(Date.class));
        assertEquals(List.of("1079", "1080"), idCaptor.getAllValues());
        assertEquals(List.of("研发部", "DBA 组"), nameCaptor.getAllValues());
    }

    @Test
    public void upsertDict_misalignedNames_idOnlyWithNullNames() {
        service.upsertDictOnLogin(PUID, "1079,1080,1081", "研发部,DBA组");

        ArgumentCaptor<String> idCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> nameCaptor = ArgumentCaptor.forClass(String.class);
        verify(dingtalkDeptMapper, times(3)).upsertOnLogin(eq(PUID), idCaptor.capture(), nameCaptor.capture(),
            any(Date.class));
        assertEquals(List.of("1079", "1080", "1081"), idCaptor.getAllValues());
        for (String name : nameCaptor.getAllValues()) {
            assertNull(name);
        }
    }

    @Test
    public void upsertDict_sentinelFilteredAndBlankNoop() {
        service.upsertDictOnLogin(PUID, "-1,1079", null);
        verify(dingtalkDeptMapper, times(1)).upsertOnLogin(eq(PUID), eq("1079"), isNull(), any(Date.class));

        service.upsertDictOnLogin(PUID, null, "研发部");
        service.upsertDictOnLogin(PUID, "  ", "研发部");
        service.upsertDictOnLogin(PUID, "-1", "-1");
        // the three no-op calls precipitate nothing — the mapper total stays at the single "1079" row
        verify(dingtalkDeptMapper, times(1)).upsertOnLogin(anyString(), anyString(), any(), any(Date.class));
        verifyNoInteractions(permGroupService, systemDal, rdpOpAuditService);
    }

    // ==================== 6. R14 dept-claim carry-through (csrf row) ====================

    /** LoginServiceImpl.restoreDeptClaimsCarryThrough — private static pure function, no Spring context needed. */
    private static boolean restoreCarryThrough(UserData loginData, DmAuthCsrfTokenDO row) {
        Boolean restored = ReflectionTestUtils.invokeMethod(LoginServiceImpl.class, "restoreDeptClaimsCarryThrough", loginData, row);
        return Boolean.TRUE.equals(restored);
    }

    @Test
    public void carryThrough_backfillsBlankReplayUserData_andFeedsReconcileOnLogin() {
        UserData loginData = new UserData();
        DmAuthCsrfTokenDO row = new DmAuthCsrfTokenDO();
        row.setDeptIds("1079,1080");
        row.setDeptNames("研发部,DBA组");

        assertTrue(restoreCarryThrough(loginData, row));
        assertEquals("1079,1080", loginData.getDeptIds());
        assertEquals("研发部,DBA组", loginData.getDeptNames());

        // the back-filled values are exactly what the provisioning wiring consumes downstream
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>());
        service.reconcileOnLogin(PUID, NEW_UID, loginData.getDeptIds(), loginData.getDeptNames());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> deptCaptor = ArgumentCaptor.forClass(List.class);
        verify(permGroupDeptMapper).listGroupIdsByDepts(eq(PUID), deptCaptor.capture());
        assertEquals(List.of("1079", "1080"), deptCaptor.getValue());
    }

    @Test
    public void carryThrough_preservesDingtalkUserIdAcrossProvisioningReplay() {
        UserData replay = new UserData();
        DmAuthCsrfTokenDO row = new DmAuthCsrfTokenDO();
        row.setDingtalkUserId("ding-user-001");
        assertTrue(restoreCarryThrough(replay, row));
        assertEquals("ding-user-001", replay.getDingtalkUserId());
    }

    @Test
    public void carryThrough_replaySurfacedClaimsWin_perFieldRestore_noopOnEmptySources() {
        DmAuthCsrfTokenDO row = new DmAuthCsrfTokenDO();
        row.setDeptIds("1079");
        row.setDeptNames("研发部");

        // both fields already surfaced by the replay → the row NEVER overwrites them
        UserData full = new UserData();
        full.setDeptIds("2001");
        full.setDeptNames("从idToken");
        assertFalse(restoreCarryThrough(full, row));
        assertEquals("2001", full.getDeptIds());
        assertEquals("从idToken", full.getDeptNames());

        // per-field: ids from the replay win, the blank name is restored from the row
        UserData mixed = new UserData();
        mixed.setDeptIds("2001");
        assertTrue(restoreCarryThrough(mixed, row));
        assertEquals("2001", mixed.getDeptIds());
        assertEquals("研发部", mixed.getDeptNames());

        // null row (no-token direct login) and blank columns (every non-OIDC provider) → dormant no-ops
        UserData bare = new UserData();
        assertFalse(restoreCarryThrough(bare, null));
        assertFalse(restoreCarryThrough(bare, new DmAuthCsrfTokenDO()));
        assertNull(bare.getDeptIds());
        assertNull(bare.getDeptNames());
    }

    /** Hand-built CsrfTokenServiceImpl over a mocked AuthDal/mapper — no Spring, no cleaner thread (init() untouched). */
    private DmAuthCsrfTokenMapper csrfMapper;

    private CsrfTokenServiceImpl newCsrfService() {
        CsrfTokenServiceImpl csrf = new CsrfTokenServiceImpl();
        AuthDal authDal = mock(AuthDal.class);
        csrfMapper = mock(DmAuthCsrfTokenMapper.class);
        when(authDal.csrfTokenMapper()).thenReturn(csrfMapper);
        ReflectionTestUtils.setField(csrf, "authDal", authDal);
        return csrf;
    }

    @Test
    public void pushTokenOverload_carriesDept_blankNormalizedToNull_legacySignatureDeptFree() {
        CsrfTokenServiceImpl csrf = newCsrfService();

        csrf.pushToken("id-token-raw", "1079,1080", "研发部,DBA组");
        ArgumentCaptor<DmAuthCsrfTokenDO> captor = ArgumentCaptor.forClass(DmAuthCsrfTokenDO.class);
        verify(csrfMapper).insert(captor.capture());
        assertEquals("id-token-raw", captor.getValue().getSecretToken());
        assertEquals("1079,1080", captor.getValue().getDeptIds());
        assertEquals("研发部,DBA组", captor.getValue().getDeptNames());

        // write-point column-width truncation (design §13.4): dept_ids varchar(1024) / dept_names varchar(2048)
        csrf.pushToken("t2", "9".repeat(1100), "名".repeat(2100));
        verify(csrfMapper, times(2)).insert(captor.capture());
        assertEquals(1024, captor.getValue().getDeptIds().length());
        assertEquals(2048, captor.getValue().getDeptNames().length());

        // blank → NULL; the legacy single-arg signature (every non-OIDC caller) stays dept-free
        csrf.pushToken("t3", "  ", "");
        csrf.pushToken("t4");
        // fresh captor: getAllValues() = exactly the four inserts (a reused captor would accumulate
        // the earlier verifies' captures and shift the indices)
        ArgumentCaptor<DmAuthCsrfTokenDO> allCaptor = ArgumentCaptor.forClass(DmAuthCsrfTokenDO.class);
        verify(csrfMapper, times(4)).insert(allCaptor.capture());
        assertEquals(4, allCaptor.getAllValues().size());
        for (DmAuthCsrfTokenDO inserted : allCaptor.getAllValues().subList(2, 4)) {
            assertNull(inserted.getDeptIds());
            assertNull(inserted.getDeptNames());
        }
    }

    @Test
    public void storeSecretToken_retryRestoreReinsertsWithDept_existingRowDeptNeverErased() {
        CsrfTokenServiceImpl csrf = newCsrfService();

        // retry path: pullToken already deleted the row → the restore RE-INSERTS and must carry the
        // dept values through, otherwise the retried completion POST loses the auto-grant claims
        when(csrfMapper.queryByToken("tok")).thenReturn(null);
        csrf.storeSecretToken("tok", "id-token-raw", "1079", "研发部");
        ArgumentCaptor<DmAuthCsrfTokenDO> insertCaptor = ArgumentCaptor.forClass(DmAuthCsrfTokenDO.class);
        verify(csrfMapper).insert(insertCaptor.capture());
        assertEquals("id-token-raw", insertCaptor.getValue().getSecretToken());
        assertEquals("1079", insertCaptor.getValue().getDeptIds());
        assertEquals("研发部", insertCaptor.getValue().getDeptNames());

        // existing-row path (legacy two-arg call): the service passes the row it read straight to
        // updateToken — whose SET clause never writes dept columns — so the carry-through survives
        DmAuthCsrfTokenDO existing = new DmAuthCsrfTokenDO();
        existing.setToken("tok2");
        existing.setSecretToken("old-secret");
        existing.setDeptIds("1079");
        existing.setDeptNames("研发部");
        when(csrfMapper.queryByToken("tok2")).thenReturn(existing);
        csrf.storeSecretToken("tok2", "new-secret");
        ArgumentCaptor<DmAuthCsrfTokenDO> updateCaptor = ArgumentCaptor.forClass(DmAuthCsrfTokenDO.class);
        verify(csrfMapper).updateToken(eq("tok2"), updateCaptor.capture());
        assertEquals("new-secret", updateCaptor.getValue().getSecretToken());
        assertEquals("1079", updateCaptor.getValue().getDeptIds());
        assertEquals("研发部", updateCaptor.getValue().getDeptNames());
        // still only the single retry-path insert — the existing row was updated, never re-inserted
        verify(csrfMapper, times(1)).insert(any(DmAuthCsrfTokenDO.class));
    }

    // ==================== 7. R16 login-time reconcile (design §14 boundary matrix) ====================

    /** Re-stubs the current-membership reverse lookup (setUp default = empty = the new-user shape). */
    private void stubCurrentMemberships(Long... groupIds) {
        when(permGroupMemberMapper.listGroupIdsByUid(NEW_UID)).thenReturn(new ArrayList<>(List.of(groupIds)));
    }

    @Test
    public void reconcile_addsOnlyDifference_alreadyMemberGroupSkippedZeroExtraAudit() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L, 12L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(activeGroup(12L));
        stubCurrentMemberships(11L); // e.g. granted by a previous login

        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", null);

        ArgumentCaptor<PermGroupMemberFO> foCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService, times(1)).addMembers(eq(PUID), eq(PUID), foCaptor.capture());
        assertEquals(Long.valueOf(12L), foCaptor.getValue().getGroupId());
        assertEquals(List.of(NEW_UID), foCaptor.getValue().getUids());
        // exactly one real change → exactly one audit row (the already-member group is never re-audited, R16⑤)
        verify(rdpOpAuditService, times(1)).logAndAddOperationAudit(anyString(), anyString(), anyString(), isNull(),
            any(), any(), any(), any(), any(), any(AuditChainMO.class));
        // current ∖ matched = ∅ → the default-group abdication can never apply → config never read
        verifyNoInteractions(systemDal);
        verify(permGroupService, never()).removeMembers(anyString(), anyString(), any(PermGroupMemberFO.class));
    }

    @Test
    public void reconcile_defaultGroupAbdication_unconditionalRevoke_manualMemberRulingPinned() {
        // The dept binding hits group 11 while the user currently sits ONLY in default group 77 —
        // conceptually added there MANUALLY via the console. R16② user ruling 2026-10-26 pins the
        // UNCONDITIONAL revoke: the member table has no source column, so a manual membership is
        // indistinguishable from an auto one and is removed exactly alike (accepted consequence).
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(77L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        // difference add
        ArgumentCaptor<PermGroupMemberFO> addCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService).addMembers(eq(PUID), eq(PUID), addCaptor.capture());
        assertEquals(Long.valueOf(11L), addCaptor.getValue().getGroupId());
        assertEquals(List.of(NEW_UID), addCaptor.getValue().getUids());
        // abdication removal — call shape mirrors the PermissionGroupController.memberRemove precedent (puid, puid, fo)
        ArgumentCaptor<PermGroupMemberFO> rmCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService).removeMembers(eq(PUID), eq(PUID), rmCaptor.capture());
        assertEquals(Long.valueOf(77L), rmCaptor.getValue().getGroupId());
        assertEquals(List.of(NEW_UID), rmCaptor.getValue().getUids());
        // one ADD and one REMOVE audit row
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_URI), isNull(),
            eq(11L), any(), eq(SecurityLevel.HIGH), eq(AuditType.ADD_PERM_GROUP_MEMBER), eq(ResourceType.PERM_GROUP),
            any(AuditChainMO.class));
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_RM_URI), isNull(),
            eq(77L), any(), eq(SecurityLevel.HIGH), eq(AuditType.REMOVE_PERM_GROUP_MEMBER), eq(ResourceType.PERM_GROUP),
            any(AuditChainMO.class));
    }

    @Test
    public void reconcile_defaultGroupItselfBound_neverRemoved() {
        // design §14.4 matrix row: D ∈ H (the default group itself is bound to the dept) → add H,
        // NEVER remove D (the D∉H abdication condition can never hold)
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(77L)));
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(77L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        // zero change: the user already has the only matched group
        verifyNoInteractions(permGroupService, rdpOpAuditService);
        // current ∖ matched = ∅ → abdication impossible → the default config is never even read
        verifyNoInteractions(systemDal);
    }

    @Test
    public void reconcile_noBoundMatch_backfillsDefaultGroup_otherMembershipsUntouched() {
        // R16③: no binding hit and the user is NOT in D → backfill add (keeps the "no bound group
        // ⇒ always in the default group" invariant; an admin's manual removal of such a user is
        // re-added on the next login). The unrelated membership in group 55 is NEVER touched —
        // only the default group participates in removal, bound/other groups never revoke each other.
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>());
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(55L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        ArgumentCaptor<PermGroupMemberFO> addCaptor = ArgumentCaptor.forClass(PermGroupMemberFO.class);
        verify(permGroupService).addMembers(eq(PUID), eq(PUID), addCaptor.capture());
        assertEquals(Long.valueOf(77L), addCaptor.getValue().getGroupId());
        assertEquals(List.of(NEW_UID), addCaptor.getValue().getUids());
        verify(permGroupService, never()).removeMembers(anyString(), anyString(), any(PermGroupMemberFO.class));
        // the backfill audits with reason=FALLBACK (first-provision fallback and backfill share the branch)
        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_URI), isNull(),
            eq(77L), objCaptor.capture(), eq(SecurityLevel.HIGH), eq(AuditType.ADD_PERM_GROUP_MEMBER),
            eq(ResourceType.PERM_GROUP), any(AuditChainMO.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) objCaptor.getValue();
        assertEquals("FALLBACK", obj.get("reason"));
    }

    @Test
    public void reconcile_noBoundMatch_alreadyInDefaultGroup_noopZeroAudit() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>());
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(77L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        verifyNoInteractions(permGroupService, rdpOpAuditService);
    }

    @Test
    public void reconcile_steadyStateRepeatedLogin_zeroChangeZeroAudit() {
        // R16⑤: the daily-relogin path where everything is already aligned — the MOST frequent
        // scenario. Zero change must mean zero membership calls, zero audits and zero info noise.
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L, 12L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(permGroupMapper.selectById(12L)).thenReturn(activeGroup(12L));
        stubCurrentMemberships(11L, 12L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079,1080", null);

        verifyNoInteractions(permGroupService, rdpOpAuditService);
        // abdication impossible (current ⊆ matched) → not even the config read happens per login
        verifyNoInteractions(systemDal);
    }

    @Test
    public void reconcile_removeFailure_isolatedFromAdds_neverThrown() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(77L);
        doThrow(new RuntimeException("reclaim blew up")).when(permGroupService)
            .removeMembers(eq(PUID), eq(PUID), any(PermGroupMemberFO.class));

        // must not throw — R5/R16⑥: provisioning/login are untouchable
        service.reconcileOnLogin(PUID, NEW_UID, "1079", null);

        // the add ran and stays committed even though the removal failed afterwards
        verify(permGroupService).addMembers(eq(PUID), eq(PUID), org.mockito.ArgumentMatchers.argThat(
            fo -> fo != null && Long.valueOf(11L).equals(fo.getGroupId())));
        // only the successful ADD is audited — a failed removal must never write a REMOVE row
        verify(rdpOpAuditService, times(1)).logAndAddOperationAudit(anyString(), anyString(), anyString(), isNull(),
            any(), any(), any(), any(), any(), any(AuditChainMO.class));
    }

    @Test
    public void auditShape_remove_realRootUid_syntheticUri_systemAutoChannel_orgInfoOnly() {
        when(permGroupDeptMapper.listGroupIdsByDepts(eq(PUID), anyList())).thenReturn(new ArrayList<>(List.of(11L)));
        when(permGroupMapper.selectById(11L)).thenReturn(activeGroup(11L));
        when(systemDal.fetchSystemConf(CONF_KEY)).thenReturn("77");
        when(permGroupMapper.selectById(77L)).thenReturn(activeGroup(77L));
        stubCurrentMemberships(77L);

        service.reconcileOnLogin(PUID, NEW_UID, "1079", "研发部");

        ArgumentCaptor<Object> objCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<AuditChainMO> chainCaptor = ArgumentCaptor.forClass(AuditChainMO.class);
        verify(rdpOpAuditService).logAndAddOperationAudit(eq(PUID), eq(PUID), eq(AUTO_RM_URI), isNull(),
            eq(77L), objCaptor.capture(), eq(SecurityLevel.HIGH), eq(AuditType.REMOVE_PERM_GROUP_MEMBER),
            eq(ResourceType.PERM_GROUP), chainCaptor.capture());
        assertEquals(AuditChannel.SYSTEM_AUTO, chainCaptor.getValue().getChannel());

        @SuppressWarnings("unchecked")
        Map<String, Object> obj = (Map<String, Object>) objCaptor.getValue();
        assertEquals(77L, obj.get("groupId"));
        assertEquals(NEW_UID, obj.get("memberUid"));
        assertEquals(List.of("1079"), obj.get("triggerDeptIds"));
        assertEquals(List.of("研发部"), obj.get("triggerDeptNames"));
        assertEquals("OIDC_DEPT_AUTO_REVOKE", obj.get("via"));
        // R11: organizational information only — no personal-field keys in the detail object
        assertFalse(obj.containsKey("phone"));
        assertFalse(obj.containsKey("email"));
        assertFalse(obj.containsKey("userName"));
    }
}
