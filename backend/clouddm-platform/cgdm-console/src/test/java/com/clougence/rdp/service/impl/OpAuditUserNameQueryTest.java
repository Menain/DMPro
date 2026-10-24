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
package com.clougence.rdp.service.impl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.model.vo.RdpOpAuditVO;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.MonitorDal;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.mapper.monitor.DmMonOpAuditMapper;
import com.clougence.clouddm.platform.dal.model.ResourceType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.monitor.AuditType;
import com.clougence.clouddm.platform.dal.model.monitor.DmMonOpAuditDO;
import com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel;

/**
 * C13 test class (task 10-25-audit-username-filter-fix, D-03 = 静态审查 F-26): the audit
 * queryByUserName retrieval — the userName filter was silently ignored (the controller built the
 * tenant uid list and never passed it down; the service called queryByUidsJoinUrlAuth WITHOUT any
 * uid condition → the whole tenant page came back). No existing audit test class carried this
 * method (AuditDetailQueryTest = the C8 detail endpoint face, AuditChainColumnTest = the write
 * sink), hence this authorized new class.
 * <p>
 * Pins:
 * <ol>
 * <li>the tenant-scoped resolution: userName → UID set (primary itself via uid==puid ∨
 *     sub-accounts via parentId==the tenant root id); a cross-tenant namesake NEVER contributes a
 *     uid; same-tenant namesakes union; a missing tenant root fails closed;</li>
 * <li>no degradation: an empty resolution returns an EMPTY page and never touches the audit
 *     mapper (verifyNoInteractions — the pre-fix whole-tenant query is structurally unreachable);</li>
 * <li>pass-through invariance: dates / level / type / resource / startId paging / pageSize
 *     normalization keep their exact pre-fix semantics;</li>
 * <li>the mapper XML shape: {@code queryByUidsJoinUrlAuth} renders the additive
 *     {@code AND uid IN (…)} predicate ONLY for a non-empty uid set — with uids null/empty the
 *     normalized SQL is byte-identical to the pre-fix statement (bare-MyBatis BoundSql pin, no
 *     Spring); the owner_uid tenant boundary renders in every arm.</li>
 * </ol>
 * Caliber note (prd §2.1): the username exact match rides the DB ({@code username = #{userName}}
 * via the existing listByUserName statement) — so the CASE-SENSITIVITY caliber follows the DB
 * collation and is a real-DB concern left to the integration round; this unit face pins the
 * tenant scoping and the statement shape, not the collation.
 * <p>
 * Discipline: JUnit4 + hand-written mocks + ReflectionTestUtils — no Spring context.
 */
public class OpAuditUserNameQueryTest {

    private RdpOpAuditServiceImpl service;
    private DmAuthUserMapper      userMapper;
    private DmMonOpAuditMapper    opAuditMapper;

    private static final String PUID          = "puid-1";
    private static final long   PRIMARY_ID    = 100L;
    private static final String SUB_ALICE_UID = "uid-alice";
    private static final String SUB_BOB_UID   = "uid-bob";

    private DmAuthUserDO primary;

