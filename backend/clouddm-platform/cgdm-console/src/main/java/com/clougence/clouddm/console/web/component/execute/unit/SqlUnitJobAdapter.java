package com.clougence.clouddm.console.web.component.execute.unit;

import java.io.StringReader;
import java.util.*;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.sidecar.autoexec.*;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.*;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.global.i18n.*;
import com.clougence.clouddm.console.web.util.DmDsUtils;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.executionunit.*;
import com.clougence.clouddm.platform.dal.model.execution.*;
import com.clougence.clouddm.platform.dal.model.executionunit.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.sdk.execute.session.*;
import com.clougence.clouddm.sdk.execute.unit.*;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.sql.analysis.behavior.*;
import com.clougence.clouddm.sdk.sql.parser.*;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import jakarta.annotation.Resource;

/** Adapts governance jobs to the versioned protocol; historical jobs never enter this path. */
@lombok.extern.slf4j.Slf4j
@Service
public class SqlUnitJobAdapter {
    @Resource private DmDsConfigService configService;
    @Resource private QueryAnalysisService analysisService;
    @Resource private SqlExecutionStateService stateService;
    @Resource private DmSqlExecutionPlanMapper planMapper;
    @Resource private DmSqlExecutionAttemptMapper attemptMapper;
    @Resource private DataSourceDal dsDal;
    @Resource private ExecutionDal executionDal;
    @Resource private TicketDbStmtDal ticketDal;
    @Resource private ProdReleaseDal releaseDal;
    @Resource private SqlUnitPreviewCache previewCache;
    @Resource private com.clougence.clouddm.console.web.service.security.AuditService auditService;

