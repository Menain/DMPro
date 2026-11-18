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
package com.clougence.clouddm.console.web.component.bridge;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.Date;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.clougence.clouddm.console.web.component.alert.AlertContext;
import com.clougence.clouddm.console.web.component.alert.AlertPushService;
import com.clougence.clouddm.console.web.component.alert.AlertScene;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.config.RootUserConfig;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.auth.DmAuthUserMapper;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmProdReleaseStmtMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.utils.JsonUtils;

/**
 * Task 10-09 Step 2 (design §2/§3, test matrix row 1): DingBridgeOutboundService core —
 * kill-switch/baseUrl fail-safe gates (the switch fails CLOSED), payload assembly for both
 * bizType shapes, FlowResult → outbound_status write-backs (REQUIRES_NEW seam mocked at the
 * PTM), 4xx/5xx retry classification incl. the client-level toFlowResult matrix, the
 * single-shot alert cadence, claim-race skips and the appro_identity "write only when empty"
 * dual-source contract (boundary #4/#6). ALL bridge calls are mocked — zero real network (红线).
 */
public class DingBridgeOutboundServiceTest {

    private DingBridgeOutboundService service;
    private SystemDal                 systemDal;
    private DmApprovalMapper          approvalMapper;
    private DmAuthUserMapper          userMapper;
    private DingBridgeClient          client;
    private AlertPushService          alertPushService;
    private ProdReleaseDal            prodReleaseDal;
    private DmProdReleaseStmtMapper   stmtMapper;
    private PlatformTransactionManager txManager;
    private com.clougence.clouddm.console.web.service.govticket.GovSubmissionService submissions;
    private final java.util.List<Runnable> queued = new java.util.ArrayList<>();

    private static final String PUID        = "puid-001";
    private static final String UID         = "uid-owner";
    private static final long   APPROVAL_ID = 900L;
    private static final String BASE_URL    = "http://bridge:8080";