    @Before
    public void setUp() {
        service = new RdpOpAuditServiceImpl();
        AuthDal authDal = mock(AuthDal.class);
        userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        primary = user(PUID, "primary-name", null);
        primary.setId(PRIMARY_ID);
        when(userMapper.queryByUid(PUID)).thenReturn(primary);
        MonitorDal monitorDal = mock(MonitorDal.class);
        opAuditMapper = mock(DmMonOpAuditMapper.class);
        when(monitorDal.opAuditMapper()).thenReturn(opAuditMapper);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "monitorDal", monitorDal);
    }

    private static DmAuthUserDO user(String uid, String username, Long parentId) {
        DmAuthUserDO userDO = new DmAuthUserDO();
        userDO.setUid(uid);
        userDO.setUsername(username);
        userDO.setParentId(parentId);
        return userDO;
    }

    private static DmMonOpAuditDO auditRow(long id, String uid, String userName) {
        DmMonOpAuditDO row = new DmMonOpAuditDO();
        row.setId(id);
        row.setUid(uid);
        row.setUserName(userName);
        row.setOwnerUid(PUID);
        row.setAuditType(AuditType.GHOST_EXECUTE);
        row.setResourceType(ResourceType.PURE_URL);
        row.setOperationUri("/system/prodRelease/ghost/dispatch");
        return row;
    }

    private static void stubAnyAuditQuery(DmMonOpAuditMapper mapper, List<DmMonOpAuditDO> rows) {
        when(mapper.queryByUidsJoinUrlAuth(anyString(), anyList(), any(), any(), any(), any(), any(), anyLong(), anyInt())).thenReturn(rows);
    }

    @SuppressWarnings("rawtypes")
    private static List capturedUids(DmMonOpAuditMapper mapper) {
        ArgumentCaptor<List> uidsCaptor = ArgumentCaptor.forClass(List.class);
        verify(mapper).queryByUidsJoinUrlAuth(eq(PUID), uidsCaptor.capture(), any(), any(), any(), any(), any(), anyLong(), anyInt());
        return uidsCaptor.getValue();
    }

    // ==================== 1. the tenant-scoped resolution ====================

    @Test
    public void matchedSubAccount_uidPredicateReachesMapper_rowsReturned() {
        when(userMapper.listByUserName("alice")).thenReturn(List.of(user(SUB_ALICE_UID, "alice", PRIMARY_ID)));
        stubAnyAuditQuery(opAuditMapper, List.of(auditRow(1L, SUB_ALICE_UID, "alice")));

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 10);

        assertEquals(1, vos.size());
        assertEquals(SUB_ALICE_UID, vos.get(0).getUid());
        assertEquals("alice", vos.get(0).getUserName());
        assertEquals(List.of(SUB_ALICE_UID), capturedUids(opAuditMapper));
    }

    @Test
    public void primaryAccountItself_resolvesToPuid() {
        // the primary row matches by uid==puid (its parentId is null — the parentId arm cannot
        // carry it, the uid arm must)
        when(userMapper.listByUserName("primary-name")).thenReturn(List.of(primary));
        stubAnyAuditQuery(opAuditMapper, List.of(auditRow(2L, PUID, "primary-name")));

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "primary-name", null, null, null, null, null, 0L, 20);

        assertEquals(1, vos.size());
        assertEquals(List.of(PUID), capturedUids(opAuditMapper));
    }

    @Test
    public void multipleSubAccounts_onlyTheMatchedUidIsPassed() {
        // alice exists in the tenant too, but the DB-side exact match for "bob" never returns her
        when(userMapper.listByUserName("bob")).thenReturn(List.of(user(SUB_BOB_UID, "bob", PRIMARY_ID)));
        stubAnyAuditQuery(opAuditMapper, new ArrayList<>());

        service.findAuditByUserName(PUID, "bob", null, null, null, null, null, 0L, 20);

        List<?> uids = capturedUids(opAuditMapper);
        assertEquals(List.of(SUB_BOB_UID), uids);
        assertFalse("the unmatched sibling sub-account must not ride the filter", uids.contains(SUB_ALICE_UID));
    }

    @Test
    public void sameTenantNamesakes_unionOfUids() {
        // 同名口径: two in-tenant accounts sharing one username → the union reaches the IN list
        when(userMapper.listByUserName("ops")).thenReturn(List.of(
            user("uid-ops-1", "ops", PRIMARY_ID),
            user("uid-ops-2", "ops", PRIMARY_ID)));
        stubAnyAuditQuery(opAuditMapper, new ArrayList<>());

        service.findAuditByUserName(PUID, "ops", null, null, null, null, null, 0L, 20);

        assertEquals(List.of("uid-ops-1", "uid-ops-2"), capturedUids(opAuditMapper));
    }

    // ==================== 2. cross-tenant isolation + no degradation ====================

    @Test
    public void crossTenantNamesakeOnly_emptyPage_auditMapperNeverCalled() {
        // the ONLY "alice" row belongs to another tenant's primary (id=999) — filtered out by the
        // parentId arm; the resolution is empty → empty page, NO whole-tenant fallback query
        when(userMapper.listByUserName("alice")).thenReturn(List.of(user("uid-evil-alice", "alice", 999L)));

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 20);

        assertTrue(vos.isEmpty());
        verifyNoInteractions(opAuditMapper);
    }

    @Test
    public void mixedNamesakes_onlyTheTenantUidReachesMapper() {
        when(userMapper.listByUserName("alice")).thenReturn(List.of(
            user("uid-evil-alice", "alice", 999L),
            user(SUB_ALICE_UID, "alice", PRIMARY_ID)));
        stubAnyAuditQuery(opAuditMapper, List.of(auditRow(3L, SUB_ALICE_UID, "alice")));

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 20);

        assertEquals(1, vos.size());
        assertEquals(List.of(SUB_ALICE_UID), capturedUids(opAuditMapper));
    }

    @Test
    public void unknownUserName_emptyPage_neverDegradesToWholeTenantQuery() {
        when(userMapper.listByUserName("nobody")).thenReturn(new ArrayList<>());

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "nobody", null, null, null, null, null, 0L, 20);

        assertTrue(vos.isEmpty());
        // the pre-fix defect face: the whole-tenant query must be structurally unreachable here
        verifyNoInteractions(opAuditMapper);
    }

    @Test
    public void tenantRootMissing_failsClosed() {
        when(userMapper.queryByUid(PUID)).thenReturn(null); // the session tenant root row is gone

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 20);

        assertTrue(vos.isEmpty());
        verify(userMapper, never()).listByUserName(anyString()); // closed BEFORE the name resolution
        verifyNoInteractions(opAuditMapper);
    }

    // ==================== 3. pre-fix pass-through semantics unchanged ====================

    @Test
    public void combinedFilters_andStartIdPaging_passThroughUnchanged() {
        when(userMapper.listByUserName("alice")).thenReturn(List.of(user(SUB_ALICE_UID, "alice", PRIMARY_ID)));
        Date start = new Date(1_600_000_000_000L);
        Date end = new Date(1_700_000_000_000L);
        stubAnyAuditQuery(opAuditMapper, List.of(auditRow(4L, SUB_ALICE_UID, "alice")));

        service.findAuditByUserName(PUID, "alice", SecurityLevel.HIGH, "GHOST_EXECUTE", "PURE_URL", start, end, 123L, 10);

        // 组合过滤 + startId 续页: every other condition keeps its exact pre-fix pass-through
        verify(opAuditMapper).queryByUidsJoinUrlAuth(PUID, List.of(SUB_ALICE_UID), SecurityLevel.HIGH, "GHOST_EXECUTE", "PURE_URL", start, end, 123L, 10);
    }

    @Test
    public void pageSizeNormalization_preFixSemanticsUnchanged() {
        when(userMapper.listByUserName("alice")).thenReturn(List.of(user(SUB_ALICE_UID, "alice", PRIMARY_ID)));
        stubAnyAuditQuery(opAuditMapper, null); // the pre-existing null-result guard

        List<RdpOpAuditVO> vos = service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 0);
        assertTrue(vos.isEmpty());
        service.findAuditByUserName(PUID, "alice", null, null, null, null, null, 0L, 61);

        verify(opAuditMapper).queryByUidsJoinUrlAuth(PUID, List.of(SUB_ALICE_UID), null, null, null, null, null, 0L, 20); // DEFAULT_PAGE_SIZE
        verify(opAuditMapper).queryByUidsJoinUrlAuth(PUID, List.of(SUB_ALICE_UID), null, null, null, null, null, 0L, 60); // MAX_PAGE_SIZE clamp
    }

    @Test
    public void blankUserName_stillRejected() {
        try {
            service.findAuditByUserName(PUID, "   ", null, null, null, null, null, 0L, 20);
            fail("the pre-fix blank-userName IllegalArgumentException must be kept");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("userName is empty"));
        }
        verifyNoInteractions(opAuditMapper);
    }

    // ==================== 4. mapper XML shape (bare-MyBatis BoundSql pins) ====================

    private static final String STATEMENT = "com.clougence.clouddm.platform.dal.mapper.monitor.DmMonOpAuditMapper.queryByUidsJoinUrlAuth";

    /**
     * The whitespace-normalized rendering of the PRE-FIX statement with every optional predicate
     * off — the byte-identity pin proving the C13 edit is additive (uids null/empty ⇒ the exact
     * pre-fix SQL, the AuditChainColumnTest operationAuditCondition precedent).
     */
    private static final String PRE_FIX_SHAPE =
        "SELECT id , gmt_create, gmt_modified, uid, owner_uid, user_name, operate_date, source_ip, ip, context_in, context_out, "
            + "resource_type, resource_value, resource_name, security_level, audit_type, operation_uri, uuid_key, log_info, log_path, "
            + "sql_fingerprint, ticket_id, release_id, channel "
            + "FROM dm_mon_op_audit WHERE 1 = 1 AND owner_uid = ? ORDER BY operate_date DESC, id LIMIT ?";

    private static Configuration loadOpAuditMapperConfig() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mybatis/mapper/DmMonOpAuditMapper.xml";
        try (InputStream in = OpAuditUserNameQueryTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull("mapper XML missing on the test classpath: " + resource, in);
            new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration;
    }

    private static Map<String, Object> uidsQueryParams(List<String> uids) {
        Map<String, Object> params = new HashMap<>();
        params.put("ownerUid", PUID);
        params.put("uids", uids);
        params.put("securityLevel", null);
        params.put("auditType", null);
        params.put("resourceType", null);
        params.put("dateStart", null);
        params.put("dateEnd", null);
        params.put("startId", 0L);
        params.put("pageSize", 20);
        return params;
    }

    @Test
    public void boundSql_uidsNullOrEmpty_rendersPreFixShapeByteIdentical() throws Exception {
        Configuration config = loadOpAuditMapperConfig();

        String nullUids = config.getMappedStatement(STATEMENT).getBoundSql(uidsQueryParams(null)).getSql().replaceAll("\\s+", " ");
        assertEquals("uids=null must render byte-identical to the pre-fix statement", PRE_FIX_SHAPE, nullUids);

        String emptyUids = config.getMappedStatement(STATEMENT).getBoundSql(uidsQueryParams(new ArrayList<>())).getSql().replaceAll("\\s+", " ");
        assertEquals("uids=[] must render byte-identical to the pre-fix statement", PRE_FIX_SHAPE, emptyUids);
    }

    @Test
    public void boundSql_uidsPresent_rendersAdditiveUidInPredicate() throws Exception {
        Configuration config = loadOpAuditMapperConfig();

        BoundSql boundSql = config.getMappedStatement(STATEMENT).getBoundSql(uidsQueryParams(List.of("u1", "u2")));
        String sql = boundSql.getSql().replaceAll("\\s+", " ");

        assertTrue("the tenant boundary renders in every arm", sql.contains("AND owner_uid = ?"));
        assertTrue("the additive uid-set predicate: " + sql, sql.replaceAll("\\s+", "").contains("uidIN(?,?)"));
        // ownerUid + the two foreach items + pageSize — nothing else binds
        assertEquals(4, boundSql.getParameterMappings().size());
        assertEquals("ownerUid", boundSql.getParameterMappings().get(0).getProperty());
        assertTrue(boundSql.getParameterMappings().get(1).getProperty().startsWith("__frch_"));
        assertTrue(boundSql.getParameterMappings().get(2).getProperty().startsWith("__frch_"));
        assertEquals("pageSize", boundSql.getParameterMappings().get(3).getProperty());
    }

    @Test
    public void boundSql_allOptionalFilters_renderTogetherWithUidIn() throws Exception {
        Configuration config = loadOpAuditMapperConfig();
        Map<String, Object> params = uidsQueryParams(List.of("u1"));
        params.put("startId", 55L);
        params.put("dateStart", new Date(1L));
        params.put("dateEnd", new Date(2L));
        params.put("securityLevel", SecurityLevel.HIGH);
        params.put("auditType", "GHOST_EXECUTE");
        params.put("resourceType", "PURE_URL");

        BoundSql boundSql = config.getMappedStatement(STATEMENT).getBoundSql(params);
        String sql = boundSql.getSql().replaceAll("\\s+", " ");

        assertTrue(sql.contains("AND id < ?"));
        assertTrue(sql.contains("AND owner_uid = ?"));
        assertTrue(sql.replaceAll("\\s+", "").contains("uidIN(?)"));
        assertTrue(sql.contains("operate_date >= ?"));
        assertTrue(sql.contains("operate_date <= ?"));
        assertTrue(sql.contains("security_level = ?"));
        assertTrue(sql.contains("audit_type = ?"));
        assertTrue(sql.contains("resource_type = ?"));
        // startId + ownerUid + uid(1) + dateStart + dateEnd + level + auditType + resType + pageSize
        assertEquals(9, boundSql.getParameterMappings().size());
    }
}