    public SqlExecutionUnitPlan parse(long dsId, String sql) {
        DataSourceConfig config = configService.fetchDsConfigFromExists(dsId);
        SplitAnalysisSpi spi = configService.fetchSqlEngineSpi(config).splitAnalysisSpi(
            configService.fetchSqlParserParameters(config, Collections.emptyMap()));
        if (!spi.supportsExecutionUnits()) {
            throw invalid();
        }
        try (StringReader reader = new StringReader(sql);
             Stream<SplitScript> split = analysisService.analysisSplitStream(config, reader, List.of(), 1, 0)) {
            return spi.planExecutionUnits(split.toList());
        } catch (SqlExecutionPlanException e) {
            // The rejection is a user-input verdict and reaches the caller as an error message, so
            // without this line the operator only sees the message in the UI and nothing in the log.
            log.warn("[SqlExecution] stage=plan_rejected, dsId={}, reason={}, statementOrder={}, line={}, column={}",
                dsId, e.getReason(), e.getStatementOrder(), e.getLine(), e.getColumn());
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_PLAN_INVALID.name(),
                e.getReason(), e.getStatementOrder(), e.getLine(), e.getColumn()));
        }
    }

    /**
     * An empty unit list is a legal revision: the applicant confirmed the remaining statements need
     * not run at all, so the plan keeps only its already executed prefix.
     */
    public SqlExecutionUnitPlan parseReplacement(long dsId, String sql, List<String> units) {
        if (units == null) throw invalid();
        if (units.isEmpty()) {
            SqlExecutionUnitPlan empty = new SqlExecutionUnitPlan();
            empty.setModelVersion(2);
            empty.setUnits(new ArrayList<>());
            return empty;
        }
        for (String unit : units) {
            if (StringUtils.isBlank(unit) || parse(dsId, unit).getUnits().size() != 1) throw invalid();
        }
        String combined = units.stream().map(String::trim)
            .map(unit -> unit.endsWith(";") ? unit : unit + "\n;")
            .collect(java.util.stream.Collectors.joining("\n"));
        if (!Objects.equals(combined, sql)) throw invalid();
        SqlExecutionUnitPlan parsed = parse(dsId, sql);
        if (parsed.getUnits().size() != units.size()) throw invalid();
        return parsed;
    }

    public boolean supports(long dsId) {
        var identity = dsDal.dsMapper().queryDsIdentityById(dsId);
        if (identity == null) return false;
        // Dialects only enter the unit chain after their own planner exists; MySQL keeps its
        // original path, PostgreSQL opts in with PgExecutionUnitPlanner, others stay legacy.
        var type = identity.getDataSourceType();
        if (type != com.clougence.clouddm.base.metadata.ds.DataSourceType.MySQL
            && type != com.clougence.clouddm.base.metadata.ds.DataSourceType.PostgreSQL) return false;
        DataSourceConfig config = configService.fetchDsConfigFromExists(dsId);
        if (!configService.fetchSqlEngineSpi(config).splitAnalysisSpi(
            configService.fetchSqlParserParameters(config, Collections.emptyMap())).supportsExecutionUnits()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(
                I18nDmMsgKeys.GOV_EXECUTION_PLUGIN_UPGRADE_REQUIRED.name()));
        }
        return true;
    }

    public DmSqlExecutionPlanDO initialize(DmTicketDbStmtDO group, String uid) {
        return stateService.ensurePlan("PRE:" + group.getId(), "PRE", group.getId(), group.getDsId(),
            group.getDbName(), group.getSqlContent(), parse(group.getDsId(), group.getSqlContent()), uid);
    }

    public DmSqlExecutionPlanDO forGroup(DmTicketDbStmtDO group) {
        return planMapper.queryBySourceGroupId(group.getId()).stream()
            .filter(p -> "PRE".equals(p.getExecutionScope()))
            .max(java.util.Comparator.comparing(com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionPlanDO::getId))
            .orElse(null);
    }

    public DmSqlExecutionPlanDO forRelease(DmProdReleaseStmtDO stmt) {
        return planMapper.queryByScopeKey(prodKey(stmt));
    }

    private String prodKey(DmProdReleaseStmtDO stmt) {
        return "PROD:" + stmt.getSourceStmtId() + ":" + stmt.getProdDsId() + ":"
            + UUID.nameUUIDFromBytes(stmt.getProdDbName().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public void bindGroup(DmExecAutoJobDO job, DmTicketDbStmtDO group, String uid) {
        DmSqlExecutionPlanDO plan = forGroup(group);
        if (plan == null || !Objects.equals(plan.getFullSql(), group.getSqlContent())) {
            throw invalid();
        }
        bind(job, plan, uid);
    }

    public boolean isUnitRelease(DmProdReleaseStmtDO stmt) {
        if (Integer.valueOf(2).equals(stmt.getExecutionModelVersion())) return true;
        DmTicketDbStmtDO source = ticketDal.stmtMapper().queryById(stmt.getSourceStmtId());
        return source != null && Integer.valueOf(2).equals(source.getExecutionModelVersion());
    }

    /** Release statements executed unit by unit: no gh-ost / DML batch manifest, so failures stay unit-revisable. */
    public boolean isUnitManagedRelease(DmProdReleaseStmtDO stmt) {
        return isUnitRelease(stmt) && releaseDal.segmentMapper().queryByReleaseStmtId(stmt.getId()).isEmpty();
    }

    /**
     * Pending units shown before the statement's first dispatch creates the durable plan. The
     * preview is a pure function of (data source, SQL) but parsing a long SQL is expensive and the
     * release-detail page polls, so results are kept in a small process-local LRU (see
     * {@link SqlUnitPreviewCache}). Cached view instances are read-only by construction.
     */
    public SqlExecutionViewVO previewRelease(DmProdReleaseStmtDO stmt) {
        String sql = stmt.getSqlContent();
        String hash = StringUtils.isNotBlank(stmt.getHash()) ? stmt.getHash() : GovSqlHashUtils.hash(sql);
        String key = stmt.getProdDsId() + ":" + hash;
        long now = System.currentTimeMillis();
        SqlExecutionViewVO cached = previewCache.get(key, now);
        int sqlChars = sql == null ? 0 : sql.length();
        if (cached != null) {
            log.info("[SqlUnitPreview] hit dsId={}, hash={}, len={}", stmt.getProdDsId(), shortHash(hash), sqlChars);
            return cached;
        }
        long start = System.currentTimeMillis();
        SqlExecutionViewVO view = stateService.preview("PROD", sql, parse(stmt.getProdDsId(), sql));
        long cost = System.currentTimeMillis() - start;
        previewCache.put(key, view, sqlChars, now);
        log.info("[SqlUnitPreview] miss dsId={}, hash={}, len={}, cost={}ms", stmt.getProdDsId(), shortHash(hash), sqlChars, cost);
        return view;
    }

    private static String shortHash(String hash) {
        return hash == null ? null : hash.substring(0, Math.min(12, hash.length()));
    }

    public void bindRelease(DmExecAutoJobDO job, DmProdReleaseStmtDO stmt, String uid) {
        DmSqlExecutionPlanDO plan = stateService.ensurePlan(prodKey(stmt), "PROD", stmt.getSourceStmtId(),
            stmt.getProdDsId(), stmt.getProdDbName(), stmt.getSqlContent(),
            parse(stmt.getProdDsId(), stmt.getSqlContent()), uid);
        bind(job, plan, uid);
    }

    private void bind(DmExecAutoJobDO job, DmSqlExecutionPlanDO plan, String uid) {
        job.getConfig().setExecutionModelVersion(2);
        job.getConfig().setEnableTransactional(false);
        job.getConfig().setErrorStrategy(com.clougence.clouddm.api.console.autoexec.ErrorStrategy.NONE);
        executionDal.autoJobMapper().updateById(job);
        stateService.beginAttempt(plan.getId(), job.getId(), uid);
    }

    public SqlUnitJobDTO prepare(DmExecAutoJobDO job, SessionContextDTO context) {
        DmSqlExecutionAttemptDO attempt = attemptMapper.queryByJobId(job.getId());
        DmSqlExecutionPlanDO plan = planMapper.selectById(attempt.getPlanId());
        SqlExecutionUnitPlan definition = JsonUtils.toObj(plan.getPlanJson(), SqlExecutionUnitPlan.class);
        SqlExecutionViewVO view = stateService.view(plan);
        var ds = dsDal.dsMapper().queryDsIdentityById(job.getDataSourceId());
        DataSourceConfig config = configService.fetchDsConfigFromExists(ds.getId());
        List<String> levels = new ArrayList<>(List.of(ds.getDsEnvId().toString(), ds.getId().toString()));
        levels.addAll(job.getLevels());
        Map<UmiTypes, Object> levelParams = configService.parseLevels(levels).levelsParam();
        AnalysisQueryOptions options = AnalysisQueryOptions.builder().currentUid(job.getUid()).dataSourceId(ds.getId())
            .levels(levelParams).skip(QueryAnalysisFeature.REWRITE).build();
        List<SqlUnitTaskDTO> units = new ArrayList<>();
        for (SqlExecutionUnit unit : definition.getUnits()) {
            // Successful units remain part of approval material but never reach the worker again.
            boolean locked = view.getUnits().stream().anyMatch(v -> unit.getUnitId().equals(v.getUnit().getUnitId())
                && ("SUCCESS".equals(v.getStatus()) || "SKIPPED_VERIFIED".equals(v.getStatus())));
            if (locked) continue;
            SqlUnitTaskDTO task = new SqlUnitTaskDTO();
            task.setUnitId(unit.getUnitId()); task.setUnitVersion(plan.getRevision());
            task.setAttemptId(attempt.getAttemptId()); task.setKind(unit.getKind());
            List<SqlUnitStatementDTO> statements = new ArrayList<>();
            List<SqlUnitTableDTO> tables = new ArrayList<>();
            for (SqlExecutionStatement statement : unit.getStatements()) {
                QueryRequest request = analyze(config, options, unit, statement);
                QueryRequest contextRequest = DmDsUtils.createRequestCtx(config);
                request.setResultConf(contextRequest.getResultConf());
                request.setDsId(ds.getId());
                request.setRequestTime(new Date());
                request.setQueryId(UUID.randomUUID().toString()); request.setRequester(Requester.TICKET);
                DmDsUtils.fillRequestConfig(List.of(request), ds.getId());
                // 查询结果要随工单回显，按展示上限多取一行用来判定是否被截断，没必要拉回几千行再丢掉。
                request.getResultConf().setFetchRecordCountLimit(SqlUnitStatementResultDTO.RESULT_ROW_LIMIT + 1L);
                SqlUnitStatementDTO item = new SqlUnitStatementDTO();
                item.setStatementOrder(statement.getStatementOrder()); item.setControl(statement.getControl()); item.setRequest(request);
                auditService.prepareAudit(ds.getId(), job.getUid(), request);
                statements.add(item);
                if (request.getRelations() != null) {
                    for (BehaviorRelation relation : request.getRelations()) {
                        BehaviorObject subject = relation.getSubject();
                        if (subject == null || subject.getObjectType() != TargetType.Table || relation.getAction() == BehaviorAction.READ) continue;
                        ObjectName name = subject.getObjectName();
                        if (name == null || StringUtils.isBlank(name.getObjectName())) throw invalid();
                        SqlUnitTableDTO table = new SqlUnitTableDTO();
                        String schema = name.getSchema();
                        if (StringUtils.isBlank(schema)) schema = name.getCatalog();
                        if (StringUtils.isBlank(schema)) schema = plan.getDbName();
                        table.setSchemaName(schema); table.setTableName(name.getObjectName()); tables.add(table);
                    }
                }
            }
            task.setStatements(statements); task.setTransactionalTables(tables); units.add(task);
        }
        SqlUnitJobDTO dto = new SqlUnitJobDTO();
        dto.setReleaseJob(job.getDependOnReleaseStmtId() != null);
        dto.setJobId(job.getId()); dto.setDsId(ds.getId()); dto.setAttemptId(attempt.getAttemptId());
        dto.setContextDTO(context); dto.setUnits(units); return dto;
    }

    private ErrorMessageException invalid() {
        return new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.GOV_EXECUTION_STATE_INVALID.name()));
    }

    /**
     * Statement analysis for one planned statement. A rejection is bound to the unit/statement it
     * belongs to: analysis runs before the unit is claimed and before the job leaves PACKAGING, so an
     * escaping exception used to strand the whole job at PENDING with every unit still PENDING — the
     * detail page could not tell which statement was the problem.
     */
    private QueryRequest analyze(DataSourceConfig config, AnalysisQueryOptions options,
                                 SqlExecutionUnit unit, SqlExecutionStatement statement) {
        try (StringReader reader = new StringReader(statement.getSql());
             Stream<QueryRequest> analyzed = analysisService.analysisRequestsStream(config, reader, List.of(), 1, 0, options)) {
            List<QueryRequest> requests = analyzed.toList();
            if (requests.size() != 1) throw invalid();
            return requests.get(0);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? invalid().getMessage() : e.getMessage();
            throw new SqlUnitPreparationException(unit.getUnitId(), statement.getStatementOrder(), message);
        }
    }
}