    @Before
    public void setUp() {
        // decrypt seam overridden (no CryptService in bare unit tests)
        service = new DingBridgeOutboundService() {
            @Override
            protected String decryptConfigValue(String encrypted) {
                return "decrypted-" + encrypted;
            }
        };
        systemDal = mock(SystemDal.class);
        ApprovalDal approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        AuthDal authDal = mock(AuthDal.class);
        userMapper = mock(DmAuthUserMapper.class);
        when(authDal.userMapper()).thenReturn(userMapper);
        DmAuthUserDO owner = new DmAuthUserDO();
        owner.setUid(UID);
        owner.setUsername("zhang-san");
        when(userMapper.queryByUid(UID)).thenReturn(owner);

        client = mock(DingBridgeClient.class);
        ReleasePublicLinkService releasePublicLinkService = mock(ReleasePublicLinkService.class);
        alertPushService = mock(AlertPushService.class);
        // ticketTitles source (task 11-14): release stmt rows; default stubs return empty →
        // the field stays null and the pre-existing payload cases keep their exact assertions
        prodReleaseDal = mock(ProdReleaseDal.class);
        stmtMapper = mock(DmProdReleaseStmtMapper.class);
        when(prodReleaseDal.stmtMapper()).thenReturn(stmtMapper);

        ReflectionTestUtils.setField(service, "systemDal", systemDal);
        ReflectionTestUtils.setField(service, "approvalDal", approvalDal);
        ReflectionTestUtils.setField(service, "authDal", authDal);
        ReflectionTestUtils.setField(service, "dingBridgeClient", client);
        ReflectionTestUtils.setField(service, "releasePublicLinkService", releasePublicLinkService);
        ReflectionTestUtils.setField(service, "prodReleaseDal", prodReleaseDal);
        ReflectionTestUtils.setField(service, "alertPushService", alertPushService);
        txManager = mock(PlatformTransactionManager.class);
        ReflectionTestUtils.setField(service, "txManager", txManager);

        submissions = mock(com.clougence.clouddm.console.web.service.govticket.GovSubmissionService.class);
        ReflectionTestUtils.setField(service, "submissions", submissions);
        queued.clear();
        doAnswer(invocation -> {
            String kind = invocation.getArgument(0);
            long approvalId = invocation.getArgument(1);
            String payload = invocation.getArgument(4);
            queued.add(() -> service.runQueued(approvalId, kind, payload, false, () -> true));
            return null;
        }).when(submissions).enqueue(anyString(), anyLong(), anyString(), any(), anyString(), anyString());
        when(approvalMapper.selectByIdForUpdate(APPROVAL_ID)).thenAnswer(i -> approvalMapper.queryById(APPROVAL_ID));

        // KVs: switch ON, baseUrl set, token set, timeout default
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeOutboundEnable, Boolean.class))
            .thenReturn(Boolean.TRUE);
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeBaseUrl, String.class))
            .thenReturn(BASE_URL);
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeAuthToken))
            .thenReturn("enc-token");
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeTimeoutMs, Integer.class))
            .thenReturn(null);

        // default row: External PROD_DML DIRECT ticket, claim wins
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(externalTicket());
        when(approvalMapper.claimOutboundFirstSend(APPROVAL_ID)).thenReturn(1);
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.ok("flow-001", false));
    }

    @After
    public void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ==================== constant drift pins ====================

    @Test
    public void policyConstants_driftPin() {
        assertFalse("kill switch default must fail CLOSED", DingBridgeOutboundService.DEFAULT_OUTBOUND_ENABLE);
        assertEquals(10_000, DingBridgeOutboundService.DEFAULT_TIMEOUT_MS);
        assertEquals(1_000, DingBridgeOutboundService.MIN_TIMEOUT_MS);
        assertEquals(60_000, DingBridgeOutboundService.MAX_TIMEOUT_MS);
        assertEquals(3, DingBridgeOutboundService.MAX_AUTO_RETRY);
        assertArrayEquals("backoff 1m/5m/15m (design §4)", new long[] { 60_000L, 300_000L, 900_000L },
                DingBridgeOutboundService.BACKOFF_MS);
        assertEquals(200, DingBridgeOutboundService.SUMMARY_MAX_CHARS);
        assertEquals(500, DingBridgeOutboundService.ERROR_MAX_CHARS);
        assertEquals(3_000L, DingBridgeClient.CONNECT_TIMEOUT_MS);
    }

    /** reflection drift guard (GhostServiceImplTest precedent): the code-side fail-safe defaults
     *  must mirror the RootUserConfig @UserConfigDef defaultValues, and the token must be isSecret. */
    @Test
    public void rootUserConfig_bridgeKvDefaults_mirrorTheCodeConstants() throws Exception {
        java.lang.reflect.Field enable = RootUserConfig.class.getDeclaredField("dingBridgeOutboundEnable");
        com.clougence.clouddm.console.web.component.config.UserConfigDef enableDef = enable
                .getAnnotation(com.clougence.clouddm.console.web.component.config.UserConfigDef.class);
        assertEquals("false", enableDef.defaultValue());
        assertEquals("kill switch fails CLOSED", false, DingBridgeOutboundService.DEFAULT_OUTBOUND_ENABLE);

        java.lang.reflect.Field baseUrl = RootUserConfig.class.getDeclaredField("dingBridgeBaseUrl");
        assertEquals("", baseUrl.getAnnotation(com.clougence.clouddm.console.web.component.config.UserConfigDef.class)
                .defaultValue());

        java.lang.reflect.Field timeout = RootUserConfig.class.getDeclaredField("dingBridgeTimeoutMs");
        assertEquals(String.valueOf(DingBridgeOutboundService.DEFAULT_TIMEOUT_MS),
                timeout.getAnnotation(com.clougence.clouddm.console.web.component.config.UserConfigDef.class).defaultValue());

        java.lang.reflect.Field token = RootUserConfig.class.getDeclaredField("dingBridgeAuthToken");
        com.clougence.clouddm.console.web.component.config.UserConfigDef tokenDef = token
                .getAnnotation(com.clougence.clouddm.console.web.component.config.UserConfigDef.class);
        assertTrue("the bridge token is a credential — isSecret (tencentCloudSecretKey precedent)", tokenDef.isSecret());
        assertFalse("a real secret must never echo", tokenDef.secretEcho());
    }

    // ==================== gates (switch / baseUrl / channel) ====================

    @Test
    public void switchOff_triggerSkipped_zeroClientZeroClaim() {
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeOutboundEnable, Boolean.class))
            .thenReturn(Boolean.FALSE);

        assertFalse(service.triggerCreateFlow(PUID, APPROVAL_ID));

        verify(approvalMapper, never()).claimOutboundFirstSend(anyLong());
        verifyNoInteractions(client);
    }

    @Test
    public void switchUnset_failSafeClosed_skips() {
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeOutboundEnable, Boolean.class))
            .thenReturn(null);

        assertFalse(service.triggerCreateFlow(PUID, APPROVAL_ID));
        verifyNoInteractions(client);
    }

    @Test
    public void switchReadFailure_failSafeClosed_skips() {
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeOutboundEnable, Boolean.class))
            .thenThrow(new RuntimeException("kv store down"));

        assertFalse(service.triggerCreateFlow(PUID, APPROVAL_ID));
        verifyNoInteractions(client);
    }

    @Test
    public void baseUrlBlank_triggerSkipped_statusStaysNotStarted() {
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeBaseUrl, String.class)).thenReturn("  ");

        assertFalse(service.triggerCreateFlow(PUID, APPROVAL_ID));

        verify(approvalMapper, never()).claimOutboundFirstSend(anyLong());
        verifyNoInteractions(client);
    }

    @Test
    public void nonExternalRow_triggerSkipped() {
        DmApprovalDO internal = externalTicket();
        internal.setApproType(ApprovalType.Internal);
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(internal);

        assertFalse(service.triggerCreateFlow(PUID, APPROVAL_ID));

        verify(approvalMapper, never()).claimOutboundFirstSend(anyLong());
        verifyNoInteractions(client);
    }

    @Test
    public void terminalTicket_sendSkipped_defensive() {
        DmApprovalDO canceled = externalTicket();
        canceled.setTicketStatus(ApprovalStatus.CANCELED);
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(canceled);

        triggerAndRun(); // no tx → immediate defensive branch

        verify(approvalMapper, never()).claimOutboundFirstSend(anyLong());
        verifyNoInteractions(client);
    }

    // ==================== afterCommit registration (GovReturnNotifyService template) ====================

    @Test
    public void insideTransaction_persistsIntentWithoutHttpOrAfterCommitHttpCallback() {
        TransactionSynchronizationManager.initSynchronization();
        assertTrue(service.triggerCreateFlow(PUID, APPROVAL_ID));
        verify(submissions).enqueue(eq("BRIDGE_CREATE"), eq(APPROVAL_ID), eq(PUID), any(), eq("1"), anyString());
        verifyNoInteractions(client);
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        TransactionSynchronizationManager.clearSynchronization();
        queued.forEach(Runnable::run);
        verify(client).createFlow(any(), any());
    }

    @Test
    public void withoutTransaction_persistsIntentWithoutCallingRemoteService() {
        assertTrue(service.triggerCreateFlow(PUID, APPROVAL_ID));
        verifyNoInteractions(client);
        assertEquals(1, queued.size());
        queued.forEach(Runnable::run);
        verify(client).createFlow(any(), any());
    }

    @Test
    public void freshDuplicateNeverResetsAnActiveBridgeSend() {
        var row = externalTicket(); row.setOutboundStatus("STARTING");
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(row);
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "1", false, () -> true);
        verifyNoInteractions(client);
        verify(approvalMapper, never()).markOutboundFailed(anyLong(), any(), anyInt(), any());
    }

    @Test
    public void expiredTaskReplaysInterruptedSendWithSameRound() {
        var row = externalTicket(); row.setOutboundStatus("STARTING");
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(row);
        when(approvalMapper.claimOutboundForReissue(APPROVAL_ID)).thenReturn(1);
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "1", true, () -> true);
        verify(approvalMapper).claimOutboundForReissue(APPROVAL_ID);
        verify(client).createFlow(any(), any());
    }

    @Test
    public void recoveryCanResumeAfterFailureMarkerWasPersistedBeforeCrash() {
        var row = externalTicket(); row.setOutboundStatus("FAILED");
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(row);
        when(approvalMapper.claimOutboundForReissue(APPROVAL_ID)).thenReturn(1);
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "1", true, () -> true);
        verify(client).createFlow(any(), any());
        verify(approvalMapper).claimOutboundForReissue(APPROVAL_ID);
    }

    @Test
    public void lostTaskTokenDuringHttpDiscardsBridgeResult() {
        var owned = new java.util.concurrent.atomic.AtomicBoolean(true);
        when(client.createFlow(any(), any())).thenAnswer(i -> {
            owned.set(false); return BridgeFlowResult.ok("stale-flow", false);
        });
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "1", false, owned::get);
        verify(approvalMapper, never()).markOutboundStarted(anyLong());
        verify(approvalMapper, never()).updateOutboundFlowIdIfEmpty(anyLong(), any());
    }

    @Test
    public void queuedOldRoundOrPrecheckTicket_neverClaimsOrCallsBridge() {
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "99", false, () -> true);
        DmApprovalDO pending = externalTicket();
        pending.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(pending);
        service.runQueued(APPROVAL_ID, "BRIDGE_CREATE", "1", false, () -> true);
        verifyNoInteractions(client);
        verify(approvalMapper, never()).claimOutboundFirstSend(anyLong());
    }

    private void triggerAndRun() {
        service.triggerCreateFlow(PUID, APPROVAL_ID);
        java.util.List<Runnable> ready = new java.util.ArrayList<>(queued);
        queued.clear();
        ready.forEach(Runnable::run);
    }

    // ==================== payload assembly (design §2.1) ====================

    @Test
    public void payload_ticketShape_fullContract() {
        triggerAndRun();

        ArgumentCaptor<BridgeEndpoint> epCaptor = ArgumentCaptor.forClass(BridgeEndpoint.class);
        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(epCaptor.capture(), reqCaptor.capture());

        BridgeEndpoint ep = epCaptor.getValue();
        assertEquals(BASE_URL, ep.getBaseUrl());
        assertEquals("decrypted-enc-token", ep.getAuthToken());
        assertEquals(DingBridgeOutboundService.DEFAULT_TIMEOUT_MS, ep.getTimeoutMs());

        BridgeCreateRequest req = reqCaptor.getValue();
        assertEquals("TICKET", req.getBizType());
        assertEquals("900", req.getBizId());          // ticketId as string = the bridge dedup key
        assertEquals("biz-900", req.getBizNo());      // dm_approval.biz_id display number
        assertEquals("orders 表新增列", req.getTitle());
        assertEquals(UID, req.getApplicant().getAccount());
        assertEquals("zhang-san", req.getApplicant().getName());
        assertEquals("PROD_DML", req.getContext().getApproBiz());
        assertEquals(PUID, req.getContext().getPuid());
    }

    @Test
    public void payload_releaseShape_bizIdIsReleaseId() {
        DmApprovalDO releaseApproval = externalTicket();
        releaseApproval.setApproBiz(ApprovalBiz.DM_PROD_RELEASE);
        ApprovalMO mo = new ApprovalMO();
        mo.setReleaseId(600L);
        mo.setReleaseNo("REL-20261009-0001");
        mo.setReleaseChangeDesc("发布 orders 表结构变更");
        mo.setReleaseDingtalkUserId("ding-user-001");
        mo.setReleaseDingtalkDeptId("123456");
        mo.setRiskLevel("CRITICAL");
        mo.setProjectId(1L);
        mo.setProjectName("灵启项目");
        mo.setProjectGroupName("产品线A");
        releaseApproval.setProjectGroupId(11L);
        releaseApproval.setTicketInfo(JsonUtils.toJson(mo));
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApproval);

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        BridgeCreateRequest req = reqCaptor.getValue();
        assertEquals("RELEASE", req.getBizType());
        assertEquals("600", req.getBizId());
        assertEquals("REL-20261009-0001", req.getBizNo());
        assertEquals("DM_PROD_RELEASE", req.getContext().getApproBiz());
        assertEquals("ding-user-001", req.getApplicant().getDingUserId());
        assertEquals("123456", req.getApplicant().getDingDeptId());
        assertEquals("发布 orders 表结构变更", req.getSummary());
        assertEquals("极高", req.getContext().getRiskLevel());
        assertEquals("1", req.getContext().getProjectId());
        assertEquals("灵启项目", req.getContext().getProjectName());
        assertEquals("11", req.getContext().getProjectGroupId());
        assertEquals("产品线A", req.getContext().getProjectGroupName());
    }

    @Test
    public void payload_contextCarriesApprovalRound() {
        // ADR-012 M4 (additive): the flows/create context carries the row's explicit approval
        // round so the bridge can bind (bizType,bizId)↔flowId per round and echo externalRound
        // on inbound commands. Unknown-key tolerance (§10.2) keeps old bridges unaffected.
        DmApprovalDO row = externalTicket();
        row.setApprovalRound(3); // e.g. a release row after two resubmit rounds
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(row);

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(Integer.valueOf(3), reqCaptor.getValue().getContext().getRound());
    }

    @Test
    public void payload_roundAbsentOnRow_fallsBackToFirstRound() {
        // defensive contract: a row read without the column (legacy read paths, fixtures) is by
        // definition round 1 — the context ALWAYS carries the key, the bridge never sees null.
        triggerAndRun(); // externalTicket() leaves approvalRound null

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(Integer.valueOf(1), reqCaptor.getValue().getContext().getRound());
    }

    @Test
    public void resetForNewApprovalRound_delegatesToRoundIncrementStatement() {
        // ADR-012 M3: the round-increment reset semantics live in the clearOutboundForNewRound
        // SQL — single delegation point (the ProdReleaseServiceImpl caller is untouched). The
        // SQL content itself (approval_round = approval_round + 1) is pinned in
        // ResubmitOutboundResetTest.
        service.resetForNewApprovalRound(APPROVAL_ID);

        verify(approvalMapper).clearOutboundForNewRound(APPROVAL_ID);
    }

    @Test
    public void payload_summaryTruncatedTo200() {
        DmApprovalDO row = externalTicket();
        row.setRawSql("U".repeat(500));
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(row);

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(200, reqCaptor.getValue().getSummary().length());
    }

    @Test
    public void payload_usernameLookupFailure_degradesToUid() {
        when(userMapper.queryByUid(UID)).thenThrow(new RuntimeException("auth db down"));

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(UID, reqCaptor.getValue().getApplicant().getName());
    }

    // ==================== ticketTitles (task 11-14-bridge-ticket-titles, prd R1~R5) ====================

    @Test
    public void payload_releaseShape_ticketTitlesDedupedInStmtRowOrder() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        // stmt rows: 12 first, then 11; both repeat across DBs; one legacy row carries no source
        // ticket — first-occurrence row order wins, duplicates fold, null ids are ignored (prd R2)
        when(stmtMapper.queryByReleaseId(600L)).thenReturn(List.of(
                stmtRow(12L), stmtRow(null), stmtRow(11L), stmtRow(12L), stmtRow(13L), stmtRow(11L)));
        // the batch-by-id read returns rows in arbitrary DB order — assembly must re-sequence
        when(approvalMapper.selectBatchIds(any())).thenReturn(List.of(
                titledTicket(13L, "订单索引调整"), titledTicket(11L, "商品配置批量更新"), titledTicket(12L, "库存表清理")));

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(List.of("库存表清理", "商品配置批量更新", "订单索引调整"), reqCaptor.getValue().getTicketTitles());
    }

    @Test
    public void payload_releaseShape_deletedOrBlankTitlesSkipped() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        when(stmtMapper.queryByReleaseId(600L)).thenReturn(List.of(stmtRow(11L), stmtRow(12L), stmtRow(13L)));
        // ticket 12 deleted (absent from the batch result), ticket 13 blank-titled — both skipped (prd R2)
        when(approvalMapper.selectBatchIds(any())).thenReturn(List.of(
                titledTicket(11L, "商品配置批量更新"), titledTicket(13L, "   ")));

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertEquals(List.of("商品配置批量更新"), reqCaptor.getValue().getTicketTitles());
    }

    @Test
    public void payload_releaseShape_allTitlesUnresolvable_fieldStaysNull() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        when(stmtMapper.queryByReleaseId(600L)).thenReturn(List.of(stmtRow(11L), stmtRow(12L)));
        when(approvalMapper.selectBatchIds(any())).thenReturn(List.of()); // every source ticket deleted

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertNull("全空 → 字段保持 null,不发空数组 (prd R2)", reqCaptor.getValue().getTicketTitles());
    }

    @Test
    public void payload_releaseShape_over100Titles_truncatedWithAggregateTail() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        List<DmProdReleaseStmtDO> stmts = new java.util.ArrayList<>();
        List<DmApprovalDO> tickets = new java.util.ArrayList<>();
        for (long i = 1; i <= 150; i++) {
            stmts.add(stmtRow(i));
            tickets.add(titledTicket(i, "工单-" + i));
        }
        when(stmtMapper.queryByReleaseId(600L)).thenReturn(stmts);
        when(approvalMapper.selectBatchIds(any())).thenReturn(tickets);

        triggerAndRun();

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        List<String> titles = reqCaptor.getValue().getTicketTitles();
        assertEquals("cap = first 99 + aggregate tail (prd R3)", 100, titles.size());
        assertEquals("工单-1", titles.get(0));
        assertEquals("工单-99", titles.get(98));
        assertEquals("等共 150 个工单", titles.get(99)); // N = 去重后总数
    }

    @Test
    public void payload_ticketShape_ticketTitlesNull_zeroReleaseStmtReads() {
        triggerAndRun(); // default fixture = PROD_DML TICKET flow

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertNull("TICKET 流永不携带 ticketTitles (prd R1/R5)", reqCaptor.getValue().getTicketTitles());
        verify(stmtMapper, never()).queryByReleaseId(anyLong()); // TICKET 流对 release 表零触碰
    }

    @Test
    public void payload_releaseShape_stmtQueryFailure_createStillSendsFieldNull() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        when(stmtMapper.queryByReleaseId(600L)).thenThrow(new RuntimeException("release db down"));

        triggerAndRun(); // must not throw (prd R4)

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());   // create 照发
        assertNull(reqCaptor.getValue().getTicketTitles());      // 字段退化 null
        verify(approvalMapper).markOutboundStarted(APPROVAL_ID); // 主链路完好
    }

    @Test
    public void payload_releaseShape_titleBatchQueryFailure_createStillSendsFieldNull() {
        when(approvalMapper.queryById(APPROVAL_ID)).thenReturn(releaseApprovalRow());
        when(stmtMapper.queryByReleaseId(600L)).thenReturn(List.of(stmtRow(11L)));
        when(approvalMapper.selectBatchIds(any())).thenThrow(new RuntimeException("approval db down"));

        triggerAndRun(); // must not throw (prd R4 — both query legs degrade identically)

        ArgumentCaptor<BridgeCreateRequest> reqCaptor = ArgumentCaptor.forClass(BridgeCreateRequest.class);
        verify(client).createFlow(any(), reqCaptor.capture());
        assertNull(reqCaptor.getValue().getTicketTitles());
        verify(approvalMapper).markOutboundStarted(APPROVAL_ID);
    }

    @Test
    public void timeoutKv_clampedIntoWhitelistRange() {
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeTimeoutMs, Integer.class)).thenReturn(999_999);
        triggerAndRun();
        ArgumentCaptor<BridgeEndpoint> c1 = ArgumentCaptor.forClass(BridgeEndpoint.class);
        verify(client).createFlow(c1.capture(), any());
        assertEquals(60_000L, c1.getValue().getTimeoutMs());

        reset(client);
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.ok("f", false));
        when(systemDal.fetchSystemConf(RootUserConfig.Fields.dingBridgeTimeoutMs, Integer.class)).thenReturn(1);
        triggerAndRun();
        ArgumentCaptor<BridgeEndpoint> c2 = ArgumentCaptor.forClass(BridgeEndpoint.class);
        verify(client).createFlow(c2.capture(), any());
        assertEquals(1_000L, c2.getValue().getTimeoutMs());
    }

    // ==================== success write-back (boundary #4/#6) ====================

    @Test
    public void success_marksStarted_andBackfillsFlowIdWhenEmpty() {
        when(approvalMapper.updateOutboundFlowIdIfEmpty(APPROVAL_ID, "flow-001")).thenReturn(1);

        triggerAndRun();

        verify(approvalMapper).markOutboundStarted(APPROVAL_ID);
        verify(approvalMapper).updateOutboundFlowIdIfEmpty(APPROVAL_ID, "flow-001");
        verify(approvalMapper, never()).markOutboundFailed(anyLong(), any(), anyInt(), any());
        verifyNoInteractions(alertPushService);
    }

    @Test
    public void success_edge6_identityAlreadySetByInbound_backfillSkippedStartedStands() {
        // the inbound command won the race — the "only when empty" guard rejects the backfill
        when(approvalMapper.updateOutboundFlowIdIfEmpty(APPROVAL_ID, "flow-001")).thenReturn(0);

        triggerAndRun();

        verify(approvalMapper).markOutboundStarted(APPROVAL_ID); // STARTED lands regardless
        verify(approvalMapper).updateOutboundFlowIdIfEmpty(APPROVAL_ID, "flow-001");
    }

    @Test
    public void success_blankFlowId_noIdentityWrite() {
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.ok(null, false));

        triggerAndRun();

        verify(approvalMapper).markOutboundStarted(APPROVAL_ID);
        verify(approvalMapper, never()).updateOutboundFlowIdIfEmpty(anyLong(), any());
    }

    // ==================== failure classification + single-shot alert ====================

    @Test
    public void firstFailure5xx_writesFailed_retry0_next1m_alertOnceNotFinal() {
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.failure("HTTP 503: bridge down", true));
        long before = System.currentTimeMillis();

        triggerAndRun();

        ArgumentCaptor<Date> nextCaptor = ArgumentCaptor.forClass(Date.class);
        verify(approvalMapper).markOutboundFailed(eq(APPROVAL_ID), eq("HTTP 503: bridge down"), eq(0), nextCaptor.capture());
        assertNotNull(nextCaptor.getValue());
        long delta = nextCaptor.getValue().getTime() - before;
        assertTrue("next retry ≈ now+1m, was +" + delta + "ms", delta >= 59_000 && delta <= 61_000);

        ArgumentCaptor<AlertContext> ctxCaptor = ArgumentCaptor.forClass(AlertContext.class);
        verify(alertPushService, times(1)).pushAlert(eq(PUID), eq(AlertScene.DING_BRIDGE_OUTBOUND_FAILED), ctxCaptor.capture());
        AlertContext ctx = ctxCaptor.getValue();
        assertEquals(AlertContext.BRIDGE_OP_CREATE, ctx.getBridgeOp());
        assertEquals("TICKET", ctx.getBridgeBizType());
        assertEquals("biz-900", ctx.getBridgeBizNo());
        assertFalse("first failure schedules auto retry — not the final copy", ctx.isBridgeFinal());
        assertEquals(APPROVAL_ID, ctx.getTicketId());
    }

    @Test
    public void firstFailure4xx_nonRetryable_nextNull_alertOnceFinal() {
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.failure("HTTP 400: bad contract", false));

        triggerAndRun();

        verify(approvalMapper).markOutboundFailed(eq(APPROVAL_ID), eq("HTTP 400: bad contract"), eq(0), isNull());
        ArgumentCaptor<AlertContext> ctxCaptor = ArgumentCaptor.forClass(AlertContext.class);
        verify(alertPushService, times(1)).pushAlert(eq(PUID), eq(AlertScene.DING_BRIDGE_OUTBOUND_FAILED), ctxCaptor.capture());
        assertTrue("non-retryable = final copy", ctxCaptor.getValue().isBridgeFinal());
    }

    @Test
    public void errorText_truncatedTo500() {
        when(client.createFlow(any(), any())).thenReturn(BridgeFlowResult.failure("E".repeat(900), true));

        triggerAndRun();

        ArgumentCaptor<String> errCaptor = ArgumentCaptor.forClass(String.class);
        verify(approvalMapper).markOutboundFailed(eq(APPROVAL_ID), errCaptor.capture(), eq(0), any());
        assertEquals(500, errCaptor.getValue().length());
    }

    @Test
    public void claimLost_noClientCall_idempotentSkip() {
        when(approvalMapper.claimOutboundFirstSend(APPROVAL_ID)).thenReturn(0);

        triggerAndRun();

        verifyNoInteractions(client);
        verify(approvalMapper, never()).markOutboundStarted(anyLong());
        verify(approvalMapper, never()).markOutboundFailed(anyLong(), any(), anyInt(), any());
    }

    @Test
    public void writeBackCrash_neverThrowsToCaller() {
        when(approvalMapper.markOutboundStarted(APPROVAL_ID)).thenThrow(new RuntimeException("db down"));

        triggerAndRun(); // must not throw (afterCommit context discipline)

        verifyNoInteractions(alertPushService); // the crash-path best-effort write also failed silently
    }

    // ==================== client classification matrix (toFlowResult, zero network) ====================

    @Test
    public void toFlowResult_matrix() {
        BridgeFlowResult ok = DingBridgeClient.toFlowResult(200, "{\"flowId\":\"f-1\",\"duplicated\":true}", false);
        assertTrue(ok.isOk());
        assertEquals("f-1", ok.getFlowId());
        assertTrue(ok.isDuplicated());

        BridgeFlowResult malformed = DingBridgeClient.toFlowResult(200, "not-json{{", false);
        assertFalse(malformed.isOk());
        assertFalse("2xx with unparsable body = contract error, NOT retryable", malformed.isRetryable());

        BridgeFlowResult badRequest = DingBridgeClient.toFlowResult(400, "{\"msg\":\"bad\"}", false);
        assertFalse(badRequest.isOk());
        assertFalse("4xx = contract error, NOT retryable", badRequest.isRetryable());
        assertTrue(badRequest.getError().contains("400"));

        BridgeFlowResult serverError = DingBridgeClient.toFlowResult(503, "unavailable", false);
        assertFalse(serverError.isOk());
        assertTrue("5xx = retryable", serverError.isRetryable());

        BridgeFlowResult cancelNotFound = DingBridgeClient.toFlowResult(404, "", true);
        assertTrue("cancel 404 = idempotent success (design §2.2)", cancelNotFound.isOk());

        BridgeFlowResult createNotFound = DingBridgeClient.toFlowResult(404, "", false);
        assertFalse("create 404 = contract error", createNotFound.isOk());
        assertFalse(createNotFound.isRetryable());
    }

    @Test
    public void joinUrl_trailingSlashTolerant() {
        assertEquals("http://h:1/flows/create", DingBridgeClient.joinUrl("http://h:1", "/flows/create"));
        assertEquals("http://h:1/flows/create", DingBridgeClient.joinUrl("http://h:1/", "/flows/create"));
    }

    // ==================== helpers ====================

    private DmApprovalDO externalTicket() {
        DmApprovalDO row = new DmApprovalDO();
        row.setId(APPROVAL_ID);
        row.setBizId("biz-900");
        row.setOwnerUid(UID);
        row.setPrimaryUid(PUID);
        row.setApproType(ApprovalType.External);
        row.setApproBiz(ApprovalBiz.DM_CHANGE);
        row.setTicketStatus(ApprovalStatus.WAIT_APPROVAL);
        row.setTicketTitle("orders 表新增列");
        row.setRawSql("ALTER TABLE orders ADD COLUMN note TEXT;");
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType("PROD_DML");
        mo.setApprovalMode("DIRECT");
        row.setTicketInfo(JsonUtils.toJson(mo));
        return row;
    }

    /** External DM_PROD_RELEASE row whose ticketInfo links release 600 (ticketTitles fixture). */
    private DmApprovalDO releaseApprovalRow() {
        DmApprovalDO row = externalTicket();
        row.setApproBiz(ApprovalBiz.DM_PROD_RELEASE);
        ApprovalMO mo = new ApprovalMO();
        mo.setReleaseId(600L);
        mo.setReleaseNo("REL-20261009-0001");
        mo.setReleaseChangeDesc("发布 orders 表结构变更");
        row.setTicketInfo(JsonUtils.toJson(mo));
        return row;
    }

    /** release stmt row carrying only the source-ticket link (null = legacy row without one). */
    private static DmProdReleaseStmtDO stmtRow(Long sourceTicketId) {
        DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
        stmt.setSourceTicketId(sourceTicketId);
        return stmt;
    }

    /** dm_approval row standing in for a source ticket (only id + title matter). */
    private static DmApprovalDO titledTicket(long id, String title) {
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setId(id);
        ticket.setTicketTitle(title);
        return ticket;
    }
}
