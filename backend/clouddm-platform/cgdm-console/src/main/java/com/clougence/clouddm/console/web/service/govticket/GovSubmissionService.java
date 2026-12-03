package com.clougence.clouddm.console.web.service.govticket;

import java.util.*;
import java.util.concurrent.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.bridge.DingBridgeOutboundService;
import com.clougence.clouddm.console.web.component.auth.DmResAuthService;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpMsgKeys;
import com.clougence.clouddm.console.web.model.fo.govticket.*;
import com.clougence.clouddm.console.web.model.vo.govticket.*;
import com.clougence.clouddm.console.web.service.govticket.impl.GovTicketV2ServiceImpl;
import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.govticket.DmGovSubmissionTaskMapper;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.platform.dal.model.govticket.*;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.platform.dal.access.NamingDao;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.ThreadUtils;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/** Admission uses metadata only. Remote preparation and fenced completion run on a bounded pool. */
@Slf4j
@Service
public class GovSubmissionService {
    @Resource private DmGovSubmissionTaskMapper tasks;
    @Resource private ApprovalDal approvals;
    @Resource private TicketDbStmtDal groups;
    @Resource private DbPairDal pairs;
    @Resource private DataSourceDal datasources;
    @Resource private AuthDal auth;
    @Resource private com.clougence.clouddm.console.web.service.envparam.DmEnvParamService envParams;
    @Resource private ProjectOwnershipService ownership;
    @Resource private NamingDao namingDao;
    @Resource private DmResAuthService dmResAuthService;
    @Resource private com.clougence.clouddm.console.web.service.dmlbatch.DmlBatchRejectTrailService rejectionTrail;
    @Resource private SqlExecutionStateService states;
    @Resource private GovSqlExpandService sqlExpander;
    @Resource private PlatformTransactionManager txManager;
    @org.springframework.context.annotation.Lazy
    @Resource private GovTicketV2ServiceImpl engine;
    @org.springframework.context.annotation.Lazy
    @Resource private DingBridgeOutboundService bridge;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(20), ThreadUtils.daemonThreadFactory(getClass().getClassLoader(), "Gov-precheck-%s"),
        new ThreadPoolExecutor.AbortPolicy());

    @PreDestroy
    public void stop() { executor.shutdownNow(); }

    @Transactional(rollbackFor = Throwable.class)
    public GovTicketV2SubmitVO acceptSubmit(String puid, String uid, GovTicketV2SubmitFO submitted) {
        require(submitted != null && submitted.getGroups() != null && !submitted.getGroups().isEmpty()
            && StringUtils.isNotBlank(submitted.getTicketTitle()));
        // The only authority for session-declaration expansion: the stored SQL, the dedup payload and the
        // precheck payload all carry the expanded text, whichever entry (console/Open API/bridge) submitted.
        GovTicketV2SubmitFO fo = expandSessionDeclarations(submitted);
        require(List.of("PRE_DDL", "PROD_DML").contains(fo.getTicketType()));
        String requestKey = UUID.randomUUID().toString();
        if (StringUtils.isNotBlank(fo.getSubmissionKey())) {
            require(fo.getSubmissionKey().length() <= 64 && tasks.lockApplicant(uid) != null);
            requestKey = com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils.hash(
                puid + ":" + uid + ":" + fo.getSubmissionKey());
            var existing = tasks.byKey("SUBMIT_REQUEST:" + requestKey);
            if (existing != null) {
                require(existing.getPayload().equals(JsonUtils.toJson(fo)));
                GovTicketV2SubmitVO result = new GovTicketV2SubmitVO();
                result.setTicketId(existing.getTicketId()); result.setTicketType(fo.getTicketType());
                return result;
            }
        }
        var project = ownership.resolve(fo.getProjectGroupId(), true);
        String mode = fo.getApprovalMode();
        if (StringUtils.isBlank(mode)) mode = "DIRECT";
        require(List.of("DIRECT", "VIA_RELEASE").contains(mode));
        require(!"PRE_DDL".equals(fo.getTicketType()) || !"VIA_RELEASE".equals(mode));
        if ("PROD_DML".equals(fo.getTicketType())
            && (StringUtils.isBlank(fo.getDescription()) || fo.getDescription().length() > 2048)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_CHANGE_DESC_REQUIRED.name()));
        }
        DmApprovalDO ticket = new DmApprovalDO();
        ApprovalMO mo = new ApprovalMO();
        mo.setTicketType(fo.getTicketType());
        mo.setApprovalMode(mode);
        mo.setPairIds(fo.getGroups().stream().filter(Objects::nonNull).map(GovTicketV2SubmitFO.GroupInput::getPairId).toList());
        ownership.assign(ticket, mo, project);
        ticket.setBizId(namingDao.genApprovalBizId());
        ticket.setOwnerUid(uid);
        ticket.setPrimaryUid(puid);
        ticket.setTicketTitle(fo.getTicketTitle());
        ticket.setDescription(fo.getDescription());
        ticket.setApproBiz(ApprovalBiz.DM_CHANGE);
        ticket.setApproType(ApprovalType.Internal);
        ticket.setContentType(SqlContentType.INLINE);
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_ACCEPTED.name()));
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        List<DmTicketDbStmtDO> accepted = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (var input : fo.getGroups()) {
            require(input != null && input.getPairId() != null && seen.add(input.getPairId())
                && StringUtils.isNotBlank(input.getSqlContent()));
            DmDbPairDO pair = pairs.pairMapper().selectById(input.getPairId());
            require(pair != null && "ENABLED".equals(pair.getStatus()));
            ownership.requireMapping(pair, project);
            Long targetId = pair.getPreDsId();
            String dbName = pair.getPreDbName();
            if ("PROD_DML".equals(fo.getTicketType())) { targetId = pair.getProdDsId(); dbName = pair.getProdDbName(); }
            require(targetId != null && StringUtils.isNotBlank(dbName));
            long dsId = targetId;
            var ds = datasources.dsMapper().queryDsIdentityById(dsId);
            require(ds != null && puid.equals(ds.getUid()));
            checkDsAccess(uid, dsId);
            // Applying for a change does not require the resource's approval/execution permission.
            // The controller checks the submission role; processing endpoints keep their own guards.
            if ("PROD_DML".equals(fo.getTicketType()) && "DIRECT".equals(mode)) {
                var config = envParams.querySqlTicketInfoParam(puid, ds.getDsEnvId());
                if (config == null || !config.isOpenTicket() || config.isDelete()
                    || !ApprovalType.External.name().equals(config.getType())) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_TICKET_V2_DIRECT_REQUIRES_EXTERNAL.name()));
                }
                var applicant = auth.userMapper().queryByUid(uid);
                if (applicant == null || StringUtils.isBlank(applicant.getDingtalkUserId())
                    || StringUtils.isBlank(applicant.getDingtalkDeptId())) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_RELEASE_DING_IDENTITY_REQUIRED.name()));
                }
            }
            if (accepted.isEmpty()) {
                ticket.setBindDsId(dsId);
                ticket.setTargetInfo("/" + ds.getInstanceId() + "/" + dbName);
                ticket.setLevels(List.of(ds.getDsEnvId().toString(), String.valueOf(dsId), dbName));
                ticket.setRawSql(input.getSqlContent());
            }
            DmTicketDbStmtDO group = new DmTicketDbStmtDO();
            group.setPairId(input.getPairId()); group.setDsId(dsId); group.setDbName(dbName);
            group.setSqlContent(input.getSqlContent()); group.setExecStatus("PENDING");
            accepted.add(group);
        }
        approvals.approvalMapper().insert(ticket);
        for (var group : accepted) { group.setTicketId(ticket.getId()); groups.stmtMapper().insert(group); }
        enqueue("SUBMIT", ticket.getId(), puid, uid, JsonUtils.toJson(fo), "REQUEST:" + requestKey);
        GovTicketV2SubmitVO result = new GovTicketV2SubmitVO();
        result.setTicketId(ticket.getId()); result.setTicketType(fo.getTicketType());
        return result;
    }

    private static String ticketTypeOf(DmApprovalDO ticket) {
        return JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class).getTicketType();
    }

    private GovTicketV2SubmitFO expandSessionDeclarations(GovTicketV2SubmitFO submitted) {
        GovTicketV2SubmitFO copy = JsonUtils.toObj(JsonUtils.toJson(submitted), GovTicketV2SubmitFO.class);
        for (var group : copy.getGroups()) {
            if (group == null || group.getSqlContent() == null || group.getSqlContent().indexOf('@') < 0) continue;
            var expanded = sqlExpander.expandGroup(copy.getTicketType(), group.getPairId(), group.getSqlContent());
            if (expanded.isChanged()) group.setSqlContent(expanded.getExpandedSql());
        }
        return copy;
    }

    @Transactional(rollbackFor = Throwable.class)
    public void acceptRevision(String puid, String uid, GovTicketV2ResubmitFO fo, boolean open) {
        DmApprovalDO ticket = approvals.approvalMapper().selectByIdForUpdate(fo.getTicketId());
        require(ticket != null && puid.equals(ticket.getPrimaryUid()) && (open || uid.equals(ticket.getOwnerUid())));
        require(ticket.getTicketStatus() == ApprovalStatus.REVISION || ticket.getTicketStatus() == ApprovalStatus.PRECHECK_FAILED);
        require(fo.getGroups() != null && !fo.getGroups().isEmpty());
        var previous = tasks.latestForTicket(ticket.getId());
        if (ticket.getTicketStatus() == ApprovalStatus.PRECHECK_FAILED && previous != null && "SUBMIT".equals(previous.getKind())) {
            amendInitial(ticket, uid, fo, previous);
            return;
        }
        Set<Long> seen = new HashSet<>();
        for (var input : fo.getGroups()) {
            require(!input.isDeleted() && input.getGroupId() != null && seen.add(input.getGroupId()));
            var group = groups.stmtMapper().queryById(input.getGroupId());
            require(group != null && ticket.getId().equals(group.getTicketId()) && "FAILED".equals(group.getExecStatus()));
            // Only an existing failed model-2 boundary may be revised. No full-library legacy edits.
            require(Integer.valueOf(2).equals(group.getExecutionModelVersion()));
            var plan = states.findRevisionPlanForGroup(group.getId());
            require(plan != null && Objects.equals(plan.getRevision(), input.getExpectedRevision()) && plan.getActiveAttemptId() == null);
            var view = states.view(plan);
            // A blank replacement is the legitimate payload of "the remaining statements no longer
            // need to run": parseReplacement turns an empty unit list into an empty plan. Requiring
            // non-blank here rejected exactly that request before it reached the revision.
            require(view.getResumeFromUnitId() != null && Objects.equals(view.getResumeFromUnitId(), input.getResumeFromUnitId())
                && input.getReplacementSql() != null);
            // Declarations live in the immutable success prefix; a revision cannot introduce session state.
            if (input.getReplacementSql().indexOf('@') >= 0
                && expandOrPersist(ticketTypeOf(ticket), group, input.getReplacementSql()).isChanged()) {
                String residual = DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SESSION_EXPANSION_RESIDUAL.name());
                persistReject(group, residual);
                throw new ErrorMessageException(residual);
            }
        }
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_ACCEPTED.name()));
        approvals.approvalMapper().updateById(ticket);
        enqueue(open ? "RESUBMIT_OPEN" : "RESUBMIT", ticket.getId(), puid, uid, JsonUtils.toJson(fo), UUID.randomUUID().toString());
    }

    @Transactional(rollbackFor = Throwable.class)
    public void retryChecks(String puid, String uid, long ticketId, boolean open) {
        var ticket = approvals.approvalMapper().selectByIdForUpdate(ticketId);
        require(ticket != null && puid.equals(ticket.getPrimaryUid()) && (open || uid.equals(ticket.getOwnerUid()))
            && ticket.getTicketStatus() == ApprovalStatus.PRECHECK_FAILED);
        var previous = tasks.latestForTicket(ticketId);
        require(previous != null && "FAILED".equals(previous.getStatus()));
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_ACCEPTED.name()));
        approvals.approvalMapper().updateById(ticket);
        enqueue(previous.getKind(), ticketId, puid, previous.getOperatorUid(), previous.getPayload(), UUID.randomUUID().toString());
    }

    /**
     * Drops the persisted precheck verdict and execution detail of the groups whose SQL is being
     * replaced. Runs REQUIRES_NEW: the caller's transaction aborts whenever the new SQL fails to
     * parse or expand, and rolling the clear back would leave the detail page showing the previous
     * failure under the new SQL.
     */
    private void clearPreviousVerdicts(Collection<Long> groupIds) {
        if (groupIds.isEmpty()) {
            return;
        }
        new TransactionTemplate(txManager,
            new org.springframework.transaction.support.DefaultTransactionDefinition(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW))
            .executeWithoutResult(status -> {
                for (Long groupId : groupIds) {
                    // updateById skips null fields, so clearing needs an explicit empty string here.
                    var patch = new DmTicketDbStmtDO();
                    patch.setId(groupId);
                    patch.setExecDetail("");
                    patch.setPrecheckResult("");
                    groups.stmtMapper().updateById(patch);
                }
            });
    }

    private void amendInitial(DmApprovalDO ticket, String uid, GovTicketV2ResubmitFO fo, DmGovSubmissionTaskDO previous) {
        GovTicketV2SubmitFO original = JsonUtils.toObj(previous.getPayload(), GovTicketV2SubmitFO.class);
        Set<Long> seen = new HashSet<>();
        Map<Long, DmTicketDbStmtDO> rows = new HashMap<>();
        Set<Long> deletedPairs = new HashSet<>();
        Map<Long, String> amendedSql = new HashMap<>();
        Map<Long, GovTicketV2SubmitFO.GroupInput> originalGroups = new HashMap<>();
        for (var input : fo.getGroups()) {
            require(input.getGroupId() != null && seen.add(input.getGroupId()));
            var group = groups.stmtMapper().queryById(input.getGroupId());
            require(group != null && ticket.getId().equals(group.getTicketId()) && group.getExecutionModelVersion() == null);
            var originalGroup = original.getGroups().stream().filter(g -> g.getPairId().equals(group.getPairId())).findFirst()
                .orElseThrow(() -> invalid());
            rows.put(group.getId(), group);
            originalGroups.put(group.getId(), originalGroup);
        }
        // Every submitted group has its SQL replaced by this submit, so last run's verdict describes
        // text that no longer exists. Clearing them in their own transaction — and BEFORE any
        // expansion runs — matters twice over: this method rolls back when the amended SQL fails to
        // expand, and a rejection in one group must not leave another group showing the previous
        // run's failure.
        clearPreviousVerdicts(rows.keySet());
        for (var input : fo.getGroups()) {
            var group = rows.get(input.getGroupId());
            if (input.isDeleted()) {
                deletedPairs.add(group.getPairId());
            } else {
                require(StringUtils.isNotBlank(input.getSqlContent()));
                String amended = input.getSqlContent().indexOf('@') < 0 ? input.getSqlContent()
                    : expandOrPersist(original.getTicketType(), group, input.getSqlContent()).getExpandedSql();
                amendedSql.put(group.getId(), amended);
                originalGroups.get(group.getId()).setSqlContent(amended);
            }
        }
        original.setGroups(original.getGroups().stream().filter(g -> !deletedPairs.contains(g.getPairId())).toList());
        require(!original.getGroups().isEmpty());
        var remaining = groups.stmtMapper().queryByTicketId(ticket.getId()).stream()
            .filter(g -> !deletedPairs.contains(g.getPairId())).toList();
        require(!remaining.isEmpty());
        var first = remaining.get(0);
        var ds = datasources.dsMapper().queryDsIdentityById(first.getDsId());
        require(ds != null && ticket.getPrimaryUid().equals(ds.getUid()));
        for (var input : fo.getGroups()) {
            var group = rows.get(input.getGroupId());
            if (input.isDeleted()) {
                groups.stmtMapper().deleteById(group.getId());
            } else {
                group.setSqlContent(amendedSql.get(group.getId()));
                groups.stmtMapper().updateById(group);
            }
        }        if (StringUtils.isNotBlank(fo.getRollBackSql())) original.setRollBackSql(fo.getRollBackSql());
        ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
        mo.setPairIds(original.getGroups().stream().map(GovTicketV2SubmitFO.GroupInput::getPairId).toList());
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        ticket.setBindDsId(first.getDsId());
        ticket.setTargetInfo("/" + ds.getInstanceId() + "/" + first.getDbName());
        ticket.setLevels(List.of(ds.getDsEnvId().toString(), first.getDsId().toString(), first.getDbName()));
        ticket.setRawSql(original.getGroups().get(0).getSqlContent());
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_PENDING);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_ACCEPTED.name()));
        approvals.approvalMapper().updateById(ticket);
        enqueue("SUBMIT", ticket.getId(), ticket.getPrimaryUid(), uid, JsonUtils.toJson(original), UUID.randomUUID().toString());
    }

    /** Business transaction persists this intent; polling observes it only after commit. */
    public void enqueue(String kind, long ticketId, String puid, String uid, String payload, String generation) {
        DmGovSubmissionTaskDO task = new DmGovSubmissionTaskDO();
        String key = kind + ":" + ticketId + ":" + generation;
        if ("SUBMIT".equals(kind) && generation.startsWith("REQUEST:")) key = "SUBMIT_REQUEST:" + generation.substring(8);
        task.setTaskKey(key);
        task.setKind(kind); task.setTicketId(ticketId); task.setPrimaryUid(puid); task.setOperatorUid(uid); task.setPayload(payload);
        if ("BRIDGE_RETRY".equals(kind)) tasks.insertIfAbsent(task);
        else tasks.insert(task);
    }

    public void poll() {
        for (long id : tasks.listDue()) {
            if (!inFlight.add(id)) continue;
            try { executor.execute(() -> { try { process(id); } finally { inFlight.remove(id); } }); }
            catch (RejectedExecutionException full) { inFlight.remove(id); }
        }
    }

    private void process(long id) {
        String token = UUID.randomUUID().toString();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        Boolean reclaimed = tx.execute(status -> {
            var previous = tasks.lockById(id);
            if (previous == null || tasks.claim(id, token) != 1) return null;
            return "RUNNING".equals(previous.getStatus());
        });
        if (reclaimed == null) return;
        DmGovSubmissionTaskDO task = tasks.queryById(id);
        try {
            if (task.getKind().startsWith("BRIDGE_")) {
                bridge.runQueued(task.getTicketId(), task.getKind(), task.getPayload(), reclaimed, () -> {
                    var current = tasks.lockById(id);
                    return current != null && "RUNNING".equals(current.getStatus()) && token.equals(current.getClaimToken());
                });
                tx.executeWithoutResult(status -> tasks.finish(id, token, "DONE", null));
                return;
            }
            List<GovTicketV2CheckVO.GroupResult> results;
            if ("SUBMIT".equals(task.getKind())) {
                var input = JsonUtils.toObj(task.getPayload(), GovTicketV2SubmitFO.class);
                GovTicketV2CheckFO check = new GovTicketV2CheckFO();
                check.setTicketType(input.getTicketType());
                List<GovTicketV2CheckFO.GroupInput> checkGroups = new ArrayList<>();
                for (var group : input.getGroups()) {
                    var g = new GovTicketV2CheckFO.GroupInput(); g.setPairId(group.getPairId()); g.setSqlContent(group.getSqlContent());
                    checkGroups.add(g);
                }
                check.setGroups(checkGroups);
                results = engine.check(task.getPrimaryUid(), task.getOperatorUid(), check).getGroups();
            } else {
                results = engine.prepareRevision(task.getPrimaryUid(), task.getOperatorUid(),
                    JsonUtils.toObj(task.getPayload(), GovTicketV2ResubmitFO.class));
            }
            require(results != null && !results.isEmpty());
            boolean failed = results.stream().anyMatch(r -> !"PASS".equals(r.getCheckStatus()));
            for (var result : results) {
                if (GovTicketV2CheckVO.FAIL_CODE_DML_NO_KEY.equals(result.getFailCode())) {
                    rejectionTrail.trailNoKeyReject(task.getPrimaryUid(), task.getOperatorUid(),
                        "/background/governance/precheck", null,
                        new com.clougence.clouddm.console.web.service.dmlbatch.DmlNoKeyRejectException(
                            result.getErrorMessage(), result.getDmlNoKeyReject()));
                }
            }
            tx.executeWithoutResult(status -> {
                if (!owns(task, token)) return;
                DmApprovalDO ticket = approvals.approvalMapper().selectByIdForUpdate(task.getTicketId());
                require(ticket != null && ticket.getTicketStatus() == ApprovalStatus.PRECHECK_PENDING);
                if (failed) {
                    saveFailure(task, results);
                    tasks.finish(id, token, "FAILED", DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_CHECK_FAILED.name()));
                    return;
                }
                if ("SUBMIT".equals(task.getKind())) {
                    var input = JsonUtils.toObj(task.getPayload(), GovTicketV2SubmitFO.class);
                    for (var group : groups.stmtMapper().queryByTicketId(task.getTicketId())) {
                        var pair = pairs.pairMapper().selectById(group.getPairId());
                        require(pair != null && "ENABLED".equals(pair.getStatus()));
                        if ("PROD_DML".equals(input.getTicketType())) {
                            require(Objects.equals(group.getDsId(), pair.getProdDsId()) && Objects.equals(group.getDbName(), pair.getProdDbName()));
                        } else {
                            require(Objects.equals(group.getDsId(), pair.getPreDsId()) && Objects.equals(group.getDbName(), pair.getPreDbName()));
                        }
                    }
                    engine.completeAcceptedSubmit(task.getPrimaryUid(), task.getOperatorUid(),
                        JsonUtils.toObj(task.getPayload(), GovTicketV2SubmitFO.class), task.getTicketId(), results);
                } else {
                    ticket.setTicketStatus(ApprovalStatus.REVISION);
                    approvals.approvalMapper().updateById(ticket);
                    engine.completeAcceptedRevision(task.getPrimaryUid(), task.getOperatorUid(),
                        JsonUtils.toObj(task.getPayload(), GovTicketV2ResubmitFO.class), "RESUBMIT_OPEN".equals(task.getKind()), results);
                }
                tasks.finish(id, token, "DONE", null);
            });
        } catch (Exception failure) {
            log.error("Background submission failed for task " + id, failure);
            tx.executeWithoutResult(status -> {
                var locked = tasks.lockById(id);
                if (locked == null || !token.equals(locked.getClaimToken()) || !"RUNNING".equals(locked.getStatus())) return;
                String message = DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_PROCESS_FAILED.name());
                if (!task.getKind().startsWith("BRIDGE_")) {
                    var latest = tasks.latestForTicket(task.getTicketId());
                    if (latest == null || !latest.getId().equals(id)) {
                        tasks.finish(id, token, "SUPERSEDED", null);
                        return;
                    }
                    var ticket = approvals.approvalMapper().selectByIdForUpdate(task.getTicketId());
                    if (ticket != null && ticket.getTicketStatus() == ApprovalStatus.PRECHECK_PENDING) {
                        ticket.setTicketStatus(ApprovalStatus.PRECHECK_FAILED); ticket.setStatusMessage(message);
                        approvals.approvalMapper().updateById(ticket);
                    }
                }
                if ("BRIDGE_CREATE".equals(task.getKind()) || "BRIDGE_RETRY".equals(task.getKind())) return;
                tasks.finish(id, token, "FAILED", message);
            });
        }
    }

    private boolean owns(DmGovSubmissionTaskDO task, String token) {
        var locked = tasks.lockById(task.getId());
        if (locked == null || !"RUNNING".equals(locked.getStatus()) || !token.equals(locked.getClaimToken())) return false;
        var latest = tasks.latestForTicket(task.getTicketId());
        if (latest == null || !latest.getId().equals(task.getId())) {
            tasks.finish(task.getId(), token, "SUPERSEDED", null);
            return false;
        }
        return true;
    }

    private void saveFailure(DmGovSubmissionTaskDO task, List<GovTicketV2CheckVO.GroupResult> results) {
        var ticket = approvals.approvalMapper().queryById(task.getTicketId());
        ticket.setTicketStatus(ApprovalStatus.PRECHECK_FAILED);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_SUBMISSION_CHECK_FAILED.name()));
        approvals.approvalMapper().updateById(ticket);
        var rows = groups.stmtMapper().queryByTicketId(task.getTicketId());
        for (var result : results) {
            for (var group : rows) {
                if (group.getPairId().equals(result.getPairId())) {
                    // Every group's verdict is replaced by THIS round's result, pass or fail: a group
                    // that now passes must not keep showing the previous run's failure after a reload.
                    group.setPrecheckResult(JsonUtils.toJson(result));
                    group.setExecDetail(StringUtils.defaultString(result.getErrorMessage(), ""));
                    int updated = groups.stmtMapper().updateById(group);
                    log.info("[GovPrecheck] ticket {} group {} ({}) verdict {} persisted, rows={}", task.getTicketId(),
                        group.getId(), group.getDbName(), result.getCheckStatus(), updated);
                }
            }
        }
        log.info("[GovPrecheck] ticket {} precheck failed, {} group result(s) persisted", task.getTicketId(), results.size());
    }

    private void require(boolean valid) { if (!valid) throw invalid(); }

    /**
     * Expansion is the submit-time gate for session declarations, and its rejection is synchronous:
     * the exception aborts the caller's transaction, so nothing reaches the async saveFailure path
     * and the applicant's next page load shows the pre-reject verdict again. Persisting the reason
     * in its own transaction puts it where the detail page reads it (precheck_result), which also
     * matches what an async precheck FAIL leaves behind.
     */
    private GovTicketV2PrepareSqlVO.GroupResult expandOrPersist(String ticketType, DmTicketDbStmtDO group, String sql) {
        try {
            return sqlExpander.expandGroup(ticketType, group.getPairId(), sql);
        } catch (ErrorMessageException e) {
            persistReject(group, e.getMessage());
            throw e;
        }
    }

    private void persistReject(DmTicketDbStmtDO group, String message) {
        new TransactionTemplate(txManager,
            new org.springframework.transaction.support.DefaultTransactionDefinition(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW))
            .executeWithoutResult(status -> {
                // A rejected resubmit leaves the stored SQL untouched, so the previous verdict's
                // descriptive fields (statements, plan, changeType) still describe what is on screen;
                // only the verdict itself moves to FAIL and gains the rejection reason.
                Map<String, Object> verdict = JsonUtils.toObj(group.getPrecheckResult(), Map.class);
                if (verdict == null) {
                    verdict = new LinkedHashMap<>();
                    verdict.put("pairId", group.getPairId());
                    verdict.put("dbName", group.getDbName());
                }
                verdict.put("checkStatus", "FAIL");
                verdict.put("errorMessage", StringUtils.defaultString(message, ""));
                // updateById skips null fields, so the verdict needs a full DO patch here.
                var patch = new DmTicketDbStmtDO();
                patch.setId(group.getId());
                patch.setPrecheckResult(JsonUtils.toJson(verdict));
                patch.setExecDetail(StringUtils.defaultString(message, ""));
                int updated = groups.stmtMapper().updateById(patch);
                log.info("[GovPrecheck] ticket group {} ({}) resubmit rejected and persisted, rows={}",
                    group.getId(), group.getDbName(), updated);
            });
    }
    private ErrorMessageException invalid() {
        return new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
    }

    /**
     * Submitting a change does not require processing rights, but the applicant must still have
     * an effective authorization on the target datasource (same rule as the Open API list filter).
     */
    private void checkDsAccess(String uid, long dsId) {
        List<Long> authedDsIds = dmResAuthService.listResByUserContainAnyAuth(uid, com.clougence.clouddm.sdk.security.auth.AuthKind.DataSource);
        if (authedDsIds == null || !authedDsIds.contains(dsId)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.AUTH_NO_AUTH_ERROR.name(),
                com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel.DM_DAUTH_QUERY));
        }
    }
}
