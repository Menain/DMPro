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
package com.clougence.clouddm.console.web.component.approval.handler;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.approval.ApprovalService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalAnalysisStateMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.approval.model.DmlExplainResultMO;
import com.clougence.clouddm.console.web.component.approval.model.PreInitContext;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.governance.ImpactScope;
import com.clougence.clouddm.console.web.component.governance.RiskAssessmentService;
import com.clougence.clouddm.console.web.component.governance.RiskAssessor;
import com.clougence.clouddm.console.web.component.governance.RiskLevelConfig;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalProcessActivityMapper;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalProcessMapper;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalProcessActivityDO;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalProcessDO;
import com.clougence.clouddm.platform.dal.model.approval.SqlContentType;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.utils.JsonUtils;

/**
 * Task 10-11 M1 (design §3/§7): the PRE_INIT expected-affected-rows aggregation stops
 * masquerading "unknown" as 0. PG DML estimates are null (the EXPLAIN SPI deliberately excludes
 * DML) — an all-null estimate set must persist NULL (the column is nullable), never a fake 0;
 * partial nulls sum the non-null part (the v2 submit-writeback aggregation semantics,
 * GovTicketV2ServiceImpl). Rating behavior is pinned UNCHANGED: the null-rows re-assessment
 * delegates to the real pure-function assessor and must land on the same level as before
 * (levelByRows(null) == levelByRows(0) == LOW — plan-b ruling, no upgrade-on-unknown).
 * <p>
 * JUnit4 + Mockito mocks + ReflectionTestUtils — no Spring context. The doHandle path runs with
 * no EXPLAIN plugin registered (PluginManager empty in unit tests → explainSpi null → empty
 * results), which is exactly the "every estimate unknown" shape.
 */
public class DmlExplainPreInitHandlerTest {

    private static final long TICKET_ID  = 77L;
    private static final long PROCESS_ID = 10L;

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private DmlExplainPreInitHandler        handler;
    private ApprovalService                 approvalService;
    private ApprovalDal                     approvalDal;
    private DmApprovalMapper                approvalMapper;
    private DmApprovalProcessMapper         processMapper;
    private DmApprovalProcessActivityMapper activityMapper;
    private RiskAssessmentService           riskAssessmentService;

    @Before
    public void setUp() {
        // GlobalConfUtils.getTempDataHome() honors app.data — keep the request-cache file inside the rule
        System.setProperty("app.data", tempFolder.getRoot().getAbsolutePath());

        handler = new DmlExplainPreInitHandler();
        approvalService = mock(ApprovalService.class);
        approvalDal = mock(ApprovalDal.class);
        approvalMapper = mock(DmApprovalMapper.class);
        processMapper = mock(DmApprovalProcessMapper.class);
        activityMapper = mock(DmApprovalProcessActivityMapper.class);
        riskAssessmentService = mock(RiskAssessmentService.class);
        when(approvalDal.approvalMapper()).thenReturn(approvalMapper);
        when(approvalDal.processMapper()).thenReturn(processMapper);
        when(approvalDal.activityMapper()).thenReturn(activityMapper);

        // PreInitContext.startPhase lease chain
        DmApprovalProcessDO processDO = new DmApprovalProcessDO();
        processDO.setId(PROCESS_ID);
        when(processMapper.queryByStage(anyLong(), any())).thenReturn(processDO);
        when(activityMapper.queryByProcessIdAndActivityId(eq(PROCESS_ID), anyString())).thenReturn(new DmApprovalProcessActivityDO());
        when(activityMapper.updatePreInitContext(eq(PROCESS_ID), anyString(), anyString(), anyString())).thenReturn(1);

        ReflectionTestUtils.setField(handler, "approvalService", approvalService);
        ReflectionTestUtils.setField(handler, "riskAssessmentService", riskAssessmentService);
    }

    @After
    public void tearDown() {
        System.clearProperty("app.data");
    }

    // ==================== aggregation semantics (sumEstimatedAffectedRows) ====================

    @Test
    public void allNullEstimates_aggregateToNull_notZero() {
        // ① PG shape: every per-statement estimate unknown → null, NEVER a fake 0
        assertNull(DmlExplainPreInitHandler.sumEstimatedAffectedRows(List.of(result(null), result(null))));
    }

    @Test
    public void emptyResults_aggregateToNull() {
        // no DML / no explain result at all → null (previously 0)
        assertNull(DmlExplainPreInitHandler.sumEstimatedAffectedRows(List.of()));
    }

