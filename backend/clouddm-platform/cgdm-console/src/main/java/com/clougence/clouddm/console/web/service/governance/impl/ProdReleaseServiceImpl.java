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
package com.clougence.clouddm.console.web.service.governance.impl;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.console.autoexec.ErrorStrategy;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForBiz;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.governance.GhostRouteMarks;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.component.governance.PrecheckConclusion;
import com.clougence.clouddm.console.web.component.governance.ProdReleaseStateMachine;
import com.clougence.clouddm.console.web.component.governance.ReleasePlanHashUtils;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaDiffService;
import com.clougence.clouddm.console.web.component.governance.ReleaseSchemaPrecheckService;
import com.clougence.clouddm.console.web.component.governance.TicketSegment;
import com.clougence.clouddm.console.web.component.governance.GovReturnNotifyService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseResubmitFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnStmtFO;
import com.clougence.clouddm.console.web.model.fo.ticket.DmAddTicketFO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseListVO;
import com.clougence.clouddm.console.web.model.vo.ticket.DmTicketResultVO;
import com.clougence.clouddm.console.web.service.approval.ApprovalControlService;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;
import com.clougence.clouddm.console.web.util.DsResPathObj;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.DbChangeEventDal;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.ProdReleaseDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.approval.SqlContentType;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.dbchange.DmDbChangeEventDO;
import com.clougence.clouddm.platform.dal.model.dbchange.GovEventType;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketStmtSchemaDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSchemaDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtSegmentDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ProdReleaseStatus;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.format.DateFormatType;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ProdReleaseServiceImpl implements ProdReleaseService {

    private static final String EXEC_STATUS_PENDING  = "PENDING";
    private static final String EXEC_STATUS_EXECUTING = "EXECUTING";
    private static final String EXEC_STATUS_SUCCESS  = "SUCCESS";
    private static final String EXEC_STATUS_FAILED  = "FAILED";
    private static final String TICKET_TYPE_PRE_DDL  = "PRE_DDL";
    private static final String TICKET_TYPE_PROD_DML = "PROD_DML";
    private static final String APPROVAL_MODE_VIA_RELEASE = "VIA_RELEASE";
    private static final String STATUS_ENABLED       = "ENABLED";
    private static final String SYSTEM_OPERATOR      = "SYSTEM";

    @Resource
    private ProdReleaseDal          prodReleaseDal;
    @Resource
    private DbChangeEventDal      dbChangeEventDal;
    @Resource
    private TicketDbStmtDal        ticketDbStmtDal;
    @Resource
    private ApprovalDal            approvalDal;
    @Resource
    private DataSourceDal          dsDal;
    @Resource
    private DbPairDal              dbPairDal;
    @Resource
    private ApprovalControlService  approvalControlService;
    @Resource
    private ProdReleaseStateMachine releaseStateMachine;
    @Resource
    private DmAuthServiceForBiz     dmAuthServiceForBiz;
    @Resource
    private AutoExecService         autoExecService;
    @Resource
    private ApprovalStateService    approvalStateService;
    // @Lazy: ApprovalFlowService sits in the approval component layer; defensive proxy
    //   to avoid any cycle through the governance/approval component layer.
    @org.springframework.context.annotation.Lazy
    @Resource
    private ApprovalFlowService     approvalFlowService;
    @Resource
    private ReleaseSchemaPrecheckService releaseSchemaPrecheckService;
    @Resource
    private ReleaseSchemaDiffService releaseSchemaDiffService;
    // ADR-011: governed override consumption at the schema gates (single-use CAS)
    @Resource
    private com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService schemaGateOverrideService;
    // @Lazy: GovReturnNotifyService injects ImSenderService; defensive proxy to avoid
    //   any cycle through the governance/approval component layer.
    @org.springframework.context.annotation.Lazy
    @Resource
    private GovReturnNotifyService govReturnNotifyService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.RiskAssessmentService riskAssessmentService;
    // @Lazy: ADR-013 M2 release-chain segment orchestrator (retry segment reset) — the orchestrator
    //   lazy-reaches AutoExecService back; safe-side proxy injection (governance component iron rule).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.ReleaseSegmentService releaseSegmentService;
    // @Lazy: DingTalk bridge outbound (task 10-09) — the bridge service lazy-reaches the alert/
    //   approval layers back; safe-side proxy injection (governance component iron rule).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService dingBridgeOutboundService;

    // ==================== create (merge transaction) ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public long createRelease(String puid, String uid, ProdReleaseCreateFO fo) {
        // Console entry (GovReleaseController /govrelease/create): skipOutbound is NEVER exposed
        // here — behavior bit-identical to pre-M4b (outbound hook always fires; task 10-09 M4b).
        return createRelease(puid, uid, fo, false);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public long createRelease(String puid, String uid, ProdReleaseCreateFO fo, boolean skipOutbound) {
        List<Long> ticketIds = fo.getTicketIds();
        if (ticketIds == null || ticketIds.isEmpty()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_NO_TICKETS.name()));
        }

        // Step 1: Validate each ticket's four conditions + tenant check, collect source stmts
        List<SourceStmtEntry> sourceEntries = collectSourceEntries(puid, ticketIds);

        // Step 2: Sort by source ticket gmt_create, then by stmt id (original order within ticket)
        sourceEntries.sort((a, b) -> {
            int cmp = a.ticketGmtCreate.compareTo(b.ticketGmtCreate);
            if (cmp != 0) return cmp;
            return a.stmt.getId().compareTo(b.stmt.getId());
        });

        // Step 3: Assign seq per (prodDsId, prodDbName) group
        Map<String, Integer> seqCounter = new HashMap<>();
        List<StmtBuildEntry> buildEntries = new ArrayList<>();
        for (SourceStmtEntry se : sourceEntries) {
            String key = se.pair.getProdDsId() + "|" + se.pair.getProdDbName();
            int seq = seqCounter.getOrDefault(key, 0) + 1;
            seqCounter.put(key, seq);

            String sqlContent = se.stmt.getSqlContent();
            String hash = GovSqlHashUtils.hash(sqlContent);
            String executionKey = GovSqlHashUtils.hash(se.stmt.getId() + "|" + se.pair.getProdDsId() + "|" + se.pair.getProdDbName());

            buildEntries.add(new StmtBuildEntry(se, seq, hash, executionKey));
        }

        // Step 4: Generate release_no
        String releaseNo = generateReleaseNo();

        // Step 5: Build gate_result snapshot (records the merge validation)
        Map<String, Object> gateResult = new LinkedHashMap<>();
        gateResult.put("validatedAt", new Date().toString());
        gateResult.put("sourceTicketCount", ticketIds.size());
        gateResult.put("stmtCount", buildEntries.size());
        List<Map<String, Object>> stmtSnapshots = new ArrayList<>();
        int ghostRoutedStmtCount = 0;
        int dmlBatchRoutedStmtCount = 0;
        for (StmtBuildEntry be : buildEntries) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("sourceTicketId", be.source.stmt.getTicketId());
            s.put("sourceStmtId", be.source.stmt.getId());
            s.put("prodDbName", be.source.pair.getProdDbName());
            s.put("seq", be.seq);
            s.put("hash", be.hash);
            // B6 M3 过渡明示 (design §6.5): PROD replay runs the frozen text through the DIRECT
            // chain (release-chain ghost routing is M5) — a source group that ran lock-free (gh-ost)
            // on pre carries an ADDITIVE display hint so the merge/detail surface can warn about
            // the direct-ALTER lock risk on prod. Pure snapshot metadata: no merge/replay logic
            // reads it, and releases without a ghost-routed source keep gate_result byte-identical.
            if (GhostRouteMarks.hasGhostRoute(be.source.stmt.getPrecheckResult())) {
                s.put("ghostRouted", true);
                ghostRoutedStmtCount++;
            }
            // B7 N3 发布链披露 (design §10/T18, the B6 M3 mirror): a source group that routed a
            // statement to lock-free DML batching carries its OWN additive key — PROD replay runs
            // the frozen text as ONE direct statement (release-chain batch routing is v2, the M5
            // cadence), so the merge/detail surface warns about the direct long-lock/timeout risk.
            // Same purity: display-only, and releases without a batch-routed source keep
            // gate_result byte-identical (the plain-source pin covers BOTH hint families).
            if (GhostRouteMarks.hasDmlBatchRoute(be.source.stmt.getPrecheckResult())) {
                s.put("dmlBatchRouted", true);
                dmlBatchRoutedStmtCount++;
            }
            stmtSnapshots.add(s);
        }
        gateResult.put("stmts", stmtSnapshots);
        if (ghostRoutedStmtCount > 0) {
            gateResult.put("ghostRoutedStmtCount", ghostRoutedStmtCount);
        }
        if (dmlBatchRoutedStmtCount > 0) {
            gateResult.put("dmlBatchRoutedStmtCount", dmlBatchRoutedStmtCount);
        }
        String gateResultJson = JsonUtils.toJson(gateResult);

        // Step 6: Insert release row (status = APPROVING — CREATED is transient)
        String title = StringUtils.isNotBlank(fo.getTitle()) ? fo.getTitle()
            : "Release " + releaseNo;

        DmProdReleaseDO release = new DmProdReleaseDO();
        release.setReleaseNo(releaseNo);
        release.setTitle(title);
        release.setStatus(ProdReleaseStatus.APPROVING.name());
        release.setCreatorUid(uid);
        release.setPrimaryUid(puid);
        release.setGateResult(gateResultJson);
        prodReleaseDal.releaseMapper().insert(release);

        // Step 7: Insert stmt snapshots (UK uk_source_stmt is the concurrent-merge safety net)
        try {
            for (StmtBuildEntry be : buildEntries) {
                DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
                stmt.setReleaseId(release.getId());
                stmt.setProdDsId(be.source.pair.getProdDsId());
                stmt.setProdDbName(be.source.pair.getProdDbName());
                stmt.setSeq(be.seq);
                stmt.setSqlContent(be.source.stmt.getSqlContent());
                stmt.setHash(be.hash);
                stmt.setSourceTicketId(be.source.stmt.getTicketId());
                stmt.setSourceStmtId(be.source.stmt.getId());
                stmt.setExecutionKey(be.executionKey);
                stmt.setExecStatus(EXEC_STATUS_PENDING);
                // ADR-013 M1: freeze the source group's segment plan into the release-side
                // manifest. plan_hash rides the stmt insert (same transaction); the rows go in
                // right after (releaseStmtId known post-insert). WRITE-ONLY this milestone —
                // no dispatch path reads the manifest yet, execution behavior byte-identical.
                List<DmProdReleaseStmtSegmentDO> segmentRows = buildSegmentRows(release.getId(), be);
                if (!segmentRows.isEmpty()) {
                    stmt.setPlanHash(ReleasePlanHashUtils.hash(segmentRows));
                }
                prodReleaseDal.stmtMapper().insert(stmt);

                // Sub-task A: propagate CAPTURED snapshots to the release side
                propagateSnapshots(release.getId(), stmt.getId(), be, buildEntries);
                // ADR-013 M1: propagate the frozen segment manifest (lifecycle twin)
                propagateSegments(stmt.getId(), segmentRows);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_STMT_ALREADY_MERGED.name(), "concurrent", "unknown", 0));
        }

        // Step 8: Create approval ticket (approBiz = DM_PROD_RELEASE).
        // createSqlTicket reads the env ticket-info config internally (approType=Internal default).
        long firstProdDsId = buildEntries.get(0).source.pair.getProdDsId();
        DmDsDO firstProdDs = dsDal.dsMapper().queryDsIdentityById(firstProdDsId);

        DmAddTicketFO ticketFO = new DmAddTicketFO();
        ticketFO.setTicketTitle(title);
        ticketFO.setRawSql("-- Production release: " + releaseNo + "\n-- " + buildEntries.size() + " statement(s)");
        ticketFO.setContentType(SqlContentType.INLINE);
        ticketFO.setDescription("Production release " + releaseNo + " merging " + ticketIds.size() + " ticket(s)");
        ticketFO.setForce(true);
        ticketFO.setDbLevels(List.of(firstProdDs.getDsEnvId().toString(), String.valueOf(firstProdDsId),
            buildEntries.get(0).source.pair.getProdDbName()));

        DmTicketResultVO ticketResult = approvalControlService.createSqlTicket(puid, uid, ticketFO, ApprovalBiz.DM_PROD_RELEASE);

        // Writeback releaseId/releaseNo into ticketInfo + aggregated risk level (design D2)
        DmApprovalDO ticket = approvalDal.approvalMapper().queryById(ticketResult.getTicketId());
        if (ticket != null) {
            ApprovalMO writeMO = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
            if (writeMO != null) {
                writeMO.setReleaseId(release.getId());
                writeMO.setReleaseNo(releaseNo);
                // Aggregate risk from source tickets: level = max(source levels), scope = merged
                com.clougence.clouddm.console.web.component.governance.RiskAssessment aggregatedRisk
                    = aggregateSourceRiskLevels(puid, ticketIds);
                writeMO.setRiskLevel(aggregatedRisk.getLevel().name());
                writeMO.setImpactScope(JsonUtils.toJson(aggregatedRisk.getScope()));
                writeMO.setImpactScopeText(aggregatedRisk.getReadableText());
                ticket.setTicketInfo(JsonUtils.toJson(writeMO));
                approvalDal.approvalMapper().updateById(ticket);
            }
        }

        // Step 9: Backfill release.approval_id
        prodReleaseDal.releaseMapper().updateApprovalId(release.getId(), ticketResult.getTicketId());

        // createSqlTicket already ran createProcess for approBiz; a second call here would
        // insert duplicate APPROVAL/CONFIRM/EXECUTION process rows (initializeProcess is
        // non-idempotent) and ghost stage nodes in the ticket progress UI.

        // Step 10: Event RELEASE_CREATED
        appendReleaseEvent(release.getId(), GovEventType.RELEASE_CREATED, null, ProdReleaseStatus.APPROVING.name(), uid, null);

        // Step 11: DingTalk bridge outbound hook 2 (task 10-09, design §3.3): register the
        // afterCommit flows/create for the release approval ticket — service-layer single point,
        // so BOTH the console entry and the open /releases/create entry are covered. The trigger
        // internally guards External channel + kill switch + baseUrl (non-External = zero effect).
        // Never blocks or rolls back the merge transaction.
        // M4b (2026-10-10, user ruling): skipOutbound=true — open entry only, path-1 bridge-originated
        // create where the DingTalk approval ALREADY completed inside the bridge's own flow —
        // suppresses this hook explicitly instead of relying on bridge-side dedup (orchestration
        // §5.8/§10.6/§11.1). Every step above is unaffected; the console 3-arg overload always
        // passes false (behavior bit-identical).
        if (!skipOutbound) {
            try {
                dingBridgeOutboundService.triggerCreateFlow(puid, ticketResult.getTicketId());
            } catch (Throwable t) {
                log.warn("[DingBridge] createRelease outbound trigger failed for release {}, degraded", release.getId(), t);
            }
        } else {
            log.info("[DingBridge] createRelease outbound skipped by caller (skipOutbound=true) for release {}", release.getId());
        }

        return release.getId();
    }

    // ==================== startExecution ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void startExecution(long releaseId, String uid) {
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(releaseId);
        if (release == null) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        // Transit APPROVED → EXECUTING
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.APPROVED), ProdReleaseStatus.EXECUTING);
        if (!ok) {
            throw new ErrorMessageException("Release is not in APPROVED state, current: " + release.getStatus());
        }

        // Append event
        appendReleaseEvent(releaseId, GovEventType.RELEASE_EXEC_STARTED,
            ProdReleaseStatus.APPROVED.name(), ProdReleaseStatus.EXECUTING.name(), uid, null);

        // Get all stmts, group by (prodDsId, prodDbName)
        List<DmProdReleaseStmtDO> stmts = prodReleaseDal.stmtMapper().queryByReleaseId(releaseId);
        Map<String, List<DmProdReleaseStmtDO>> byDb = stmts.stream()
            .collect(Collectors.groupingBy(s -> s.getProdDsId() + "|" + s.getProdDbName()));

        // For each prod DB group, find the first PENDING stmt (smallest seq), build job
        // Cache transactional resolution per source ticket (design §6 Q3 — DML source → true)
        Map<Long, Boolean> txCache = new HashMap<>();
        for (Map.Entry<String, List<DmProdReleaseStmtDO>> entry : byDb.entrySet()) {
            DmProdReleaseStmtDO first = prodReleaseDal.stmtMapper().firstPendingStmt(
                releaseId, entry.getValue().get(0).getProdDsId(), entry.getValue().get(0).getProdDbName());
            if (first == null) {
                continue; // no PENDING stmts for this DB
            }

            // Gate: re-hash and compare (anti-drift, design §4)
            String recomputed = GovSqlHashUtils.hash(first.getSqlContent());
            if (!recomputed.equals(first.getHash())) {
                // Hash drift — mark stmt FAILED, event, skip
                prodReleaseDal.stmtMapper().updateExecStatus(first.getId(), EXEC_STATUS_FAILED,
                    "Hash drift detected: stored=" + first.getHash() + " recomputed=" + recomputed);
                appendReleaseEvent(releaseId, GovEventType.RELEASE_HASH_DRIFT,
                    null, null, uid, JsonUtils.toJson(Map.of(
                        "stmtId", first.getId(),
                        "storedHash", first.getHash(),
                        "recomputedHash", recomputed)));
                continue;
            }

            // Gate: frozen-plan integrity (ADR-013 M3, design D7 — order hash → PLAN → B precheck
            // → A diff; plan drift is NEVER overridable, the hash-drift twin)
            if (!passPlanGate(releaseId, first, uid)) {
                continue;
            }

            // Gate: schema precondition check (design §6; ADR-011 fail-closed — deny unless a
            // governed override is consumed; hash drift above stays NOT overridable)
            PrecheckConclusion precheckResult = releaseSchemaPrecheckService.precheck(first);
            if (!passSchemaGate(releaseId, first, uid,
                com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK,
                precheckResult)) {
                continue;
            }

            // Gate: schema drift diff (sub-task A — order: hash → B precheck → A diff)
            PrecheckConclusion diffResult = releaseSchemaDiffService.diff(first);
            if (!passSchemaGate(releaseId, first, uid,
                com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_DIFF,
                diffResult)) {
                continue;
            }

            // Create job for this stmt. ADR-013 M2: createReleaseStmtJob is segment-aware — a
            // manifest-carrying stmt is fully dispatched by the orchestrator (returns false, NO
            // whole-stmt job to start); a null-plan legacy stmt returns true and the caller starts it
            // (byte-identical to the pre-M2 shape).
            String jobBizId = DmTeamUtils.nextExecJobBizId();
            String languageTag = DmI18nUtils.getLocale().toLanguageTag();
            boolean mustStart = this.autoExecService.createReleaseStmtJob(first, jobBizId,
                resolveStmtTransactional(first.getSourceTicketId(), txCache),
                ErrorStrategy.NONE, languageTag, uid);
            if (mustStart) {
                this.autoExecService.startJob(jobBizId, uid);
            }
        }

        // Aggregation check: hash-drift-caused FAILED stmts may leave all stmts terminal
        // with no running jobs (design §4: "绝不执行" — release must not stay stuck in EXECUTING).
        aggregateIfAllTerminal(releaseId);
    }

    private void aggregateIfAllTerminal(long releaseId) {
        List<DmProdReleaseStmtDO> allStmts = prodReleaseDal.stmtMapper().queryByReleaseId(releaseId);
        if (allStmts == null || allStmts.isEmpty()) {
            return; // no stmts — nothing to aggregate (guards vacuous all-terminal, the
                    // handleReleaseJobCompletion empty-list pin mirrored on the console side)
        }
        boolean allTerminal = allStmts.stream().allMatch(s ->
            EXEC_STATUS_SUCCESS.equals(s.getExecStatus()) || EXEC_STATUS_FAILED.equals(s.getExecStatus()));
        if (allTerminal) {
            boolean anyFailed = allStmts.stream().anyMatch(s -> EXEC_STATUS_FAILED.equals(s.getExecStatus()));
            if (anyFailed) {
                releaseStateMachine.transit(releaseId,
                    Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.PARTIAL_FAILED);
                appendReleaseEvent(releaseId, GovEventType.RELEASE_STMT_FAILED,
                    ProdReleaseStatus.EXECUTING.name(), ProdReleaseStatus.PARTIAL_FAILED.name(), null, null);
                // Update approval ticket
                DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(releaseId);
                if (release != null && release.getApprovalId() != null) {
                    approvalStateService.failExecution(
                        approvalDal.approvalMapper().queryById(release.getApprovalId()).getBizId(),
                        "Hash drift or execution failure detected");
                }
            } else {
                releaseStateMachine.transit(releaseId,
                    Set.of(ProdReleaseStatus.EXECUTING), ProdReleaseStatus.DONE);
                appendReleaseEvent(releaseId, GovEventType.RELEASE_DONE,
                    ProdReleaseStatus.EXECUTING.name(), ProdReleaseStatus.DONE.name(), null, null);
            }
        }
    }

    // ==================== retryReleaseStmt ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void retryReleaseStmt(String puid, String uid, long stmtId) {
        DmProdReleaseStmtDO stmt = prodReleaseDal.stmtMapper().queryById(stmtId);
        if (stmt == null) {
            throw new ErrorMessageException("Release statement not found: " + stmtId);
        }

        DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(stmt.getReleaseId());
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + stmt.getReleaseId());
        }

        // Check resAuth on prod DS
        DmDsDO prodDs = dsDal.dsMapper().queryDsIdentityById(stmt.getProdDsId());
        dmAuthServiceForBiz.checkResAuth(
            puid, uid, stmt.getProdDsId(),
            new DsResPathObj("/" + prodDs.getInstanceId() + "/" + stmt.getProdDbName()),
            com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel.DM_DAUTH_TICKET,
            com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource);

        // Release must be EXECUTING or PARTIAL_FAILED
        if (!ProdReleaseStatus.EXECUTING.name().equals(release.getStatus())
            && !ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_NOT_RETRYABLE.name(), release.getStatus()));
        }

        // If PARTIAL_FAILED, transit back to EXECUTING
        if (ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())) {
            boolean ok = releaseStateMachine.transit(stmt.getReleaseId(),
                Set.of(ProdReleaseStatus.PARTIAL_FAILED), ProdReleaseStatus.EXECUTING);
            if (!ok) {
                throw new ErrorMessageException("Cannot transit PARTIAL_FAILED → EXECUTING for release: " + release.getReleaseNo());
            }
        }

        // Stmt must be FAILED (or EXECUTING/PENDING with no unfinished job — inheritance fix)
        String status = stmt.getExecStatus();
        if (!EXEC_STATUS_FAILED.equals(status) && !EXEC_STATUS_EXECUTING.equals(status) && !EXEC_STATUS_PENDING.equals(status)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_STMT_NOT_RETRYABLE.name(), status));
        }
        if (EXEC_STATUS_EXECUTING.equals(status) || EXEC_STATUS_PENDING.equals(status)) {
            // Check if there's an unfinished job for this stmt
            var existingJob = execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
            if (existingJob != null && existingJob.getStatus() != com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.FAILED
                && existingJob.getStatus() != com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.TERMINATION) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.GOV_RELEASE_STMT_JOB_ACTIVE.name()));
            }
        }

        // Gate: re-hash and compare (anti-drift — existing defect fix, same semantics as startExecution)
        String recomputed = GovSqlHashUtils.hash(stmt.getSqlContent());
        if (!recomputed.equals(stmt.getHash())) {
            prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), EXEC_STATUS_FAILED,
                "Hash drift detected: stored=" + stmt.getHash() + " recomputed=" + recomputed);
            appendReleaseEvent(stmt.getReleaseId(), GovEventType.RELEASE_HASH_DRIFT,
                null, null, uid, JsonUtils.toJson(Map.of(
                    "stmtId", stmt.getId(),
                    "storedHash", stmt.getHash(),
                    "recomputedHash", recomputed)));
            return;
        }

        // Gate: frozen-plan integrity (ADR-013 M3, design D7 — order hash → PLAN → B precheck → A
        // diff; NEVER overridable). The sweep aggregation backstops the early return (the
        // hash-drift return path's convention — no callback exists to aggregate a denied retry).
        if (!passPlanGate(stmt.getReleaseId(), stmt, uid)) {
            return;
        }

        // Gate: schema precondition check (design §6; ADR-011 fail-closed — a retry re-runs the
        // gate unconditionally, so legacy PARTIAL_FAILED releases meet the new rules: deliberate
        // friction, recovery = fix infrastructure + retry once, or a governed override)
        PrecheckConclusion precheckResult = releaseSchemaPrecheckService.precheck(stmt);
        if (!passSchemaGate(stmt.getReleaseId(), stmt, uid,
            com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK,
            precheckResult)) {
            return;
        }

        // Gate: schema drift diff (sub-task A — order: hash → B precheck → A diff)
        PrecheckConclusion diffResult = releaseSchemaDiffService.diff(stmt);
        if (!passSchemaGate(stmt.getReleaseId(), stmt, uid,
            com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_DIFF,
            diffResult)) {
            return;
        }

        // Reset stmt to PENDING
        prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), EXEC_STATUS_PENDING, null);

        // ADR-013 M2 retry segment semantics (design D9): a manifest-carrying stmt resumes from its
        // failed segment — reset every non-SUCCESS segment to PENDING (clear error/timestamps/stale
        // bindings + release a GHOST target's old session), SUCCESS segments NEVER re-play (已成功段
        // 永不重放, the option-C spirit). dispatchFirstReleaseSegment then lands on firstNonTerminal.
        // A null-plan legacy stmt is a no-op here (byte-identical whole-text replay below). The
        // existing stmt-level checks + hash gate + C4 schema gates above are unchanged (red line).
        releaseSegmentService.prepareRetry(stmt);

        // Rebuild job — transactional resolved from source ticket type (design §6 Q3). Segment-aware:
        // a manifest stmt is fully dispatched by the orchestrator (returns false); legacy returns true.
        String jobBizId = DmTeamUtils.nextExecJobBizId();
        String languageTag = DmI18nUtils.getLocale().toLanguageTag();
        boolean mustStart = this.autoExecService.createReleaseStmtJob(stmt, jobBizId,
            resolveStmtTransactional(stmt.getSourceTicketId(), new HashMap<>()),
            ErrorStrategy.NONE, languageTag, uid);
        if (mustStart) {
            this.autoExecService.startJob(jobBizId, uid);
        }
        // ADR-013 M2: a retry that re-blocked a DML_BATCH segment (or re-failed a GHOST capability
        // check) left the stmt FAILED with NO completion callback to aggregate — finish the release
        // here so it does not stick EXECUTING (startExecution's post-loop twin). For a dispatched
        // retry (job running / ghost launched) the stmt is EXECUTING → this is a no-op (byte-identical
        // to the pre-M2 shape; the completion callback owns the aggregation).
        aggregateIfAllTerminal(stmt.getReleaseId());
    }

    // ==================== returnStmt (layer 2 return-for-revision) ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void returnStmt(String puid, String uid, ProdReleaseReturnStmtFO fo) {
        long stmtId = fo.getStmtId();
        DmProdReleaseStmtDO stmt = prodReleaseDal.stmtMapper().queryById(stmtId);
        if (stmt == null) {
            throw new ErrorMessageException("Release statement not found: " + stmtId);
        }

        // Take release row lock for the entire operation (serializes against concurrent
        // completion callbacks and chain advances — design §3 / R#9).
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().selectByIdForUpdate(stmt.getReleaseId());
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + stmt.getReleaseId());
        }

        // Guard 1: stmt.exec_status must be FAILED only (SUCCESS/EXECUTING/PENDING all rejected)
        if (!EXEC_STATUS_FAILED.equals(stmt.getExecStatus())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_STMT_NOT_RETURNABLE.name(), stmt.getExecStatus()));
        }

        // Guard 2: release must be EXECUTING or PARTIAL_FAILED (mirrors retryReleaseStmt entry)
        if (!ProdReleaseStatus.EXECUTING.name().equals(release.getStatus())
            && !ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_NOT_RETRYABLE.name(), release.getStatus()));
        }

        // Guard 3: no active job for this stmt
        var existingJob = execDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
        if (existingJob != null
            && existingJob.getStatus() != com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.FAILED
            && existingJob.getStatus() != com.clougence.clouddm.platform.dal.model.execution.AutoExecJobStatus.TERMINATION) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_STMT_JOB_ACTIVE.name()));
        }

        // Step 1: delete residual FAILED job (prevent dangling depend_on_release_stmt_id reference)
        if (existingJob != null) {
            autoExecService.deleteJob(existingJob.getBizId());
        }

        // Step 2: delete the release stmt row (frees uk_source_stmt + uk_execution_key)
        prodReleaseDal.stmtMapper().deleteByStmtId(stmtId);

        // Step 3: delete release_stmt_schema rows for this stmt (orphan cleanup)
        prodReleaseDal.schemaMapper().deleteByReleaseStmtId(stmtId);
        // ADR-013 M1: delete the stmt's frozen segment manifest (same orphan-cleanup contract)
        prodReleaseDal.segmentMapper().deleteByReleaseStmtId(stmtId);

        // Step 4: source ticket side — set group FAILED + ticket REVISION (idempotent for multi-stmt returns)
        DmTicketDbStmtDO sourceStmt = ticketDbStmtDal.stmtMapper().queryById(stmt.getSourceStmtId());
        if (sourceStmt != null) {
            // Set group exec_status -> FAILED with return detail
            String execDetail = "Returned from release " + release.getReleaseNo()
                + (fo.getReason() != null ? ": " + fo.getReason() : "");
            ticketDbStmtDal.stmtMapper().updateExecStatus(sourceStmt.getId(), EXEC_STATUS_FAILED, execDetail);

            // Set source ticket to REVISION (if not already — idempotent for multi-stmt same-ticket returns)
            DmApprovalDO sourceTicket = approvalDal.approvalMapper().queryById(sourceStmt.getTicketId());
            if (sourceTicket != null && sourceTicket.getTicketStatus() != ApprovalStatus.REVISION) {
                // Source ticket was FINISHED (PRE_DDL, merged after pre-env exec) or WAIT_RELEASE
                // (PROD_DML VIA_RELEASE, merged from the pool) — both transition to REVISION.
                approvalStateService.updateApprovalStatus(
                    sourceTicket.getId(), ApprovalStatus.REVISION, "Release stmt returned for revision");
            }
        }

        // Step 5: event RELEASE_STMT_RETURNED (real uid, NOT SYSTEM — NOT NULL contract)
        appendReleaseEvent(release.getId(), GovEventType.RELEASE_STMT_RETURNED,
            null, null, uid, JsonUtils.toJson(Map.of(
                "stmtId", stmtId,
                "sourceTicketId", stmt.getSourceTicketId(),
                "sourceStmtId", stmt.getSourceStmtId(),
                "executionKey", stmt.getExecutionKey() != null ? stmt.getExecutionKey() : "",
                "reason", fo.getReason() != null ? fo.getReason() : "")));

        // Step 6: trigger aggregation check — if all remaining stmts are terminal, complete the release.
        // (remaining all SUCCESS -> DONE is correct: the returned stmt goes back to the ticket side
        // and will be re-merged into a new release; R#8.)
        // If the release was PARTIAL_FAILED, transit back to EXECUTING first so that
        // aggregateIfAllTerminal (which only transits from EXECUTING) can fire correctly.
        // This mirrors the retryReleaseStmt entry pattern (L484-486).
        if (ProdReleaseStatus.PARTIAL_FAILED.name().equals(release.getStatus())) {
            releaseStateMachine.transit(release.getId(),
                Set.of(ProdReleaseStatus.PARTIAL_FAILED), ProdReleaseStatus.EXECUTING);
        }
        aggregateIfAllTerminal(release.getId());

        // Step 7: IM notify source ticket applicant (operator != applicant when DBA returns).
        // Deep link points to the source ticket (applicant edits SQL on the ticket page, not the release page).
        if (sourceStmt != null) {
            DmApprovalDO sourceTicket = approvalDal.approvalMapper().queryById(sourceStmt.getTicketId());
            if (sourceTicket != null && !uid.equals(sourceTicket.getOwnerUid())) {
                govReturnNotifyService.notifyReturn(
                    puid, uid, sourceTicket.getOwnerUid(),
                    sourceTicket.getId(), sourceTicket.getTicketTitle(),
                    fo.getReason(), "RELEASE");
            }
        }
    }

    // ==================== returnRelease (R2: release-level return) ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void returnRelease(String puid, String uid, long releaseId, String reason) {
        // Step 1: Row lock + tenant check (existence not disclosed for cross-tenant)
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().selectByIdForUpdate(releaseId);
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        // Step 2: Status guard — only APPROVING/APPROVED can be returned
        String currentStatus = release.getStatus();
        if (!ProdReleaseStatus.APPROVING.name().equals(currentStatus)
            && !ProdReleaseStatus.APPROVED.name().equals(currentStatus)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_RETURN_INVALID_STATUS.name(), currentStatus));
        }

        // Step 3: Transit to RETURNED (must happen BEFORE cancelling the approval flow,
        //   so handleCancelled's transit guard ({APPROVING,APPROVED}→CANCELLED) fails on RETURNED)
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED),
            ProdReleaseStatus.RETURNED);
        if (!ok) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_RETURN_INVALID_STATUS.name(), currentStatus));
        }

        // Step 4: Delete stmt + schema rows (release source tickets: ledger promoted=false)
        int deletedStmtCount = prodReleaseDal.stmtMapper().deleteByReleaseId(releaseId);
        prodReleaseDal.schemaMapper().deleteByReleaseId(releaseId);
        // ADR-013 M1: cascade-delete the frozen segment manifests (resubmit re-propagates)
        prodReleaseDal.segmentMapper().deleteByReleaseId(releaseId);

        // Step 5: Cancel the approval flow WITHOUT triggering handler dispatch.
        //   cancelAllProcess + updateApprovalStatus are public methods that bypass
        //   finalizeApproval, so handler.approvalCanceled (→ handleCancelled) is never
        //   called — preventing the RETURNED status from being overwritten to CANCELLED.
        Long approvalId = release.getApprovalId();
        if (approvalId != null) {
            DmApprovalDO approvalTicket = approvalDal.approvalMapper().queryById(approvalId);
            if (approvalTicket != null && !ApprovalStatus.isEndStatus(approvalTicket.getTicketStatus())) {
                approvalFlowService.cancelAllProcess(approvalId);
                approvalStateService.updateApprovalStatus(approvalId, ApprovalStatus.CANCELED, reason);
            }
        }

        // Step 6: Event RELEASE_RETURNED (real operator uid, NOT NULL contract)
        appendReleaseEvent(releaseId, GovEventType.RELEASE_RETURNED,
            currentStatus, ProdReleaseStatus.RETURNED.name(), uid,
            JsonUtils.toJson(Map.of(
                "reason", reason != null ? reason : "",
                "approvalId", approvalId != null ? approvalId : 0,
                "deletedStmtCount", deletedStmtCount)));

        // Step 7 (optional enhancement): IM notify the release creator if actor != creator.
        //   Mirrors returnStmt's notification pattern; per-call catch, never blocks.
        if (!uid.equals(release.getCreatorUid())) {
            try {
                govReturnNotifyService.notifyReturn(
                    puid, uid, release.getCreatorUid(),
                    release.getId(), release.getReleaseNo(),
                    reason, "RELEASE");
            } catch (Exception e) {
                log.warn("[ProdRelease] returnRelease IM notify failed for release {}, creator={}",
                    releaseId, release.getCreatorUid(), e);
            }
        }

        // Step 8: DingTalk bridge outbound cancel hook (task 10-09, 裁决 #3): a RETURNED release
        //   cancels its approval flow locally (Step 5) — notify the bridge afterCommit so the
        //   DingTalk instance is revoked (no flowId = zero-call skip; failure = alert only, the
        //   local transition never blocks/rolls back). Human path only — the inbound open command
        //   plane never travels through here (echo isolation, design §1).
        try {
            dingBridgeOutboundService.notifyCancelFlow(puid, approvalId,
                com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService.REASON_RELEASE_RETURNED);
        } catch (Throwable t) {
            log.warn("[DingBridge] returnRelease cancel notify failed for release {}, degraded", releaseId, t);
        }
    }

    // ==================== resubmitRelease (R3: RETURNED release resubmit) ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void resubmitRelease(String puid, String uid, boolean isMaintainer, ProdReleaseResubmitFO fo) {
        resubmitReleaseInternal(puid, uid, isMaintainer, fo, false);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void resubmitReleaseOpenCommand(String puid, String uid, ProdReleaseResubmitFO fo) {
        resubmitReleaseInternal(puid, uid, false, fo, true);
    }

    /**
     * Shared resubmit logic for console and open command paths.
     * <p>
     * Console path ({@code openCommand=false}): enforces the creator/primary/maintainer
     * permission check — behavior bit-for-bit unchanged (regression pin).
     * <p>
     * Open command path ({@code openCommand=true}): skips the permission check; tenant-level
     * auth (AK/SK is the credential). release.creatorUid unchanged; RELEASE_RESUBMITTED
     * event operator = service account uid. 09-14 diff/gate_result semantics fully reused.
     */
    private void resubmitReleaseInternal(String puid, String uid, boolean isMaintainer,
                                         ProdReleaseResubmitFO fo, boolean openCommand) {
        long releaseId = fo.getReleaseId();

        // Step 1: Row lock + tenant check
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().selectByIdForUpdate(releaseId);
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        // Step 1b: Permission — creator, primary account, or maintainer only.
        // Console path only — open command path skips this (tenant match is the credential).
        if (!openCommand && !uid.equals(release.getCreatorUid()) && !uid.equals(puid) && !isMaintainer) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        // Step 2: Status guard — only RETURNED can be resubmitted
        String currentStatus = release.getStatus();
        if (!ProdReleaseStatus.RETURNED.name().equals(currentStatus)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_RESUBMIT_INVALID_STATUS.name(), currentStatus));
        }

        // Step 3: Parse gate_result snapshot → original source ticket IDs (ordered, unique).
        //   Used only for audit diff (added/removed) — NOT as a candidate constraint.
        //   The applicant may add new eligible tickets or remove unwanted ones; the final
        //   full list is validated authoritatively by collectSourceEntries below.
        List<Long> originalTicketIds = parseGateResultTicketIds(release.getGateResult());

        // Dedup the submitted ticketIds (preserve order via LinkedHashSet)
        List<Long> finalTicketIds = new java.util.ArrayList<>(
            new java.util.LinkedHashSet<>(fo.getTicketIds()));
        if (finalTicketIds.isEmpty()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_RESUBMIT_NO_TICKETS.name()));
        }

        // Step 4: Re-run collectSourceEntries on the final full list (fails on invalidated/usurped)
        List<SourceStmtEntry> sourceEntries = collectSourceEntries(puid, finalTicketIds);

        // Step 5: Sort + assign seq per (prodDsId, prodDbName) group — same as createRelease
        sourceEntries.sort((a, b) -> {
            int cmp = a.ticketGmtCreate.compareTo(b.ticketGmtCreate);
            if (cmp != 0) return cmp;
            return a.stmt.getId().compareTo(b.stmt.getId());
        });

        Map<String, Integer> seqCounter = new HashMap<>();
        List<StmtBuildEntry> buildEntries = new ArrayList<>();
        for (SourceStmtEntry se : sourceEntries) {
            String key = se.pair.getProdDsId() + "|" + se.pair.getProdDbName();
            int seq = seqCounter.getOrDefault(key, 0) + 1;
            seqCounter.put(key, seq);
            String sqlContent = se.stmt.getSqlContent();
            String hash = GovSqlHashUtils.hash(sqlContent);
            String executionKey = GovSqlHashUtils.hash(se.stmt.getId() + "|" + se.pair.getProdDsId() + "|" + se.pair.getProdDbName());
            buildEntries.add(new StmtBuildEntry(se, seq, hash, executionKey));
        }

        // Step 6: Rewrite gate_result (new validatedAt/counts/stmts snapshot)
        Map<String, Object> gateResult = new LinkedHashMap<>();
        gateResult.put("validatedAt", new Date().toString());
        gateResult.put("sourceTicketCount", finalTicketIds.size());
        gateResult.put("stmtCount", buildEntries.size());
        List<Map<String, Object>> stmtSnapshots = new ArrayList<>();
        int ghostRoutedStmtCount = 0;
        int dmlBatchRoutedStmtCount = 0;
        for (StmtBuildEntry be : buildEntries) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("sourceTicketId", be.source.stmt.getTicketId());
            s.put("sourceStmtId", be.source.stmt.getId());
            s.put("prodDbName", be.source.pair.getProdDbName());
            s.put("seq", be.seq);
            s.put("hash", be.hash);
            // B6 M3 过渡明示: same additive hint as createRelease Step 5 (re-merge rewrites the
            // whole snapshot — the hint must survive the rewrite; display-only, logic never reads it)
            if (GhostRouteMarks.hasGhostRoute(be.source.stmt.getPrecheckResult())) {
                s.put("ghostRouted", true);
                ghostRoutedStmtCount++;
            }
            // B7 N3 发布链披露: the DML_BATCH twin survives the rewrite the same way
            if (GhostRouteMarks.hasDmlBatchRoute(be.source.stmt.getPrecheckResult())) {
                s.put("dmlBatchRouted", true);
                dmlBatchRoutedStmtCount++;
            }
            stmtSnapshots.add(s);
        }
        gateResult.put("stmts", stmtSnapshots);
        if (ghostRoutedStmtCount > 0) {
            gateResult.put("ghostRoutedStmtCount", ghostRoutedStmtCount);
        }
        if (dmlBatchRoutedStmtCount > 0) {
            gateResult.put("dmlBatchRoutedStmtCount", dmlBatchRoutedStmtCount);
        }
        String gateResultJson = JsonUtils.toJson(gateResult);
        prodReleaseDal.releaseMapper().updateGateResult(releaseId, gateResultJson);

        // Step 7: Update title if provided
        if (StringUtils.isNotBlank(fo.getTitle())) {
            DmProdReleaseDO titleUpdate = new DmProdReleaseDO();
            titleUpdate.setId(releaseId);
            titleUpdate.setTitle(fo.getTitle());
            prodReleaseDal.releaseMapper().updateById(titleUpdate);
        }

        // Step 8: Re-insert stmt rows (UK locks freed by return's delete; same hash/executionKey)
        try {
            for (StmtBuildEntry be : buildEntries) {
                DmProdReleaseStmtDO stmt = new DmProdReleaseStmtDO();
                stmt.setReleaseId(releaseId);
                stmt.setProdDsId(be.source.pair.getProdDsId());
                stmt.setProdDbName(be.source.pair.getProdDbName());
                stmt.setSeq(be.seq);
                stmt.setSqlContent(be.source.stmt.getSqlContent());
                stmt.setHash(be.hash);
                stmt.setSourceTicketId(be.source.stmt.getTicketId());
                stmt.setSourceStmtId(be.source.stmt.getId());
                stmt.setExecutionKey(be.executionKey);
                stmt.setExecStatus(EXEC_STATUS_PENDING);
                // ADR-013 M1: resubmit re-freezes the manifest exactly like the first merge —
                // the return path cascade-deleted the old rows, and the source plan may have
                // been recomputed by the ticket-side resubmit (authoritative precheck re-run).
                // Same transaction window as the stmt re-insert, BEFORE createSqlTicket (the
                // C5 approval-round reset rides that call — ordering per design D2).
                List<DmProdReleaseStmtSegmentDO> segmentRows = buildSegmentRows(releaseId, be);
                if (!segmentRows.isEmpty()) {
                    stmt.setPlanHash(ReleasePlanHashUtils.hash(segmentRows));
                }
                prodReleaseDal.stmtMapper().insert(stmt);

                propagateSnapshots(releaseId, stmt.getId(), be, buildEntries);
                propagateSegments(stmt.getId(), segmentRows);
            }
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_STMT_ALREADY_MERGED.name(), "concurrent", "unknown", 0));
        }

        // Step 9: Create new approval flow (releaseNo unchanged — same release identity)
        String releaseNo = release.getReleaseNo();
        String title = StringUtils.isNotBlank(fo.getTitle()) ? fo.getTitle() : release.getTitle();
        long firstProdDsId = buildEntries.get(0).source.pair.getProdDsId();
        DmDsDO firstProdDs = dsDal.dsMapper().queryDsIdentityById(firstProdDsId);

        DmAddTicketFO ticketFO = new DmAddTicketFO();
        ticketFO.setTicketTitle(title);
        ticketFO.setRawSql("-- Production release: " + releaseNo + "\n-- " + buildEntries.size() + " statement(s)");
        ticketFO.setContentType(SqlContentType.INLINE);
        ticketFO.setDescription("Production release " + releaseNo + " resubmit merging " + finalTicketIds.size() + " ticket(s)");
        ticketFO.setForce(true);
        ticketFO.setDbLevels(List.of(firstProdDs.getDsEnvId().toString(), String.valueOf(firstProdDsId),
            buildEntries.get(0).source.pair.getProdDbName()));

        // Owner of the new approval ticket stays the release creator: when a maintainer or the
        // primary account resubmits on the creator's behalf, passing the operator uid here would
        // drift owner_uid and make the release ticket vanish from the creator's "self created"
        // ticket list. The operator is still recorded in the RELEASE_RESUBMITTED event below.
        DmTicketResultVO ticketResult = approvalControlService.createSqlTicket(puid, release.getCreatorUid(), ticketFO, ApprovalBiz.DM_PROD_RELEASE);

        // Writeback releaseId/releaseNo into ticketInfo + aggregated risk level (design D2: resubmit 重算)
        DmApprovalDO ticket = approvalDal.approvalMapper().queryById(ticketResult.getTicketId());
        if (ticket != null) {
            ApprovalMO writeMO = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
            if (writeMO != null) {
                writeMO.setReleaseId(releaseId);
                writeMO.setReleaseNo(releaseNo);
                // Re-aggregate risk from final source ticket list
                com.clougence.clouddm.console.web.component.governance.RiskAssessment aggregatedRisk
                    = aggregateSourceRiskLevels(puid, finalTicketIds);
                writeMO.setRiskLevel(aggregatedRisk.getLevel().name());
                writeMO.setImpactScope(JsonUtils.toJson(aggregatedRisk.getScope()));
                writeMO.setImpactScopeText(aggregatedRisk.getReadableText());
                ticket.setTicketInfo(JsonUtils.toJson(writeMO));
                approvalDal.approvalMapper().updateById(ticket);
            }
        }

        // Backfill release.approval_id with the new approval ticket (the in-memory release DO
        // still carries the OLD-generation approval id — the row lock from Step 1 covers it)
        Long previousApprovalId = release.getApprovalId();
        prodReleaseDal.releaseMapper().updateApprovalId(releaseId, ticketResult.getTicketId());

        // D-02 (ADR-012 Decision 3): the approval round must STRICTLY INCREASE across resubmit
        // generations. Each resubmit creates a FRESH dm_approval row (migration default
        // approval_round=1), so resetForNewApprovalRound's +1 alone collapsed the sequence to
        // 1,2,2,2,… — a stale round-2 late command compared equal inside the identity-backfill
        // empty window and could decide the current round. Carry the previous row's round onto
        // the fresh row HERE (after the ticketInfo whole-row write-back above, before the reset
        // below), so the untouched +1 semantics land on previousRound+1 (1,2,3,…). A missing or
        // legacy old row counts as round 1. Single-column UPDATE — never a whole-row write-back
        // (the ApprovalMO/ticket_info read-modify-write trap, database-guidelines #5).
        int previousRound = 1;
        if (previousApprovalId != null) {
            DmApprovalDO previousApproval = approvalDal.approvalMapper().queryById(previousApprovalId);
            if (previousApproval != null && previousApproval.getApprovalRound() != null
                && previousApproval.getApprovalRound() > 0) {
                previousRound = previousApproval.getApprovalRound();
            }
        }
        approvalDal.approvalMapper().carryOverApprovalRound(ticketResult.getTicketId(), previousRound);

        // Step 9b: DingTalk bridge new approval round (task 10-09, design boundary #15): resubmit
        // rebuilds the approval surface — clear appro_identity + the four outbound columns (the
        // fresh row is clean by construction; the explicit reset materializes the contract so the
        // round-2 flowId can never be blocked by the "write only when empty" guard), then register
        // the afterCommit flows/create re-trigger (External + kill-switch guards live inside).
        // The old instance was already closed by the RETURNED-time cancel notification.
        try {
            dingBridgeOutboundService.resetForNewApprovalRound(ticketResult.getTicketId());
            dingBridgeOutboundService.triggerCreateFlow(puid, ticketResult.getTicketId());
        } catch (Throwable t) {
            log.warn("[DingBridge] resubmitRelease outbound re-trigger failed for release {}, degraded", releaseId, t);
        }

        // Step 10: Transit RETURNED → APPROVING
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.RETURNED), ProdReleaseStatus.APPROVING);
        if (!ok) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_RESUBMIT_INVALID_STATUS.name(), currentStatus));
        }

        // Step 11: Event RELEASE_RESUBMITTED
        //   added/removed computed by diffing the original gate_result snapshot with the
        //   final ticket list — for audit trail (which tickets were added/removed).
        java.util.Set<Long> originalSet = new java.util.HashSet<>(originalTicketIds);
        java.util.Set<Long> finalSet = new java.util.HashSet<>(finalTicketIds);
        List<Long> addedTicketIds = new ArrayList<>();
        for (Long tid : finalTicketIds) {
            if (!originalSet.contains(tid)) {
                addedTicketIds.add(tid);
            }
        }
        List<Long> removedTicketIds = new ArrayList<>();
        for (Long tid : originalTicketIds) {
            if (!finalSet.contains(tid)) {
                removedTicketIds.add(tid);
            }
        }

        appendReleaseEvent(releaseId, GovEventType.RELEASE_RESUBMITTED,
            ProdReleaseStatus.RETURNED.name(), ProdReleaseStatus.APPROVING.name(), uid,
            JsonUtils.toJson(Map.of(
                "addedTicketIds", addedTicketIds,
                "removedTicketIds", removedTicketIds,
                "ticketCount", finalTicketIds.size(),
                "stmtCount", buildEntries.size(),
                "approvalId", ticketResult.getTicketId())));
    }

    // ==================== cancelRelease (R3: RETURNED → CANCELLED) ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void cancelRelease(String puid, String uid, boolean isMaintainer, long releaseId) {
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().selectByIdForUpdate(releaseId);
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        // Permission — creator, primary account, or maintainer only
        if (!uid.equals(release.getCreatorUid()) && !uid.equals(puid) && !isMaintainer) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        String currentStatus = release.getStatus();
        if (!ProdReleaseStatus.RETURNED.name().equals(currentStatus)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_CANCEL_INVALID_STATUS.name(), currentStatus));
        }

        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.RETURNED), ProdReleaseStatus.CANCELLED);
        if (!ok) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_RELEASE_CANCEL_INVALID_STATUS.name(), currentStatus));
        }

        // No stmt/schema cleanup needed (already deleted on return).
        // No approval flow to cancel (already cancelled on return).
        appendReleaseEvent(releaseId, GovEventType.RELEASE_CANCELLED,
            ProdReleaseStatus.RETURNED.name(), ProdReleaseStatus.CANCELLED.name(), uid,
            JsonUtils.toJson(Map.of("from", "RETURNED")));

        // DingTalk bridge outbound cancel hook (task 10-09, design §3.3 挂点 3): second chance —
        // the return-time notification may have failed (bridge down); cancel re-notifies (the
        // bridge treats already-cancelled as idempotent success). No flowId = zero-call skip.
        try {
            dingBridgeOutboundService.notifyCancelFlow(puid, release.getApprovalId(),
                com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService.REASON_LOCAL_CANCELED);
        } catch (Throwable t) {
            log.warn("[DingBridge] cancelRelease cancel notify failed for release {}, degraded", releaseId, t);
        }
    }

    // ==================== handleApproved / handleRejected / handleCancelled ====================

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void handleApproved(long releaseId) {
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.APPROVING), ProdReleaseStatus.APPROVED);
        if (!ok) {
            log.warn("[ProdRelease] transit APPROVING→APPROVED failed for release {}", releaseId);
            return;
        }
        appendReleaseEvent(releaseId, GovEventType.RELEASE_APPROVED,
            ProdReleaseStatus.APPROVING.name(), ProdReleaseStatus.APPROVED.name(), null, null);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void handleRejected(long releaseId) {
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(releaseId);
        if (release == null) return;

        // Transit to REJECTED (only from APPROVING/APPROVED)
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED),
            ProdReleaseStatus.REJECTED);
        if (!ok) {
            log.warn("[ProdRelease] transit to REJECTED failed for release {}, current: {}", releaseId, release.getStatus());
            return;
        }

        // Delete stmt rows + schema snapshot rows (release UK locks, orphan cleanup)
        prodReleaseDal.stmtMapper().deleteByReleaseId(releaseId);
        prodReleaseDal.schemaMapper().deleteByReleaseId(releaseId);
        // ADR-013 M1: cascade-delete the frozen segment manifests (same orphan-cleanup contract)
        prodReleaseDal.segmentMapper().deleteByReleaseId(releaseId);

        // Event
        appendReleaseEvent(releaseId, GovEventType.RELEASE_REJECTED,
            release.getStatus(), ProdReleaseStatus.REJECTED.name(), null, null);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void handleCancelled(long releaseId) {
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(releaseId);
        if (release == null) return;

        // Transit to CANCELLED (only from APPROVING/APPROVED)
        boolean ok = releaseStateMachine.transit(releaseId,
            Set.of(ProdReleaseStatus.APPROVING, ProdReleaseStatus.APPROVED),
            ProdReleaseStatus.CANCELLED);
        if (!ok) {
            log.warn("[ProdRelease] transit to CANCELLED failed for release {}, current: {}", releaseId, release.getStatus());
            return;
        }

        // Delete stmt rows + schema snapshot rows (release UK locks, orphan cleanup)
        prodReleaseDal.stmtMapper().deleteByReleaseId(releaseId);
        prodReleaseDal.schemaMapper().deleteByReleaseId(releaseId);
        // ADR-013 M1: cascade-delete the frozen segment manifests (same orphan-cleanup contract)
        prodReleaseDal.segmentMapper().deleteByReleaseId(releaseId);

        // Event
        appendReleaseEvent(releaseId, GovEventType.RELEASE_CANCELLED,
            release.getStatus(), ProdReleaseStatus.CANCELLED.name(), null, null);
    }

    // ==================== list / detail ====================

    @Override
    public List<ProdReleaseListVO> listReleases(String puid, String status, Integer days, int page, int size) {
        Page<DmProdReleaseDO> pageObj = new Page<>(page, size);
        Date since = computeSince(days);
        var result = prodReleaseDal.releaseMapper().listByConditionAndPage(pageObj, puid, status, since);
        List<ProdReleaseListVO> vos = new ArrayList<>();
        for (DmProdReleaseDO rel : result.getRecords()) {
            ProdReleaseListVO vo = new ProdReleaseListVO();
            vo.setId(rel.getId());
            vo.setReleaseNo(rel.getReleaseNo());
            vo.setTitle(rel.getTitle());
            vo.setStatus(rel.getStatus());
            vo.setApprovalId(rel.getApprovalId());
            vo.setGmtCreate(DateFormatType.s_yyyyMMdd_HHmmss.format(rel.getGmtCreate()));
            vos.add(vo);
        }
        return vos;
    }

    /**
     * Convert days filter to a lower-bound Date.
     * null or <=0 → null (no time filter); otherwise now - days days.
     */
    static Date computeSince(Integer days) {
        if (days == null || days <= 0) {
            return null;
        }
        return new Date(System.currentTimeMillis() - days * 86400_000L);
    }

    @Override
    public ProdReleaseDetailVO getDetail(String puid, long releaseId) {
        DmProdReleaseDO release = prodReleaseDal.releaseMapper().queryById(releaseId);
        if (release == null || !puid.equals(release.getPrimaryUid())) {
            throw new ErrorMessageException("Release not found: " + releaseId);
        }

        ProdReleaseDetailVO vo = new ProdReleaseDetailVO();
        vo.setId(release.getId());
        vo.setReleaseNo(release.getReleaseNo());
        vo.setTitle(release.getTitle());
        vo.setStatus(release.getStatus());
        vo.setApprovalId(release.getApprovalId());
        vo.setCreatorUid(release.getCreatorUid());
        vo.setGmtCreate(DateFormatType.s_yyyyMMdd_HHmmss.format(release.getGmtCreate()));
        vo.setGateResult(release.getGateResult());

        // Stmts grouped by (prodDsId, prodDbName)
        List<DmProdReleaseStmtDO> stmts = prodReleaseDal.stmtMapper().queryByReleaseId(releaseId);
        // C8 M5.4 (O-C7-6b): ONE by-release manifest read + in-memory groupBy replaces the
        // per-stmt queryByReleaseStmtId N+1 (the (release_stmt_id, seg_idx) ordering keeps each
        // group in the exact per-stmt order the loop consumed before)
        Map<Long, List<DmProdReleaseStmtSegmentDO>> manifestByStmt = new HashMap<>();
        List<DmProdReleaseStmtSegmentDO> allSegments = prodReleaseDal.segmentMapper().queryByReleaseId(releaseId);
        if (allSegments != null) {
            for (DmProdReleaseStmtSegmentDO segRow : allSegments) {
                manifestByStmt.computeIfAbsent(segRow.getReleaseStmtId(), k -> new ArrayList<>()).add(segRow);
            }
        }
        Map<String, ProdReleaseDetailVO.StmtGroup> groupMap = new LinkedHashMap<>();
        Map<Long, String> sourceTicketTypeCache = new HashMap<>();
        for (DmProdReleaseStmtDO s : stmts) {
            String key = s.getProdDsId() + "|" + s.getProdDbName();
            ProdReleaseDetailVO.StmtGroup group = groupMap.computeIfAbsent(key, k -> {
                ProdReleaseDetailVO.StmtGroup g = new ProdReleaseDetailVO.StmtGroup();
                g.setProdDsId(s.getProdDsId());
                g.setProdDbName(s.getProdDbName());
                g.setStmts(new ArrayList<>());
                return g;
            });
            ProdReleaseDetailVO.StmtEntry se = new ProdReleaseDetailVO.StmtEntry();
            se.setId(s.getId());
            se.setSeq(s.getSeq());
            se.setSqlContent(s.getSqlContent());
            se.setHash(s.getHash());
            se.setSourceTicketId(s.getSourceTicketId());
            se.setSourceStmtId(s.getSourceStmtId());
            se.setSourceTicketType(resolveSourceTicketType(s.getSourceTicketId(), sourceTicketTypeCache));
            se.setExecStatus(s.getExecStatus());
            se.setExecDetail(s.getExecDetail());
            se.setGmtCreate(DateFormatType.s_yyyyMMdd_HHmmss.format(s.getGmtCreate()));
            // ADR-013 M3 (design D10): frozen-plan review surface — plan_hash pin + the manifest
            // rows (plan + runtime face). A null-plan legacy stmt keeps both null (byte-identical
            // VO shape; the frontend renders the block only when segments exist).
            se.setPlanHash(s.getPlanHash());
            List<DmProdReleaseStmtSegmentDO> manifest = manifestByStmt.get(s.getId());
            if (manifest != null && !manifest.isEmpty()) {
                List<ProdReleaseDetailVO.SegmentEntry> segEntries = new ArrayList<>(manifest.size());
                for (DmProdReleaseStmtSegmentDO m : manifest) {
                    ProdReleaseDetailVO.SegmentEntry ge = new ProdReleaseDetailVO.SegmentEntry();
                    ge.setSegIdx(m.getSegIdx());
                    ge.setType(m.getType());
                    ge.setStmtRangeFrom(m.getStmtRangeFrom());
                    ge.setStmtRangeTo(m.getStmtRangeTo());
                    ge.setStmtIndex(m.getStmtIndex());
                    ge.setTableName(m.getTableName());
                    ge.setRowsEstimated(m.getRowsEstimated());
                    ge.setBatchKeyColumn(m.getBatchKeyColumn());
                    ge.setBatchKeyType(m.getBatchKeyType());
                    ge.setIdempotent(m.getIdempotent());
                    ge.setStatus(m.getStatus());
                    ge.setError(m.getError());
                    ge.setStartedAt(m.getStartedAt());
                    ge.setFinishedAt(m.getFinishedAt());
                    segEntries.add(ge);
                }
                se.setSegments(segEntries);
            }
            group.getStmts().add(se);
        }
        vo.setStmtGroups(new ArrayList<>(groupMap.values()));

        // Events
        List<DmDbChangeEventDO> events = dbChangeEventDal.eventMapper().queryByReleaseId(releaseId);
        List<ProdReleaseDetailVO.EventEntry> eventEntries = new ArrayList<>();
        for (DmDbChangeEventDO e : events) {
            ProdReleaseDetailVO.EventEntry ee = new ProdReleaseDetailVO.EventEntry();
            ee.setEventType(e.getEventType());
            ee.setFromStatus(e.getFromStatus());
            ee.setToStatus(e.getToStatus());
            ee.setOperatorUid(e.getOperatorUid());
            ee.setGmtCreate(DateFormatType.s_yyyyMMdd_HHmmss.format(e.getGmtCreate()));
            ee.setEventData(e.getEventData());
            eventEntries.add(ee);
        }
        vo.setEvents(eventEntries);

        // RETURNED-only extension: returnReason + sourceTickets dry-run (read-only, zero writes)
        if (ProdReleaseStatus.RETURNED.name().equals(release.getStatus())) {
            // returnReason: extract from the most recent RELEASE_RETURNED event's eventData.reason
            for (ProdReleaseDetailVO.EventEntry ee : eventEntries) {
                if (GovEventType.RELEASE_RETURNED.name().equals(ee.getEventType())
                    && ee.getEventData() != null) {
                    try {
                        Map<String, Object> ed = JsonUtils.toObj(ee.getEventData(), Map.class);
                        if (ed != null && ed.get("reason") != null) {
                            vo.setReturnReason(String.valueOf(ed.get("reason")));
                            break;
                        }
                    } catch (Exception ignored) { }
                }
            }

            // sourceTickets: dry-run availability check for each original ticket
            List<Long> originalTicketIds = parseGateResultTicketIds(release.getGateResult());
            List<ProdReleaseDetailVO.SourceTicketEntry> sourceTickets = new ArrayList<>();
            for (Long ticketId : originalTicketIds) {
                ProdReleaseDetailVO.SourceTicketEntry ste = new ProdReleaseDetailVO.SourceTicketEntry();
                ste.setTicketId(ticketId);
                DmApprovalDO ticket = approvalDal.approvalMapper().queryById(ticketId);
                if (ticket == null) {
                    ste.setAvailable(false);
                    ste.setUnavailableReason("Ticket not found");
                    ste.setTicketStatus(null);
                    ste.setTicketTitle(null);
                } else {
                    ste.setTicketTitle(ticket.getTicketTitle());
                    ste.setTicketStatus(ticket.getTicketStatus() != null ? ticket.getTicketStatus().name() : null);
                    ApprovalMO steMo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
                    ste.setTicketType(steMo != null ? steMo.getTicketType() : null);
                    String unavailReason = checkTicketAvailability(ticket);
                    ste.setAvailable(unavailReason == null);
                    ste.setUnavailableReason(unavailReason);
                }
                sourceTickets.add(ste);
            }
            vo.setSourceTickets(sourceTickets);
        }

        return vo;
    }

    // ==================== helpers ====================

    /**
     * Read-only dry-run: check if a ticket is available for re-merge into a resubmitted release.
     * Returns null if available, or a human-readable reason if not.
     * Mirrors collectSourceEntries' type-branch conditions but without side effects (no exception throw).
     */
    private String checkTicketAvailability(DmApprovalDO ticket) {
        // Determine admission branch
        ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        String ticketType = mo != null ? mo.getTicketType() : null;
        String approvalMode = mo != null ? mo.getApprovalMode() : null;
        boolean branchA = TICKET_TYPE_PRE_DDL.equals(ticketType);
        boolean branchB = TICKET_TYPE_PROD_DML.equals(ticketType)
            && APPROVAL_MODE_VIA_RELEASE.equals(approvalMode);

        if (!branchA && !branchB) {
            if (TICKET_TYPE_PROD_DML.equals(ticketType)) {
                return "Ticket is not a VIA_RELEASE PROD_DML ticket (DIRECT not mergeable)";
            }
            return "Ticket is not PRE_DDL type";
        }

        // Condition 1: ticket status — FINISHED for branch A, WAIT_RELEASE for branch B
        ApprovalStatus expectedStatus = branchA ? ApprovalStatus.FINISHED : ApprovalStatus.WAIT_RELEASE;
        if (ticket.getTicketStatus() != expectedStatus) {
            return "Ticket is not " + expectedStatus + " (current: " + ticket.getTicketStatus() + ")";
        }

        // Condition 2 + 3: each stmt must be in the expected exec_status and not already merged
        List<DmTicketDbStmtDO> stmts = ticketDbStmtDal.stmtMapper().queryByTicketId(ticket.getId());
        if (stmts == null || stmts.isEmpty()) {
            return "No statement groups found";
        }
        String expectedStmtStatus = branchA ? EXEC_STATUS_SUCCESS : EXEC_STATUS_PENDING;
        for (DmTicketDbStmtDO stmt : stmts) {
            if (!expectedStmtStatus.equals(stmt.getExecStatus())) {
                return "Statement group for " + stmt.getDbName() + " is not " + expectedStmtStatus;
            }
            DmProdReleaseStmtDO existing = prodReleaseDal.stmtMapper().queryBySourceStmtId(stmt.getId());
            if (existing != null) {
                return "Statement group for " + stmt.getDbName() + " is already merged into release " + existing.getReleaseId();
            }
        }
        // Library-level lock check
        for (DmTicketDbStmtDO stmt : stmts) {
            DmDbPairDO pair = dbPairDal.pairMapper().selectById(stmt.getPairId());
            if (pair == null) continue;
            int activeCount = prodReleaseDal.releaseMapper().countActiveByProdDb(
                pair.getProdDsId(), pair.getProdDbName());
            if (activeCount > 0) {
                return "Production database " + pair.getProdDbName() + " is locked by an active release";
            }
        }
        return null; // available
    }

    /**
     * Parse the gate_result JSON to extract the ordered list of unique source ticket IDs
     * from the original merge. Used by resubmitRelease to determine the base list for exclusion.
     */
    @SuppressWarnings("unchecked")
    private List<Long> parseGateResultTicketIds(String gateResultJson) {
        if (StringUtils.isBlank(gateResultJson)) {
            return java.util.Collections.emptyList();
        }
        try {
            Map<String, Object> gateResult = JsonUtils.toObj(gateResultJson, Map.class);
            if (gateResult == null) {
                return java.util.Collections.emptyList();
            }
            Object stmtsObj = gateResult.get("stmts");
            if (!(stmtsObj instanceof List<?> stmts)) {
                return java.util.Collections.emptyList();
            }
            List<Long> ticketIds = new java.util.ArrayList<>();
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (Object s : stmts) {
                if (s instanceof Map<?, ?> stmtMap) {
                    Object ticketIdObj = stmtMap.get("sourceTicketId");
                    if (ticketIdObj instanceof Number n) {
                        long tid = n.longValue();
                        if (seen.add(tid)) {
                            ticketIds.add(tid);
                        }
                    }
                }
            }
            return ticketIds;
        } catch (Exception e) {
            log.warn("[ProdRelease] Failed to parse gate_result for ticket IDs: {}", e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    /**
     * Resolve whether a release stmt job should execute transactionally based on the source
     * ticket type (design §6 Q3): PROD_DML source → true (aligns with direct-execution path);
     * PRE_DDL / unknown / query failure → false (fail-safe, preserves legacy semantics).
     * Uses a local cache map so each source ticket is queried at most once per call site.
     */
    private boolean resolveStmtTransactional(Long sourceTicketId, Map<Long, Boolean> cache) {
        if (sourceTicketId == null) {
            return false;
        }
        if (cache.containsKey(sourceTicketId)) {
            return cache.get(sourceTicketId);
        }
        boolean transactional = false;
        try {
            DmApprovalDO sourceTicket = approvalDal.approvalMapper().queryById(sourceTicketId);
            if (sourceTicket != null) {
                ApprovalMO mo = JsonUtils.toObj(sourceTicket.getTicketInfo(), ApprovalMO.class);
                if (mo != null && TICKET_TYPE_PROD_DML.equals(mo.getTicketType())) {
                    transactional = true;
                }
            }
        } catch (Exception e) {
            log.warn("[ProdRelease] Failed to resolve transactional for source ticket {}: {}",
                sourceTicketId, e.getMessage());
        }
        cache.put(sourceTicketId, transactional);
        return transactional;
    }

    /**
     * Resolve the ticketType (PRE_DDL | PROD_DML) of a source ticket for display in release detail.
     * Uses a local cache map so each source ticket is queried at most once per getDetail call.
     */
    private String resolveSourceTicketType(Long sourceTicketId, Map<Long, String> cache) {
        if (sourceTicketId == null) {
            return null;
        }
        if (cache.containsKey(sourceTicketId)) {
            return cache.get(sourceTicketId);
        }
        String ticketType = null;
        try {
            DmApprovalDO sourceTicket = approvalDal.approvalMapper().queryById(sourceTicketId);
            if (sourceTicket != null) {
                ApprovalMO mo = JsonUtils.toObj(sourceTicket.getTicketInfo(), ApprovalMO.class);
                if (mo != null) {
                    ticketType = mo.getTicketType();
                }
            }
        } catch (Exception e) {
            log.warn("[ProdRelease] Failed to resolve source ticket type for {}: {}", sourceTicketId, e.getMessage());
        }
        cache.put(sourceTicketId, ticketType);
        return ticketType;
    }

    /**
     * Shared merge-validation core: validate each ticket's type-branch conditions, resolve
     * the prod pair, and collect source stmt entries. Used by both {@code createRelease} and
     * {@code resubmitRelease} to prevent validation drift between the two paths.
     * <p>
     * Two admission branches (union):
     * <ul>
     *   <li>Branch A (existing): PRE_DDL, FINISHED, all stmts SUCCESS</li>
     *   <li>Branch B (new): PROD_DML, approvalMode=VIA_RELEASE, WAIT_RELEASE, all stmts PENDING</li>
     * </ul>
     * DIRECT PROD_DML (no VIA_RELEASE flag) matches neither branch and is rejected.
     * <p>
     * R1: tenant check — every ticket must belong to the caller's puid. Cross-tenant
     * merge is rejected with a clear error (closes the hole opened by opening create to all).
     * R1: no per-database {@code checkResAuth(DM_DAUTH_TICKET)} — create is now open to
     * all same-tenant users.
     */
    /**
     * Aggregates risk levels from source tickets for release-level assessment (design D2).
     * Level = max(source levels); ImpactScope merged (stmtCount/rows summed, tables merged).
     */
    private com.clougence.clouddm.console.web.component.governance.RiskAssessment aggregateSourceRiskLevels(
        String puid, List<Long> sourceTicketIds) {
        java.util.List<com.clougence.clouddm.console.web.component.governance.RiskAssessment> sourceAssessments
            = new java.util.ArrayList<>();
        for (Long ticketId : sourceTicketIds) {
            DmApprovalDO srcTicket = approvalDal.approvalMapper().queryById(ticketId);
            if (srcTicket == null || com.clougence.utils.StringUtils.isBlank(srcTicket.getTicketInfo())) {
                continue;
            }
            try {
                ApprovalMO srcMo = JsonUtils.toObj(srcTicket.getTicketInfo(), ApprovalMO.class);
                if (srcMo == null || srcMo.getRiskLevel() == null) {
                    continue;
                }
                com.clougence.clouddm.console.web.component.governance.RiskLevel srcLevel
                    = com.clougence.clouddm.console.web.component.governance.RiskLevel.valueOf(srcMo.getRiskLevel());
                com.clougence.clouddm.console.web.component.governance.ImpactScope srcScope = null;
                if (com.clougence.utils.StringUtils.isNotBlank(srcMo.getImpactScope())) {
                    srcScope = JsonUtils.toObj(srcMo.getImpactScope(),
                        com.clougence.clouddm.console.web.component.governance.ImpactScope.class);
                }
                sourceAssessments.add(
                    com.clougence.clouddm.console.web.component.governance.RiskAssessment.of(
                        srcLevel, srcScope != null ? srcScope : new com.clougence.clouddm.console.web.component.governance.ImpactScope(),
                        srcMo.getImpactScopeText() != null ? srcMo.getImpactScopeText() : ""));
            } catch (Exception e) {
                // skip unreadable ticket
            }
        }
        return riskAssessmentService.aggregate(sourceAssessments);
    }

    private List<SourceStmtEntry> collectSourceEntries(String puid, List<Long> ticketIds) {
        List<SourceStmtEntry> sourceEntries = new ArrayList<>();
        for (Long ticketId : ticketIds) {
            DmApprovalDO ticket = approvalDal.approvalMapper().queryById(ticketId);
            if (ticket == null) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.GOV_RELEASE_TICKET_NOT_FOUND.name(), ticketId));
            }
            // R1 tenant check: ticket must belong to the caller's puid
            if (!puid.equals(ticket.getPrimaryUid())) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.GOV_RELEASE_TICKET_TENANT_MISMATCH.name(), ticketId));
            }

            // Determine admission branch from ticketInfo
            ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
            String ticketType = mo != null ? mo.getTicketType() : null;
            String approvalMode = mo != null ? mo.getApprovalMode() : null;
            boolean branchA = TICKET_TYPE_PRE_DDL.equals(ticketType);
            boolean branchB = TICKET_TYPE_PROD_DML.equals(ticketType)
                && APPROVAL_MODE_VIA_RELEASE.equals(approvalMode);

            if (!branchA && !branchB) {
                if (TICKET_TYPE_PROD_DML.equals(ticketType)) {
                    // PROD_DML but not VIA_RELEASE → DIRECT, not mergeable
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_TICKET_NOT_VIA_RELEASE.name(), ticketId));
                }
                throw new ErrorMessageException(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.GOV_RELEASE_TICKET_NOT_PRE_DDL.name(), ticketId));
            }

            // Condition 1: ticket status — FINISHED for branch A, WAIT_RELEASE for branch B
            ApprovalStatus expectedStatus = branchA ? ApprovalStatus.FINISHED : ApprovalStatus.WAIT_RELEASE;
            if (ticket.getTicketStatus() != expectedStatus) {
                if (branchA) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_TICKET_NOT_FINISHED.name(), ticketId));
                }
                throw new ErrorMessageException(DmI18nUtils.getMessage(
                    I18nDmMsgKeys.GOV_RELEASE_TICKET_NOT_WAIT_RELEASE.name(), ticketId,
                    ticket.getTicketStatus() != null ? ticket.getTicketStatus().name() : "null"));
            }

            // Get stmts for this ticket
            List<DmTicketDbStmtDO> stmts = ticketDbStmtDal.stmtMapper().queryByTicketId(ticketId);
            for (DmTicketDbStmtDO stmt : stmts) {
                // Condition 2: stmt exec_status — SUCCESS for branch A, PENDING for branch B
                String expectedStmtStatus = branchA ? EXEC_STATUS_SUCCESS : EXEC_STATUS_PENDING;
                if (!expectedStmtStatus.equals(stmt.getExecStatus())) {
                    if (branchA) {
                        throw new ErrorMessageException(DmI18nUtils.getMessage(
                            I18nDmMsgKeys.GOV_RELEASE_STMT_NOT_SUCCESS.name(), ticketId, stmt.getDbName()));
                    }
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_STMT_NOT_PENDING.name(), ticketId, stmt.getDbName()));
                }

                // Condition 3: not already merged (uk_source_stmt check — shared)
                DmProdReleaseStmtDO existing = prodReleaseDal.stmtMapper().queryBySourceStmtId(stmt.getId());
                if (existing != null) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_STMT_ALREADY_MERGED.name(), ticketId, stmt.getDbName(),
                        existing.getReleaseId()));
                }

                // Resolve pair to get prod DS and prod DB name
                DmDbPairDO pair = dbPairDal.pairMapper().selectById(stmt.getPairId());
                if (pair == null || !STATUS_ENABLED.equals(pair.getStatus())) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_PAIR_NOT_FOUND.name(), stmt.getPairId()));
                }

                // Library-level lock check (service-layer, design §6)
                int activeCount = prodReleaseDal.releaseMapper().countActiveByProdDb(
                    pair.getProdDsId(), pair.getProdDbName());
                if (activeCount > 0) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(
                        I18nDmMsgKeys.GOV_RELEASE_DB_LOCKED.name(), pair.getProdDbName()));
                }

                SourceStmtEntry entry = new SourceStmtEntry(stmt, pair, ticket, ticket.getGmtCreate());

                // Sub-task A: query CAPTURED snapshots from the pre-release side.
                try {
                    entry.snapshots = ticketDbStmtDal.schemaMapper().queryByStmtId(stmt.getId());
                } catch (Exception e) {
                    log.warn("[ProdRelease] Failed to query snapshots for stmt {}: {}", stmt.getId(), e.getMessage());
                    entry.snapshots = java.util.Collections.emptyList();
                }

                sourceEntries.add(entry);
            }
        }

        if (sourceEntries.isEmpty()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_NO_STMTS.name()));
        }
        return sourceEntries;
    }

    /**
     * Propagate CAPTURED snapshots from the pre-release side to the release side.
     * shared_flag is computed per (prodDsId, prodDbName) group: a table touched by
     * >1 stmt in the group → shared_flag=1 (degraded to WARN at the diff gate).
     * No snapshots → no propagation (compatibility: pre-A releases degrade to B).
     */
    private void propagateSnapshots(long releaseId, long releaseStmtId, StmtBuildEntry be,
                                    List<StmtBuildEntry> buildEntries) {
        if (be.source.snapshots == null || be.source.snapshots.isEmpty()) {
            return;
        }

        // Compute shared tables for this (prodDsId, prodDbName) group.
        // A table is shared if it appears in >1 stmt's table set within the same group.
        // Tables from snapshots are known; tables from stmts without snapshots are
        // computed via extractTables (avoid missing shared markers).
        Set<String> sharedTables = computeSharedTables(be.source.pair.getProdDsId(),
            be.source.pair.getProdDbName(), buildEntries);

        List<DmProdReleaseStmtSchemaDO> rows = new ArrayList<>();
        for (DmTicketStmtSchemaDO snap : be.source.snapshots) {
            if (!"CAPTURED".equals(snap.getCaptureStatus())) {
                continue;
            }
            DmProdReleaseStmtSchemaDO row = new DmProdReleaseStmtSchemaDO();
            row.setReleaseId(releaseId);
            row.setReleaseStmtId(releaseStmtId);
            row.setProdDsId(be.source.pair.getProdDsId());
            row.setProdDbName(be.source.pair.getProdDbName());
            row.setTableName(snap.getTableName());
            row.setExistsFlag(snap.getExistsFlag());
            row.setSchemaJson(snap.getSchemaJson());
            row.setFingerprint(snap.getFingerprint());
            row.setSharedFlag(sharedTables.contains(snap.getTableName()) ? 1 : 0);
            rows.add(row);
        }
        if (!rows.isEmpty()) {
            prodReleaseDal.schemaMapper().batchInsert(rows);
        }
    }

    /**
     * ADR-013 M1: build the frozen segment-manifest rows from the source group's
     * {@code precheck_result.segments} plan (plan of record, frozen at the ticket-side
     * authoritative precheck). The copy is FAITHFUL — plan columns only, runtime columns
     * stay null (status = PENDING); releaseStmtId is assigned by {@link #propagateSegments}
     * after the stmt insert.
     * <p>
     * Write condition mirrors the ticket-side carrier: rows are built ONLY when the plan
     * carries ≥1 routed (GHOST ∨ DML_BATCH) segment — a pure-normal group (or no plan /
     * unparsable plan, TicketSegment.parsePlan is never-throw) keeps the null-plan legacy
     * shape (empty list → no manifest, plan_hash stays NULL, dispatch byte-identical).
     * <p>
     * Field mapping note: GHOST freezes {@code rows} (probe estimate), DML_BATCH freezes
     * {@code estimatedRows} (routing signal) — only one is ever set per segment by
     * construction, so the single rows_estimated column carries both unambiguously.
     */
    private List<DmProdReleaseStmtSegmentDO> buildSegmentRows(long releaseId, StmtBuildEntry be) {
        List<TicketSegment> plan = TicketSegment.parsePlan(be.source.stmt.getPrecheckResult());
        if (!TicketSegment.hasRoutedSegment(plan)) {
            return java.util.Collections.emptyList();
        }
        List<DmProdReleaseStmtSegmentDO> rows = new ArrayList<>(plan.size());
        for (TicketSegment seg : plan) {
            if (seg == null) {
                continue;
            }
            DmProdReleaseStmtSegmentDO row = new DmProdReleaseStmtSegmentDO();
            row.setReleaseId(releaseId);
            row.setSegIdx(seg.getSegIdx());
            row.setType(seg.getType());
            if (seg.getStmtRange() != null && seg.getStmtRange().size() >= 2) {
                row.setStmtRangeFrom(seg.getStmtRange().get(0));
                row.setStmtRangeTo(seg.getStmtRange().get(1));
            }
            row.setStmtIndex(seg.getStmtIndex());
            row.setTableName(seg.getTable());
            row.setRowsEstimated(seg.getRows() != null ? seg.getRows() : seg.getEstimatedRows());
            row.setSqlText(seg.getSql());
            if (seg.getBatchKey() != null) {
                row.setBatchKeyColumn(seg.getBatchKey().getColumn());
                row.setBatchKeyType(seg.getBatchKey().getKeyType());
            }
            row.setIdempotent(seg.getIdempotent());
            row.setStatus(TicketSegment.STATUS_PENDING);
            rows.add(row);
        }
        return rows;
    }

    /**
     * ADR-013 M1: batch-insert the frozen manifest rows (releaseStmtId stamped here —
     * known only after the stmt insert). Lifecycle twin of {@link #propagateSnapshots}:
     * same merge transaction, cascade-deleted by returnStmt (deleteByReleaseStmtId) and
     * returnRelease/handleRejected/handleCancelled (deleteByReleaseId).
     */
    private void propagateSegments(long releaseStmtId, List<DmProdReleaseStmtSegmentDO> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (DmProdReleaseStmtSegmentDO row : rows) {
            row.setReleaseStmtId(releaseStmtId);
        }
        prodReleaseDal.segmentMapper().batchInsert(rows);
    }

    /**
     * Compute the set of tables touched by >1 stmt within the same (prodDsId, prodDbName) group.
     * Called per build entry — scans all build entries sharing the same prod ds/db.
     */
    private Set<String> computeSharedTables(long prodDsId, String prodDbName,
                                           List<StmtBuildEntry> buildEntries) {
        // Collect per-stmt table sets for this group
        List<Set<String>> perStmtTables = new ArrayList<>();
        for (StmtBuildEntry be : buildEntries) {
            if (be.source.pair.getProdDsId() != prodDsId
                || !prodDbName.equals(be.source.pair.getProdDbName())) {
                continue;
            }
            Set<String> tables = new HashSet<>();
            if (be.source.snapshots != null) {
                for (DmTicketStmtSchemaDO snap : be.source.snapshots) {
                    if ("CAPTURED".equals(snap.getCaptureStatus())) {
                        tables.add(snap.getTableName());
                    }
                }
            }
            // If snapshots didn't cover all tables, use extractTables to fill the gap
            Set<String> extracted = releaseSchemaPrecheckService.extractTables(be.source.stmt.getSqlContent());
            tables.addAll(extracted);
            perStmtTables.add(tables);
        }

        // Find tables that appear in >1 stmt's set
        Map<String, Integer> count = new HashMap<>();
        for (Set<String> tables : perStmtTables) {
            for (String t : tables) {
                count.merge(t, 1, Integer::sum);
            }
        }
        Set<String> shared = new HashSet<>();
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            if (e.getValue() > 1) {
                shared.add(e.getKey());
            }
        }
        return shared;
    }

    private String generateReleaseNo() {
        String datePart = DateFormatType.s_yyyyMMdd.format(new Date());
        String random = String.format("%04d", new java.util.Random().nextInt(10000));
        return "REL-" + datePart + "-" + random;
    }

    /**
     * Distinguish SNAPSHOT_MISSING (no pre-before snapshot) from DRIFT_WARN
     * (shared table or WARN-level-only drift) based on the WARN_SKIP reason.
     * Dead-code defense path only — no WARN_SKIP producer remains since ADR-011.
     */
    private static GovEventType diffWarnEventType(PrecheckConclusion conclusion) {
        String reason = conclusion.getSkipReason();
        if (reason != null && reason.contains("No pre-before schema snapshot")) {
            return GovEventType.RELEASE_SCHEMA_SNAPSHOT_MISSING;
        }
        return GovEventType.RELEASE_SCHEMA_DRIFT_WARN;
    }

    /**
     * ADR-013 M3 frozen-plan integrity gate (design D7) for the console-side gate points
     * (startExecution / retryReleaseStmt — the chain-advance twin lives in AutoExecServiceImpl).
     * Recomputes the canonical manifest hash ({@link ReleasePlanHashUtils} over the seg_idx-ordered
     * rows) and compares against the stmt-level plan_hash pin. Runs AFTER the text-hash gate and
     * BEFORE the C4 schema gates (order: hash → plan → precheck → diff, A7 pin). A mismatch — a
     * tampered/dirty-written plan row, or a plan_hash pin over an EMPTY manifest — writes stmt
     * FAILED + RELEASE_PLAN_DRIFT and denies dispatch. INTEGRITY CLASS: NEVER overridable (no
     * override service is consulted — the text-hash-drift twin).
     * <p>
     * C8 M5.2 (O-C7-5 residual face — pin semantics explicitly REVISED from "null-plan skips
     * without a manifest read"): a null-plan stmt reads the manifest ONCE — an EMPTY manifest is
     * the genuine legacy/stock shape (pass, dispatch byte-identical), but a NON-EMPTY manifest
     * under a null pin means the pin was lost/dirty-written → treated as drift (the plan_hash and
     * the manifest propagate in ONE transaction, so this shape is unreachable through any writer —
     * accidental damage is the threat model).
     *
     * @return true → dispatch proceeds; false → stmt marked FAILED and the drift event recorded.
     */
    private boolean passPlanGate(long releaseId, DmProdReleaseStmtDO stmt, String uid) {
        List<DmProdReleaseStmtSegmentDO> manifest =
            prodReleaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId());
        if (stmt.getPlanHash() == null && (manifest == null || manifest.isEmpty())) {
            return true; // null-plan legacy — no pin, no plan
        }
        String recomputed = ReleasePlanHashUtils.hash(manifest); // null when the manifest is empty
        if (java.util.Objects.equals(stmt.getPlanHash(), recomputed)) {
            return true;
        }
        prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), EXEC_STATUS_FAILED,
            "Plan drift: stored=" + stmt.getPlanHash() + " recomputed=" + recomputed);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("stmtId", stmt.getId());
        data.put("storedPlanHash", stmt.getPlanHash());
        data.put("recomputedPlanHash", recomputed);
        appendReleaseEvent(releaseId, GovEventType.RELEASE_PLAN_DRIFT, null, null, uid,
            JsonUtils.toJson(data));
        return false;
    }

    /**
     * ADR-011 unified schema-gate disposal for the console-side gate points (startExecution /
     * retryReleaseStmt). The per-gate-point semantics (stop-DB-chain vs single-stmt return) stay
     * with the callers; this helper owns deny / governed-override-consumption / event selection:
     * <ul>
     * <li>deny (BLOCK or UNVERIFIABLE): look for a consumable override (unexpired, unconsumed,
     *     unrevoked — stmt-level before release-level). Found → single-use CAS consumption +
     *     RELEASE_SCHEMA_GATE_OVERRIDE event (reason/expiry/grantor in eventData) + pass.
     *     Not found → stmt FAILED + event: confirmed violations keep their existing types
     *     (PRECHECK_FAILED / DRIFT), UNVERIFIABLE gets the dedicated GATE_UNVERIFIABLE type
     *     ("unverifiable" ≠ "violation" — remediation owners differ).</li>
     * <li>PASS with notes (S1~S5 uncertain / D2 legacy / D5 / D6): WARN-class event, then pass.</li>
     * <li>WARN_SKIP: dead-code defense (no producer since ADR-011) — legacy event, then pass.</li>
     * </ul>
     * Hash drift never routes through here (integrity failure — NOT overridable, prd red line).
     *
     * @return true → dispatch proceeds; false → stmt marked FAILED and the denial event recorded.
     */
    private boolean passSchemaGate(long releaseId, DmProdReleaseStmtDO stmt, String uid,
                                   String gateType, PrecheckConclusion result) {
        if (result.isDeny()) {
            com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override
                = schemaGateOverrideService.findAndConsume(releaseId, stmt.getId(), gateType,
                    buildGateConsumeDetail(gateType, stmt, result));
            if (override != null) {
                appendReleaseEvent(releaseId, GovEventType.RELEASE_SCHEMA_GATE_OVERRIDE,
                    null, null, uid, gateOverrideEventData(override, gateType, result, stmt.getId()));
                return true;
            }
            prodReleaseDal.stmtMapper().updateExecStatus(stmt.getId(), EXEC_STATUS_FAILED,
                result.toDetailText());
            GovEventType denyEvent;
            if (result.isBlock()) {
                denyEvent = com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)
                    ? GovEventType.RELEASE_SCHEMA_PRECHECK_FAILED : GovEventType.RELEASE_SCHEMA_DRIFT;
            } else {
                denyEvent = GovEventType.RELEASE_SCHEMA_GATE_UNVERIFIABLE;
            }
            appendReleaseEvent(releaseId, denyEvent, null, null, uid,
                result.toEventData(stmt.getId(), gateType));
            return false;
        }
        if (!result.getNotes().isEmpty()) {
            appendReleaseEvent(releaseId, gateNoteEventType(gateType, result),
                null, null, uid, result.toEventData(stmt.getId(), gateType));
        } else if (result.isWarnSkip()) {
            appendReleaseEvent(releaseId,
                com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)
                    ? GovEventType.RELEASE_SCHEMA_PRECHECK_SKIPPED : diffWarnEventType(result),
                null, null, uid, result.toEventData(stmt.getId(), gateType));
        }
        return true;
    }

    /**
     * PASS-note → WARN-class event mapping (ADR-011 M7): precheck S-face → PRECHECK_UNCERTAIN;
     * diff D2-legacy → SNAPSHOT_MISSING (existing type, one-time documented pass); diff D5/D6 →
     * DRIFT_WARN with the note codes as the reason subdivision (no enum explosion).
     */
    private static GovEventType gateNoteEventType(String gateType, PrecheckConclusion result) {
        if (com.clougence.clouddm.console.web.component.governance.SchemaGateOverrideService.GATE_PRECHECK.equals(gateType)) {
            return GovEventType.RELEASE_SCHEMA_PRECHECK_UNCERTAIN;
        }
        if (result.hasNote(PrecheckConclusion.Note.SNAPSHOT_MISSING_LEGACY)) {
            return GovEventType.RELEASE_SCHEMA_SNAPSHOT_MISSING;
        }
        return GovEventType.RELEASE_SCHEMA_DRIFT_WARN;
    }

    private static String buildGateConsumeDetail(String gateType, DmProdReleaseStmtDO stmt, PrecheckConclusion result) {
        String reason = result.isBlock() ? result.toDetailText() : result.getSkipReason();
        String detail = "gate=" + gateType + " stmt=" + stmt.getId() + " result=" + result.getType()
            + (reason == null ? "" : " reason=" + reason);
        return detail.length() > 512 ? detail.substring(0, 512) : detail;
    }

    private static String gateOverrideEventData(
        com.clougence.clouddm.platform.dal.model.prodrelease.DmGovSchemaGateOverrideDO override,
        String gateType, PrecheckConclusion result, long stmtId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("stmtId", stmtId);
        data.put("gateType", gateType);
        data.put("overrideId", override.getId());
        data.put("reason", override.getReason());
        data.put("expireAt", override.getExpireAt());
        data.put("operator", override.getOperatorUid());
        data.put("checkResult", result.getType().name());
        return JsonUtils.toJson(data);
    }

    private void appendReleaseEvent(long releaseId, GovEventType type, String fromStatus, String toStatus, String operatorUid, String eventData) {
        DmDbChangeEventDO event = new DmDbChangeEventDO();
        event.setReleaseId(releaseId);
        event.setEventType(type.name());
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        // dm_db_change_event.operator_uid is NOT NULL without default and MyBatis-Plus
        // inline insert skips null fields. Callback-driven events (handleApproved/Rejected/
        // Cancelled, completion aggregation) have no operator uid in scope — the real
        // approver identity lives on the approval activity rows. Fall back to SYSTEM
        // (same convention as GovAutoAdvanceServiceImpl) instead of failing the insert.
        event.setOperatorUid(StringUtils.isBlank(operatorUid) ? SYSTEM_OPERATOR : operatorUid);
        event.setEventData(eventData);
        dbChangeEventDal.eventMapper().insert(event);
    }

    @Resource
    private com.clougence.clouddm.platform.dal.access.ExecutionDal execDal;

    // Internal entry classes
    private static class SourceStmtEntry {
        final DmTicketDbStmtDO stmt;
        final DmDbPairDO pair;
        final DmApprovalDO ticket;
        final Date ticketGmtCreate;
        List<DmTicketStmtSchemaDO> snapshots; // CAPTURED snapshots from pre-release side

        SourceStmtEntry(DmTicketDbStmtDO stmt, DmDbPairDO pair, DmApprovalDO ticket, Date ticketGmtCreate) {
            this.stmt = stmt;
            this.pair = pair;
            this.ticket = ticket;
            this.ticketGmtCreate = ticketGmtCreate;
        }
    }

    private static class StmtBuildEntry {
        final SourceStmtEntry source;
        final int seq;
        final String hash;
        final String executionKey;

        StmtBuildEntry(SourceStmtEntry source, int seq, String hash, String executionKey) {
            this.source = source;
            this.seq = seq;
            this.hash = hash;
            this.executionKey = executionKey;
        }
    }
}