    @Test
    public void partialNulls_sumNonNullPart() {
        // ② mixed shape (e.g. literal INSERT estimable + UPDATE unknown) → sum of the non-null part
        Long sum = DmlExplainPreInitHandler.sumEstimatedAffectedRows(List.of(result(null), result(120L), result(null), result(30L)));
        assertEquals(Long.valueOf(150L), sum);
    }

    @Test
    public void allPresent_includingTrueZero_isExact() {
        // ③ a true zero-row estimate is a real value and stays distinguishable from unknown
        assertEquals(Long.valueOf(7L),
            DmlExplainPreInitHandler.sumEstimatedAffectedRows(List.of(result(0L), result(7L))));
        assertEquals(Long.valueOf(0L),
            DmlExplainPreInitHandler.sumEstimatedAffectedRows(List.of(result(0L))));
    }

    // ==================== doHandle write + risk re-assessment ====================

    @Test
    public void doHandle_unknownEstimates_persistsNullRows_andLevelNotUpgraded() throws Exception {
        // the re-assessment delegates to the REAL pure-function assessor with default config —
        // pins that null rows land on the same level as the pre-M1 zero (no upgrade-on-unknown)
        when(riskAssessmentService.assess(any(), anyLong(), anyList(), any(), any(), any(), any(), anyList()))
            .thenAnswer(inv -> RiskAssessor.assess(inv.getArgument(2), inv.getArgument(3), inv.getArgument(4),
                new RiskLevelConfig(), inv.getArgument(5), inv.getArgument(6), inv.getArgument(7)));

        DmApprovalDO approval = new DmApprovalDO();
        approval.setId(TICKET_ID);
        approval.setPrimaryUid("puid-001");
        approval.setEnvName("dev");
        approval.setLevels(List.of("5"));

        ApprovalMO mo = new ApprovalMO();
        mo.setRiskLevel("MEDIUM");
        ImpactScope stored = new ImpactScope();
        stored.addStmtType("UPDATE");
        stored.addTable("db.t1");
        stored.setRowsEstimated(false);
        mo.setImpactScope(JsonUtils.toJson(stored));
        mo.setImpactScopeText("stale text");
        approval.setTicketInfo(JsonUtils.toJson(mo));
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(approval);

        handler.doHandle(newContext(approval));

        // ① the DB write is NULL — not 0
        verify(approvalMapper).updateExpectedAffectedRows(eq(TICKET_ID), isNull());

        // ④ the re-assessment received null rows (unknown), never a fake 0
        ArgumentCaptor<Long> rowsCaptor = ArgumentCaptor.forClass(Long.class);
        verify(riskAssessmentService).assess(any(), anyLong(), anyList(), any(), rowsCaptor.capture(), any(), any(), anyList());
        assertNull(rowsCaptor.getValue());

        // rating behavior unchanged: UPDATE + null rows → LOW (same as the pre-M1 zero input),
        // and the written-back scope marks the row dimension as unknown (rowsEstimated=false)
        ArgumentCaptor<DmApprovalDO> updateCaptor = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).updateById(updateCaptor.capture());
        ApprovalMO written = JsonUtils.toObj(updateCaptor.getValue().getTicketInfo(), ApprovalMO.class);
        assertEquals("LOW", written.getRiskLevel());
        ImpactScope writtenScope = JsonUtils.toObj(written.getImpactScope(), ImpactScope.class);
        assertEquals(Boolean.FALSE, writtenScope.getRowsEstimated());
        assertNull(writtenScope.getEstimatedRows());
    }

    // ==================== C12 D-07: the write-back consumes THIS ROUND's real signals ====================
    // (task 10-25-risk-recovery-signal-integrity, design D2 — the split pass collects every
    // statement's real type set; the stored-scope rebuild is the fallback ONLY, and its stmtCount
    // is restored independently — never derived from the deduplicated display list, C3: a missing
    // signal stays unknown, never a fake 0.)

    @Test
    public void writeBack_attachmentDropTable_consumesThisRoundTypes_finalLevelLifted() {
        stubRealAssessor();
        // ATTACHMENT creation shape: zero structural signals, the creation-time fake stmtCount=0
        DmApprovalDO approval = attachmentTicket(creationFakeZeroScope());
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(approval);

        List<Set<SplitQueryType>> actualThisRound = List.of(EnumSet.of(SplitQueryType.DROP_TABLE));
        ReflectionTestUtils.invokeMethod(handler, "writeBackFinalRiskLevel",
            newContext(approval), null, actualThisRound);

        ApprovalMO written = captureWrittenMO();
        // pre-C12 the empty stored summary re-assessed to LOW; the real this-round DROP_TABLE
        // type lifts the final level (the type dimension reaches its honest CRITICAL arm)
        assertEquals("CRITICAL", written.getRiskLevel());
        ImpactScope writtenScope = JsonUtils.toObj(written.getImpactScope(), ImpactScope.class);
        // the type signal comes from THIS round (the stored scope had none), count is real
        assertEquals(List.of("DROP_TABLE"), writtenScope.getStmtTypes());
        assertEquals(Integer.valueOf(1), writtenScope.getStmtCount());
    }

    @Test
    public void writeBack_sameTypeThreeStatements_stmtCountRealNotDeduped() {
        stubRealAssessor();
        DmApprovalDO approval = attachmentTicket(creationFakeZeroScope());
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(approval);

        List<Set<SplitQueryType>> actualThisRound = List.of(
            EnumSet.of(SplitQueryType.UPDATE), EnumSet.of(SplitQueryType.UPDATE), EnumSet.of(SplitQueryType.UPDATE));
        ReflectionTestUtils.invokeMethod(handler, "writeBackFinalRiskLevel",
            newContext(approval), null, actualThisRound);

        ImpactScope writtenScope = JsonUtils.toObj(captureWrittenMO().getImpactScope(), ImpactScope.class);
        // the true statement count — NEVER the deduplicated stmtTypes list length
        assertEquals(Integer.valueOf(3), writtenScope.getStmtCount());
        // the display list keeps its dedup semantics (unchanged contract)
        assertEquals(List.of("UPDATE"), writtenScope.getStmtTypes());
    }

    @Test
    public void writeBack_signalsUnavailable_attachment_stmtCountUnknownNeverFakeZero() {
        stubRealAssessor();
        DmApprovalDO approval = attachmentTicket(creationFakeZeroScope());
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(approval);

        // the split pass never ran (no EXPLAIN SPI for the dialect) → empty this-round signals
        ReflectionTestUtils.invokeMethod(handler, "writeBackFinalRiskLevel",
            newContext(approval), null, new ArrayList<Set<SplitQueryType>>());

        ApprovalMO written = captureWrittenMO();
        assertEquals("LOW", written.getRiskLevel()); // the legacy fallback level behavior
        ImpactScope writtenScope = JsonUtils.toObj(written.getImpactScope(), ImpactScope.class);
        // C3: an ATTACHMENT had NO creation-time analysis — the count is structurally unknown;
        // neither the creation fake 0 nor the assess-derived 0 may land on the carrier
        assertNull(writtenScope.getStmtCount());
    }

    @Test
    public void writeBack_signalsUnavailable_inline_keepsCreationTimeRealCount() {
        stubRealAssessor();
        // INLINE creation shape: real types analyzed at creation (deduplicated display list of
        // ONE distinct type) + the REAL creation-time count of 5 same-type statements
        ImpactScope stored = new ImpactScope();
        stored.addStmtType("UPDATE");
        stored.setStmtCount(5);
        stored.addTable("db.t1");
        stored.setRowsEstimated(false);
        DmApprovalDO approval = new DmApprovalDO();
        approval.setId(TICKET_ID);
        approval.setPrimaryUid("puid-001");
        approval.setEnvName("dev");
        approval.setLevels(List.of("5"));
        approval.setContentType(SqlContentType.INLINE);
        ApprovalMO mo = new ApprovalMO();
        mo.setRiskLevel("MEDIUM");
        mo.setImpactScope(JsonUtils.toJson(stored));
        approval.setTicketInfo(JsonUtils.toJson(mo));
        when(approvalMapper.queryById(TICKET_ID)).thenReturn(approval);

        ReflectionTestUtils.invokeMethod(handler, "writeBackFinalRiskLevel",
            newContext(approval), null, new ArrayList<Set<SplitQueryType>>());

        ApprovalMO written = captureWrittenMO();
        assertEquals("LOW", written.getRiskLevel()); // legacy fallback level behavior unchanged
        ImpactScope writtenScope = JsonUtils.toObj(written.getImpactScope(), ImpactScope.class);
        // pre-C12 the rebuild collapsed the count to the deduplicated list length (1); the
        // creation-time real count is restored independently instead
        assertEquals(Integer.valueOf(5), writtenScope.getStmtCount());
        assertEquals(List.of("db.t1"), writtenScope.getTables());
    }

    @Test
    public void splitPass_collectsEveryStatementType_dmlGateFiltersExplainCandidatesOnly() {
        // the collection seam: EVERY split statement contributes its real type set (a non-DML
        // DROP TABLE is the D-07 headline case); the isDml gate filters EXPLAIN candidates only
        DmApprovalDO approval = new DmApprovalDO();
        approval.setId(TICKET_ID);
        PreInitContext context = newContext(approval);
        List<Set<SplitQueryType>> collector = new ArrayList<>();
        DmlExplainPreInitHandlerState state = DmlExplainPreInitHandlerState.builder()
            .context(context)
            .statistics(new DmlExplainStatistics())
            .maxStatements(0) // every DML candidate skips by count → no async explain submit
            .maxStatementBytes(1024L * 1024)
            .stmtTypeCollector(collector)
            .build();
        SplitScript drop = new SplitScript(EnumSet.of(SplitQueryType.DROP_TABLE), "DROP TABLE t", null);
        SplitScript update = new SplitScript(EnumSet.of(SplitQueryType.UPDATE), "UPDATE t SET a=1 WHERE id=1", null);
        update.setIndex(1);

        ReflectionTestUtils.invokeMethod(handler, "buildRequest4Script", state, drop);
        ReflectionTestUtils.invokeMethod(handler, "buildRequest4Script", state, update);

        assertEquals(2, collector.size());
        assertTrue(collector.get(0).contains(SplitQueryType.DROP_TABLE)); // non-DML collected too
        assertTrue(collector.get(1).contains(SplitQueryType.UPDATE));
        assertEquals(1, state.getStatistics().getDmlCount());
        assertEquals(1, state.getStatistics().getSkippedByCount());
    }

    private void stubRealAssessor() {
        when(riskAssessmentService.assess(any(), anyLong(), anyList(), any(), any(), any(), any(), anyList()))
            .thenAnswer(inv -> RiskAssessor.assess(inv.getArgument(2), inv.getArgument(3), inv.getArgument(4),
                new RiskLevelConfig(), inv.getArgument(5), inv.getArgument(6), inv.getArgument(7)));
    }

    private ApprovalMO captureWrittenMO() {
        ArgumentCaptor<DmApprovalDO> updateCaptor = ArgumentCaptor.forClass(DmApprovalDO.class);
        verify(approvalMapper).updateById(updateCaptor.capture());
        return JsonUtils.toObj(updateCaptor.getValue().getTicketInfo(), ApprovalMO.class);
    }

    private static DmApprovalDO attachmentTicket(ImpactScope creationScope) {
        DmApprovalDO approval = new DmApprovalDO();
        approval.setId(TICKET_ID);
        approval.setPrimaryUid("puid-001");
        approval.setEnvName("dev");
        approval.setLevels(List.of("5"));
        approval.setContentType(SqlContentType.ATTACHMENT);
        ApprovalMO mo = new ApprovalMO();
        mo.setRiskLevel("LOW");
        mo.setImpactScope(JsonUtils.toJson(creationScope));
        approval.setTicketInfo(JsonUtils.toJson(mo));
        return approval;
    }

    /** the v1 ATTACHMENT creation shape: no analysis ran → the fake stmtCount=0 empty scope. */
    private static ImpactScope creationFakeZeroScope() {
        ImpactScope scope = new ImpactScope();
        scope.setStmtCount(0);
        scope.setDdlCount(0);
        scope.setDmlCount(0);
        scope.setRowsEstimated(false);
        return scope;
    }

    // ==================== fixtures ====================

    private PreInitContext newContext(DmApprovalDO approval) {
        // no DataSourceType → PluginManager.findDsPlugin(null) → no EXPLAIN SPI → empty results
        DataSourceConfig dsConfig = new DataSourceConfig();
        DsLevels dsLevels = new DsLevels("5", new DmDsDO(), List.of("5"), List.of("db"),
            new ArrayList<>(), new HashMap<>());
        return new PreInitContext(approval, dsConfig, dsLevels, ApprovalAnalysisStateMO.TYPE_DML_EXPLAIN, approvalDal);
    }

    private static DmlExplainResultMO result(Long estimatedAffectedRows) {
        DmlExplainResultMO mo = new DmlExplainResultMO();
        mo.setEstimatedAffectedRows(estimatedAffectedRows);
        return mo;
    }
}
