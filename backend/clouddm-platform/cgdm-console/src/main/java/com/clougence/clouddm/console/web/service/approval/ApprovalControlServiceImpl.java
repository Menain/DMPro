/*
 * Copyright 2026 杭州城北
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
package com.clougence.clouddm.console.web.service.approval;

import static com.clougence.clouddm.console.web.util.RdpTimeUtil.getDateTimeOfTimestamp;

import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.analysis.AnalysisRuleOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.ApprovalService;
import com.clougence.clouddm.console.web.component.approval.ApprovalStateService;
import com.clougence.clouddm.console.web.component.approval.impl.ApprovalProviderServiceImpl;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalAnalysisStateMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalExecutionStateMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalStageMO;
import com.clougence.clouddm.console.web.component.approval.schedule.ApprovalTaskScheduler;
import com.clougence.clouddm.console.web.component.auth.DmAuthServiceForManage;
import com.clougence.clouddm.console.web.component.detectrule.SecRulesCheckResult;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.model.AutoExecCreateMO;
import com.clougence.clouddm.console.web.component.governance.ImpactScope;
import com.clougence.clouddm.console.web.constants.DmConfirmActionType;
import com.clougence.clouddm.console.web.constants.RdpTicketProcessActivityStatus;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nDmMsgKeys;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpLabelKeys;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpMsgKeys;
import com.clougence.clouddm.console.web.model.fo.ticket.*;
import com.clougence.clouddm.console.web.model.vo.DmBizLogVO;
import com.clougence.clouddm.console.web.model.vo.DmPageVO;
import com.clougence.clouddm.console.web.model.vo.RdpApproTemplateVO;
import com.clougence.clouddm.console.web.model.vo.envparam.DmEnvParamTicketDesVO;
import com.clougence.clouddm.console.web.model.vo.ticket.*;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.console.web.service.upload.impl.SqlFilePreviewReader;
import com.clougence.clouddm.console.web.util.DmConvertUtils;
import com.clougence.clouddm.console.web.util.DmTeamUtils;
import com.clougence.clouddm.console.web.util.RdpConvertUtils;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.access.entry.DsCacheEntry;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.platform.dal.model.auth.*;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbServiceDO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.execution.AutoExecType;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoTaskDO;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.clouddm.platform.dal.model.monitor.DmMonBizLogDO;
import com.clougence.clouddm.platform.dal.model.monitor.LogDependBizType;
import com.clougence.clouddm.platform.dal.model.secrule.WarnLevel;
import com.clougence.clouddm.platform.dal.model.system.DmSysAttachmentDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvParamDO;
import com.clougence.clouddm.platform.dal.util.PageUtils;
import com.clougence.clouddm.sdk.approval.ApprovalUrl;
import com.clougence.clouddm.sdk.model.env.EnvParamKeys;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiErrorType;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.clouddm.sdk.security.auth.AuthInfo;
import com.clougence.clouddm.sdk.security.auth.AuthKind;
import com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel;
import com.clougence.clouddm.sdk.security.auth.def.SecRoleAuthLabel;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;
import com.clougence.rdp.service.model.EnvTicketMO;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.utils.CollectionUtils;
import com.clougence.utils.JsonUtils;
import com.clougence.utils.StringUtils;
import com.clougence.utils.format.DateFormatType;
import com.clougence.utils.future.CgFuture;
import com.fasterxml.jackson.core.type.TypeReference;

import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

/**
 * @author Ekko
 * @date 2024/5/7 15:37
 */
@Service
@Slf4j
public class ApprovalControlServiceImpl implements ApprovalControlService {

    private static final int            AUTO_EXEC_TASK_SQL_SUMMARY_LENGTH = 200;
    private static final String         SYSTEM_OPERATOR                    = "SYSTEM";
    // B7 N0 (PROD_DML human-confirm chain → v2 per-group jobs): v2 ticket-type discriminator
    // (per-class constant pattern, mirrors GovLedgerServiceImpl/ProdReleaseServiceImpl) and the
    // group exec_status values used by the dispatch filter (mirrors systemAutoConfirmForV2).
    private static final String         TICKET_TYPE_PROD_DML               = "PROD_DML";
    private static final String         EXEC_STATUS_PENDING                = "PENDING";
    private static final String         EXEC_STATUS_FAILED                 = "FAILED";
    // C10 (design D7): operationUri of the legacy-create ROLLBACK_MATERIAL audit row — the real
    // console endpoint (ApprovalController @RequestMapping), so the sink's channel inference
    // yields the truthful CONSOLE arrival plane.
    private static final String         ROLLBACK_MATERIAL_CREATE_URI       = "/api/entry/approval/create";

    @Resource
    private ProjectOwnershipService ownershipService;

    @Resource
    private SystemDal                   systemDal;
    @Resource
    private MonitorDal                  monitorDal;
    @Resource
    private ExecutionDal                executionDal;
    @Resource
    private DataSourceDal               datasourceDal;
    @Resource
    private AuthDal                     authDal;
    @Resource
    private ApprovalDal                 approvalDal;
    @Resource
    private DbPairDal                  dbPairDal;
    @Resource
    private ObjectCacheDao              objectCacheDao;
    @Resource
    private QueryAnalysisService        queryAnalysisService;
    @Resource
    private DmDsConfigService           dmDsConfigService;
    @Resource
    private NamingDao                   namingDao;
    @Resource
    private DmAuthServiceForManage      authServiceForManage;
    @Resource
    private com.clougence.clouddm.console.web.component.auth.DmResAuthService dmResAuthService;
    @Resource
    private DmEnvParamService           dmEnvParamService;
    @Resource
    private AutoExecService             autoExecService;
    @Resource
    private AsyncTaskWithResultService  asyncTaskWithResultService;
    @Resource
    private ApprovalFlowService         approvalFlowService;
    @Resource
    private ApprovalService             approvalService;
    @Resource
    private ApprovalStateService        approvalStateService;
    @Resource
    private TicketDbStmtDal             ticketDbStmtDal;
    @Resource
    private ProdReleaseDal              prodReleaseDal;
    @Resource
    private ApprovalProviderServiceImpl approvalProviderService;
    @Resource
    private ApprovalTaskScheduler       approvalTaskScheduler;
    @Resource
    private PlatformTransactionManager  txManager;
    @Resource
    private com.clougence.clouddm.console.web.service.governance.GovExecutionGuardService govExecutionGuardService;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.RollbackSqlGenerator rollbackSqlGenerator;
    @Resource
    private com.clougence.clouddm.console.web.component.governance.RiskAssessmentService riskAssessmentService;
    // C10 (task 10-14, design D7): the ROLLBACK_MATERIAL trail of the legacy create write point.
    // Plain injection (the GovTicketV2ServiceImpl precedent — RdpOpAuditServiceImpl only reaches
    // Dals, no back-reference into the approval layer → no cycle, no @Lazy needed).
    @Resource
    private com.clougence.rdp.service.RdpOpAuditService rdpOpAuditService;
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.service.governance.ProdReleaseService prodReleaseService;
    // @Lazy: B7 N0 — pre-before schema snapshot capture on the v2 per-group confirm dispatch
    //   (mirrors systemAutoAdvance/retryGroup/resubmit loops); governance-component back-reach
    //   in this hub service → safe-side proxy injection (iron rule).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.SchemaSnapshotService schemaSnapshotService;
    // @Lazy: B7 N1b — the shared V2GroupDispatch decision order (segments → flags → legacy) on
    //   the confirm chain: a DML_BATCH-segmented PROD_DML group dispatches through the segment
    //   orchestrator; the orchestrator lazy-reaches the service layer back → safe-side proxy
    //   injection (governance component iron rule).
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.component.governance.TicketSegmentService ticketSegmentService;
    @org.springframework.context.annotation.Lazy
    @Resource
    private com.clougence.clouddm.console.web.service.govticket.GovTicketV2Service govTicketV2Service;

    //
    // ticket list
    //

    @Override
    public DmPageVO<RdpTicketBasicVO> queryTicketListByPage(String puid, RdpListTicketFO fo) {
        IPage<DmApprovalDO> tickets;
        switch (fo.getTicketListType()) {
            case SELF_CREATE: {
                tickets = getUserCreatedTicketsByPage(fo, puid);
                break;
            }
            case WAIT_SELF_PROCESS: {
                tickets = getCanConfirmTicketsByPage(fo);
                break;
            }
            case ALL: {
                tickets = getAllTicketsByPage(fo, puid);
                break;
            }
            default:
                throw new IllegalArgumentException("Unsupported list type " + fo.getTicketListType());
        }
        return convertAndFillExtraInfo(tickets);
    }

    private IPage<DmApprovalDO> getUserCreatedTicketsByPage(RdpListTicketFO fo, String puid) {
        Page<?> page = PageUtils.startPage(fo.getPage());
        DmAuthUserDO userDO = this.authDal.userMapper().queryByUid(fo.getUid());
        ArgApprovalQueryObj queryParams = ArgApprovalQueryObj.builder()
            .ownershipTicketIds(ownershipService.candidateTicketIds(fo))
            .ticketStatus(fo.getTicketStatus())
            .uids(Collections.singletonList(String.valueOf(userDO.getUid())))
            .ticketTitleName(fo.getTicketTitleName())
            .ticketDescription(fo.getTicketDescription())
            .ticketContent(fo.getTicketContent())
            .ticketId(fo.getTicketId())
            .ticketBizId(fo.getTicketBizId())
            .startTime(getDateTimeOfTimestamp(fo.getStartTimeMs()))
            .endTime(getDateTimeOfTimestamp(fo.getEndTimeMs()))
            .build();
        return this.approvalDal.approvalMapper().listTicketByConditionAndPage(page, queryParams, puid);
    }

    private IPage<DmApprovalDO> getCanConfirmTicketsByPage(RdpListTicketFO fo) {
        Page<?> page = PageUtils.startPage(fo.getPage());
        ArgApprovalQueryObj queryParams = ArgApprovalQueryObj.builder()
            .ownershipTicketIds(ownershipService.candidateTicketIds(fo))
            .ticketStatus(fo.getTicketStatus())
            .ticketTitleName(fo.getTicketTitleName())
            .ticketDescription(fo.getTicketDescription())
            .ticketContent(fo.getTicketContent())
            .ticketId(fo.getTicketId())
            .ticketBizId(fo.getTicketBizId())
            .startTime(getDateTimeOfTimestamp(fo.getStartTimeMs()))
            .endTime(getDateTimeOfTimestamp(fo.getEndTimeMs()))
            .approvalPersonUid(fo.getUid())
            .build();
        return this.approvalDal.approvalMapper().listConfirmTicketByConditionAndPage(page, queryParams);
    }

    private IPage<DmApprovalDO> getAllTicketsByPage(RdpListTicketFO fo, String puid) {
        Page<?> page = PageUtils.startPage(fo.getPage());
        ArgApprovalQueryObj queryParams = ArgApprovalQueryObj.builder()
            .ownershipTicketIds(ownershipService.candidateTicketIds(fo))
            .ticketStatus(fo.getTicketStatus())
            .ticketTitleName(fo.getTicketTitleName())
            .ticketDescription(fo.getTicketDescription())
            .ticketContent(fo.getTicketContent())
            .ticketId(fo.getTicketId())
            .ticketBizId(fo.getTicketBizId())
            .startTime(getDateTimeOfTimestamp(fo.getStartTimeMs()))
            .endTime(getDateTimeOfTimestamp(fo.getEndTimeMs()))
            .build();

        return this.approvalDal.approvalMapper().listTicketByConditionAndPage(page, queryParams, puid);
    }

    private DmPageVO<RdpTicketBasicVO> convertAndFillExtraInfo(IPage<DmApprovalDO> tickets) {
        DmPageVO<RdpTicketBasicVO> results = new DmPageVO<>(tickets);
        List<DmApprovalDO> records = tickets.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return results;
        }

        List<String> uids = records.stream().map(DmApprovalDO::getOwnerUid).collect(Collectors.toCollection(ArrayList::new));
        List<DmAuthUserDO> users = this.authDal.userMapper().listByUids(uids);
        Map<String, DmAuthUserDO> userMap = users.stream().collect(Collectors.toMap(DmAuthUserDO::getUid, u -> u));
        Map<Long, DmAuthUserDO> ticketUserMap = new HashMap<>();
        for (DmApprovalDO ticketDO : records) {
            ticketUserMap.put(ticketDO.getId(), userMap.get(ticketDO.getOwnerUid()));
        }

        Set<Long> dsIds = records.stream().map(DmApprovalDO::getBindDsId).collect(Collectors.toSet());
        List<DmDsDO> dsList = this.datasourceDal.dsMapper().listByIdsIncludeDeleted(dsIds);
        Map<Long, DmDsDO> ticketDsMap = new HashMap<>();
        for (DmDsDO ds : dsList) {
            ticketDsMap.put(ds.getId(), ds);
        }

        Collection<Long> envIds = dsList.stream().map(DmDsDO::getDsEnvId).collect(Collectors.toSet());
        if (!envIds.isEmpty()) {
            List<DmSysEnvDO> envs = this.systemDal.envMapper().selectBatchIds(envIds);
            Map<Long, DmSysEnvDO> envMap = new HashMap<>();
            for (DmSysEnvDO env : envs) {
                envMap.put(env.getId(), env);
            }
            ticketDsMap.forEach((key, dsDo) -> dsDo.setDsEnvDO(envMap.get(dsDo.getDsEnvId())));
        }

        List<RdpTicketBasicVO> vos = new ArrayList<>();
        for (DmApprovalDO tdo : records) {
            RdpTicketBasicVO t;
            if (tdo.getApproBiz() == ApprovalBiz.DM_QUERY || tdo.getApproBiz() == ApprovalBiz.DM_CHANGE) {
                DmDsDO dsDO = ticketDsMap.get(tdo.getBindDsId());
                if (dsDO == null) {
                    String resourceName = StringUtils.substringBefore(StringUtils.trimStart(tdo.getTargetInfo(), '/'), "/");
                    if (StringUtils.isBlank(resourceName)) {
                        resourceName = String.valueOf(tdo.getBindDsId());
                    }
                    t = RdpConvertUtils.convertToTicketBasicVO(tdo, "DataBase", ticketUserMap.get(tdo.getId()));
                    t.setResourceName(resourceName);
                    t.setResourceDesc(resourceName);
                    vos.add(t);
                    continue;
                }
                t = RdpConvertUtils.convertToTicketBasicVO(tdo, dsDO.getDataSourceType().getTypeName(), ticketUserMap.get(tdo.getId()));
                t.setResourceName(dsDO.getInstanceId());
                if (StringUtils.isBlank(dsDO.getInstanceDesc())) {
                    t.setResourceDesc(dsDO.getInstanceId());
                } else {
                    t.setResourceDesc(dsDO.getInstanceDesc());
                }
            } else {
                t = RdpConvertUtils.convertToTicketBasicVO(tdo, tdo.getApproBiz().name(), ticketUserMap.get(tdo.getId()));
            }
            vos.add(t);
        }

        fillServiceNames(records, vos);

        vos.sort((o1, o2) -> -o1.getGmtCreate().compareTo(o2.getGmtCreate()));

        results.setRecords(vos);
        return results;
    }

    private void fillServiceNames(List<DmApprovalDO> records, List<RdpTicketBasicVO> vos) {
        Map<Long, String> serviceNameCache = new HashMap<>();
        for (int i = 0; i < records.size(); i++) {
            DmApprovalDO tdo = records.get(i);
            RdpTicketBasicVO vo = vos.get(i);
            ownershipService.project(tdo, vo);
            if (vo.getTicketType() == null || vo.getTicketType().isEmpty()) {
                continue;
            }
            try {
                ApprovalMO mo = JsonUtils.toObj(tdo.getTicketInfo(), ApprovalMO.class);
                if (mo == null || mo.getServiceId() == null) {
                    continue;
                }
                Long serviceId = mo.getServiceId();
                String serviceName;
                if (!serviceNameCache.containsKey(serviceId)) {
                    DmDbServiceDO svc = dbPairDal.serviceMapper().selectById(serviceId);
                    serviceName = svc != null ? svc.getServiceName() : null;
                    serviceNameCache.put(serviceId, serviceName);
                } else {
                    serviceName = serviceNameCache.get(serviceId);
                }
                vo.setServiceName(serviceName);
            } catch (Exception ignored) {
                // ticketInfo is not a v2 governance ticket or serviceId missing
            }
        }
    }

    @Override
    public RdpTicketBaseInfoVO queryTicketBaseInfo(String puid, String uid, RdpQueryTicketDetailFO fo) {
        DmApprovalDO cachedTicketDO = this.approvalDal.approvalMapper().queryById(fo.getTicketId());
        if (cachedTicketDO != null &&   //
            fo.isRefreshCache() &&      //
            cachedTicketDO.getApproType() != ApprovalType.Internal &&//
            cachedTicketDO.getApproType() != ApprovalType.External &&//
            cachedTicketDO.getTicketStatus() == ApprovalStatus.WAIT_APPROVAL) {

            CgFuture<Boolean> cgFuture = this.asyncTaskWithResultService.submitTask(        //
                    TaskType.getKey(TaskType.APPROVAL_LAST_STATUS, cachedTicketDO.getId()), //
                    () -> refreshCache(cachedTicketDO));

            try {
                cgFuture.get(2, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                log.error("call " + cachedTicketDO.getApproType() + " api failed", e);
            }
        }

        //
        DmApprovalDO approvalDO = checkTicket(fo.getTicketId());
        RdpTicketBaseInfoVO vo = new RdpTicketBaseInfoVO();
        vo.setId(approvalDO.getId());
        vo.setBizId(approvalDO.getBizId());
        vo.setGmtCreate(DateFormatType.s_yyyyMMdd_HHmmss.format(approvalDO.getGmtCreate()));
        vo.setGmtModified(DateFormatType.s_yyyyMMdd_HHmmss.format(approvalDO.getGmtModified()));
        vo.setDataSourceId(approvalDO.getBindDsId());
        vo.setTargetInfo(approvalDO.getTargetInfo());
        if (approvalDO.getBindDsId() != null) {
            DmDsDO dsDO = this.datasourceDal.dsMapper().queryDsIdentityById(approvalDO.getBindDsId());
            if (dsDO != null) {
                vo.setDataSourceType(dsDO.getDataSourceType());
                vo.setDataSourceInstName(dsDO.getInstanceId());
                if (StringUtils.isBlank(dsDO.getInstanceDesc())) {
                    vo.setDataSourceDesc(dsDO.getInstanceId());
                } else {
                    vo.setDataSourceDesc(dsDO.getInstanceDesc());
                }
            } else {
                String dataSourceInstName = StringUtils.substringBefore(StringUtils.trimStart(approvalDO.getTargetInfo(), '/'), "/");
                if (StringUtils.isBlank(dataSourceInstName)) {
                    dataSourceInstName = String.valueOf(approvalDO.getBindDsId());
                }
                vo.setDataSourceInstName(dataSourceInstName);
                vo.setDataSourceDesc(dataSourceInstName);
            }
        }
        vo.setApproType(approvalDO.getApproType());
        vo.setApproBiz(approvalDO.getApproBiz());
        vo.setApproIdentity(approvalDO.getApproIdentity());
        // DingTalk bridge outbound passthrough (task 10-09, additive): NULL for every non-External
        // row by construction — only External rows ever transition out of NULL (design §3.1)
        vo.setOutboundStatus(approvalDO.getOutboundStatus());
        vo.setOutboundError(approvalDO.getOutboundError());
        vo.setApproTemplateName(approvalDO.getApproTemplateName());
        vo.setDescription(approvalDO.getDescription());
        ownershipService.project(approvalDO, vo);
        vo.setStatusMessage(approvalDO.getStatusMessage());
        vo.setTicketTitle(approvalDO.getTicketTitle());
        vo.setDsEnvName(approvalDO.getEnvName());
        ApprovalStatus ticketStatus = approvalDO.getTicketStatus();
        vo.setTicketStatus(ticketStatus);

        // v2 governance ticket: parse ticketType and serviceName from ticketInfo
        if (StringUtils.isNotBlank(approvalDO.getTicketInfo())) {
            try {
                ApprovalMO mo = JsonUtils.toObj(approvalDO.getTicketInfo(), ApprovalMO.class);
                if (mo != null) {
                    vo.setTicketType(mo.getTicketType());
                    if (mo.getServiceId() != null) {
                        DmDbServiceDO svc = dbPairDal.serviceMapper().selectById(mo.getServiceId());
                        if (svc != null) {
                            vo.setServiceName(svc.getServiceName());
                        }
                    }
                    vo.setReleaseId(mo.getReleaseId());
                    vo.setReleaseNo(mo.getReleaseNo());
                }
            } catch (Exception ignored) {
                // ticketInfo is not a v2 governance ticket
            }
        }

        List<DmApprovalProcessDO> processDOS = this.approvalDal.processMapper().listByTicketId(approvalDO.getId());
        List<RdpTicketProcessVO> processVOS = processDOS.stream().map(RdpConvertUtils::convertToTicketProcessVO).collect(Collectors.toList());
        List<DmApprovalPersonDO> persons = this.approvalDal.personMapper().queryByTicketBzId(approvalDO.getBizId());

        List<String> approvalPersonList = new ArrayList<>();
        persons.forEach(person -> approvalPersonList.add(person.getPersonUid()));

        //
        boolean isPrimary = uid.equals(puid);
        boolean isOwn = uid.equals(approvalDO.getOwnerUid());
        switch (ticketStatus) {
            case PRE_INIT_WAIT:
            case PRE_INIT_RUN:
            case WAIT_CONFIRM:
            case WAIT_APPROVAL: {
                if (isPrimary || isOwn) {
                    vo.setCanClose(true);
                }
                break;
            }
            default:
                break;
        }
        if (ticketStatus == ApprovalStatus.WAIT_CONFIRM) {
            // Mirror the two layers the confirm endpoint enforces: the controller needs
            // RDP_WORKER_ORDER_EXECUTE, and the service needs the owner/maintainer/ticket-path
            // authority (checkOperationEnableWithResult). A DBA who is authorized by both must
            // keep the button even when they are not in the approval-person list.
            boolean allowed = roleHasAuthLabel(uid, SecRoleAuthLabel.RDP_WORKER_ORDER_EXECUTE)
                              && checkOperationEnableWithResult(approvalDO, uid);
            if (allowed) {
                vo.setCanExecute(true);
            }
        }
        if (approvalDO.getApproType() == ApprovalType.Internal && ticketStatus == ApprovalStatus.WAIT_APPROVAL) {
            // approvalTicket only accepts a uid from the person list; the controller additionally
            // requires RDP_WORKER_ORDER_APPROVE. Keep the detail flag on the same intersection.
            boolean allowed = approvalPersonList.contains(uid)
                              && roleHasAuthLabel(uid, SecRoleAuthLabel.RDP_WORKER_ORDER_APPROVE);
            if (allowed) {
                vo.setCanApproval(true);
            }
        }

        String ticketFinishTime = DateFormatType.s_yyyyMMdd_HHmmss.format(approvalDO.getFinishTime());
        vo.setFinishTime(ticketFinishTime);
        if (StringUtils.isNotEmpty(ticketFinishTime)) {
            // Fill historical execution records created before finish_time was persisted.
            processVOS.stream()
                .filter(processVO -> processVO.getTicketStage() == ApprovalStage.EXECUTION)
                .filter(processVO -> processVO.getTicketProcessStatus() == ApprovalProcessStatus.FINISH)
                .filter(processVO -> StringUtils.isEmpty(processVO.getFinishTime()))
                .forEach(processVO -> processVO.setFinishTime(ticketFinishTime));
        }
        vo.setTicketProcessVOList(processVOS);
        DmAuthUserDO userByUid = this.authDal.userMapper().queryByUid(approvalDO.getOwnerUid());
        if (userByUid == null) {
            vo.setUserName(approvalDO.getOwnerUid() + "(" + DmI18nUtils.getMessage(I18nRdpMsgKeys.USER_NOT_EXIST_ERROR.name()) + ")");
        } else {
            vo.setUserName(userByUid.getUsername());
        }

        vo.setApproComment(approvalDO.getApproComment());
        List<DmApprovalProcessActivityDO> activities = this.approvalDal.activityMapper().queryByTicketId(approvalDO.getId());
        for (RdpTicketProcessVO processVO : vo.getTicketProcessVOList()) {
            List<RdpTicketActivityVO> vos;
            if (processVO.getTicketStage() == ApprovalStage.EXPLAIN) {
                vos = this.convertAnalysisActivities(processVO, activities);
            } else if (processVO.getTicketStage() == ApprovalStage.EXECUTION) {
                List<DmExecAutoJobDO> execJobs = this.resolveExecutionJobs(approvalDO);
                vos = this.convertExecutionActivities(processVO, activities,
                    this.resolveExecutionOperatorsFromJobs(execJobs), execJobs);
            } else if (approvalDO.getApproType() != ApprovalType.Internal && processVO.getTicketProcessStatus() != ApprovalProcessStatus.FAIL) {
                vos = this.convertApprovalActivities(processVO, activities);
            } else {
                continue;
            }
            if (!vos.isEmpty()) {
                processVO.setActivityList(vos);
                processVO.setHasActivity(true);
            }
        }

        if (approvalDO.getApproType() != ApprovalType.Internal) {
            String approvalUrl = approvalDO.getApprovalUrl();
            if (StringUtils.isNotEmpty(approvalUrl)) {
                ApprovalUrl urlDTO = JsonUtils.toObj(approvalUrl, ApprovalUrl.class);
                vo.setPcUrl(urlDTO.getPcUrl());
                vo.setMobileUrl(urlDTO.getMobileUrl());
            }
        } else {
            String internalTemplateName = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_INTERNAL_TEMPLATE.name());
            vo.setApproTemplateName(internalTemplateName);
            vo.setApproTypeName(internalTemplateName);
        }

        return vo;
    }

    private List<RdpTicketActivityVO> convertAnalysisActivities(RdpTicketProcessVO processVO, List<DmApprovalProcessActivityDO> activities) {
        List<RdpTicketActivityVO> vos = new ArrayList<>();
        for (DmApprovalProcessActivityDO activity : activities) {
            if (ApprovalAnalysisStateMO.TYPE_SQL_RECOGNITION.equals(activity.getActivityId())) {
                continue;
            }
            if (activity.getProcessId().equals(processVO.getTicketProcessId()) && StringUtils.isNotBlank(activity.getContext())) {
                ApprovalAnalysisStateMO state = JsonUtils.toObj(activity.getContext(), ApprovalAnalysisStateMO.class);
                RdpTicketActivityVO vo = RdpConvertUtils.convertToAnalysisActivityVO(state);
                if (vo.getDisplayOrder() == null) {
                    vo.setDisplayOrder(activity.getOrderNumber());
                }
                vos.add(vo);
            }
        }
        return vos;
    }

    private List<RdpTicketActivityVO> convertExecutionActivities(RdpTicketProcessVO processVO, List<DmApprovalProcessActivityDO> activities,
                                                                 List<String> executionOperators, List<DmExecAutoJobDO> execJobs) {
        Map<String, Long> derivedFinish = deriveLegacyStepFinishTimes(processVO, activities, execJobs);
        List<RdpTicketActivityVO> vos = new ArrayList<>();
        for (DmApprovalProcessActivityDO activity : activities) {
            if (!activity.getProcessId().equals(processVO.getTicketProcessId()) || !ApprovalExecutionStateMO.isExecutionType(activity.getActivityId())
                || StringUtils.isBlank(activity.getContext())) {
                continue;
            }
            ApprovalExecutionStateMO state = JsonUtils.toObj(activity.getContext(), ApprovalExecutionStateMO.class);
            Long derived = derivedFinish.get(state.getExecutionType());
            if (derived != null) {
                state.setFinishTimeUtc(derived);
            }
            RdpTicketActivityVO vo = RdpConvertUtils.convertToExecutionActivityVO(state);
            if (vo.getDisplayOrder() == null) {
                vo.setDisplayOrder(activity.getOrderNumber());
            }
            normalizeStaleExecutionStatus(processVO, vo);
            if (!executionOperators.isEmpty()) {
                vo.setApprovalUserList(executionOperators);
            }
            vos.add(vo);
        }
        vos.sort(Comparator.comparing(RdpTicketActivityVO::getDisplayOrder, Comparator.nullsLast(Integer::compareTo)));
        return vos;
    }

    /**
     * Tickets completed/failed before the v2 lifecycle termination fix still carry stale
     * PREPARATION=RUNNING / DISPATCH=INIT rows: once the execution process itself is terminal,
     * present those rows as terminal too (the process status is the authoritative fact).
     */
    private static void normalizeStaleExecutionStatus(RdpTicketProcessVO processVO, RdpTicketActivityVO vo) {
        boolean terminal = vo.getActivityStatus() == RdpTicketProcessActivityStatus.COMPLETED
            || vo.getActivityStatus() == RdpTicketProcessActivityStatus.REFUSE
            || vo.getActivityStatus() == RdpTicketProcessActivityStatus.CANCELED;
        if (terminal) {
            return;
        }
        if (processVO.getTicketProcessStatus() == ApprovalProcessStatus.FINISH) {
            vo.setActivityStatus(RdpTicketProcessActivityStatus.COMPLETED);
            if (vo.getFinishTime() == null) {
                vo.setFinishTime(processVO.getFinishTime());
            }
        } else if (processVO.getTicketProcessStatus() == ApprovalProcessStatus.FAIL) {
            vo.setActivityStatus(RdpTicketProcessActivityStatus.CANCELED);
            if (vo.getFinishTime() == null) {
                vo.setFinishTime(processVO.getFinishTime());
            }
        }
    }

    /**
     * The jobs that actually executed the ticket: the legacy single job (dependOnBizId) or
     * the v2 per-group jobs (dependOnGroupId). Shared by operator resolution and the
     * legacy step-finish-time derivation below.
     */
    private List<DmExecAutoJobDO> resolveExecutionJobs(DmApprovalDO approvalDO) {
        List<DmExecAutoJobDO> jobs = new ArrayList<>();
        if (approvalDO.getApproBiz() == ApprovalBiz.DM_PROD_RELEASE) {
            ApprovalMO info = JsonUtils.toObj(approvalDO.getTicketInfo(), ApprovalMO.class);
            if (info != null && info.getReleaseId() != null) {
                for (var stmt : prodReleaseDal.stmtMapper().queryByReleaseId(info.getReleaseId())) {
                    var job = executionDal.autoJobMapper().queryByDependOnReleaseStmtId(stmt.getId());
                    if (job != null) jobs.add(job);
                }
            }
            return jobs;
        }
        DmExecAutoJobDO legacyJob = this.executionDal.autoJobMapper().queryByDependOnBizId(approvalDO.getBizId());
        if (legacyJob != null) {
            jobs.add(legacyJob);
        }
        for (DmTicketDbStmtDO group : this.ticketDbStmtDal.stmtMapper().queryByTicketId(approvalDO.getId())) {
            DmExecAutoJobDO groupJob = this.executionDal.autoJobMapper().queryByDependOnGroupId(group.getId());
            if (groupJob != null) {
                jobs.add(groupJob);
            }
        }
        return jobs;
    }

    /**
     * Who actually executed the ticket. Uids are resolved to usernames; unknown uids
     * (e.g. SYSTEM) pass through.
     */
    private List<String> resolveExecutionOperatorsFromJobs(List<DmExecAutoJobDO> jobs) {
        Set<String> operators = new LinkedHashSet<>();
        for (DmExecAutoJobDO job : jobs) {
            if (StringUtils.isBlank(job.getUid())) {
                continue;
            }
            DmAuthUserDO user = this.authDal.userMapper().queryByUid(job.getUid());
            operators.add(user == null ? job.getUid() : user.getUsername());
        }
        return new ArrayList<>(operators);
    }

    /**
     * Step-times fix (2026-09-12): tickets completed before the v2 per-step hooks carry a
     * degenerate bulk stamp — PREPARATION/DISPATCH/RUNNING all finished at the terminal
     * moment by completeExecution. For a terminal process whose three finish times are
     * identical, re-derive per-step finish times from the job timeline: v2 dispatch is
     * synchronous with job creation (min gmt_create closes PREPARATION and DISPATCH), and
     * max end_time is the true execution end. Post-fix tickets have genuine per-step
     * stamps (prep != running) and are left untouched.
     */
    private static Map<String, Long> deriveLegacyStepFinishTimes(RdpTicketProcessVO processVO,
                                                                  List<DmApprovalProcessActivityDO> activities,
                                                                  List<DmExecAutoJobDO> jobs) {
        Map<String, Long> derived = new HashMap<>();
        if (processVO.getTicketProcessStatus() != ApprovalProcessStatus.FINISH
            && processVO.getTicketProcessStatus() != ApprovalProcessStatus.FAIL) {
            return derived;
        }
        Map<String, Long> finish = new HashMap<>();
        for (DmApprovalProcessActivityDO activity : activities) {
            if (!activity.getProcessId().equals(processVO.getTicketProcessId())
                || !ApprovalExecutionStateMO.isExecutionType(activity.getActivityId())
                || StringUtils.isBlank(activity.getContext())) {
                continue;
            }
            ApprovalExecutionStateMO state = JsonUtils.toObj(activity.getContext(), ApprovalExecutionStateMO.class);
            if (state != null && state.getFinishTimeUtc() != null) {
                finish.put(state.getExecutionType(), state.getFinishTimeUtc());
            }
        }
        Long prep = finish.get(ApprovalExecutionStateMO.TYPE_PREPARATION);
        Long disp = finish.get(ApprovalExecutionStateMO.TYPE_DISPATCH);
        Long run = finish.get(ApprovalExecutionStateMO.TYPE_RUNNING);
        if (prep == null || disp == null || run == null || !prep.equals(disp) || !disp.equals(run)) {
            return derived; // genuine per-step stamps — nothing to derive
        }
        Long dispatchedAt = null;
        Long finishedAt = null;
        for (DmExecAutoJobDO job : jobs) {
            if (job.getGmtCreate() != null && (dispatchedAt == null || job.getGmtCreate().getTime() < dispatchedAt)) {
                dispatchedAt = job.getGmtCreate().getTime();
            }
            if (job.getEndTime() != null && (finishedAt == null || job.getEndTime().getTime() > finishedAt)) {
                finishedAt = job.getEndTime().getTime();
            }
        }
        if (dispatchedAt == null) {
            return derived;
        }
        derived.put(ApprovalExecutionStateMO.TYPE_PREPARATION, dispatchedAt);
        derived.put(ApprovalExecutionStateMO.TYPE_DISPATCH, dispatchedAt);
        if (finishedAt != null) {
            derived.put(ApprovalExecutionStateMO.TYPE_RUNNING, finishedAt);
        }
        return derived;
    }

    private List<RdpTicketActivityVO> convertApprovalActivities(RdpTicketProcessVO processVO, List<DmApprovalProcessActivityDO> activities) {
        List<RdpTicketActivityVO> vos = new ArrayList<>();
        for (DmApprovalProcessActivityDO activity : activities) {
            if (activity.getProcessId().equals(processVO.getTicketProcessId())) {
                vos.addAll(RdpConvertUtils.convertToTicketActivityVO(processVO.getTicketProcessStatus(), activity));
            }
        }
        vos.sort((a, b) -> {
            if (a.getFinishTime() == null && b.getFinishTime() != null) {
                return 1;
            } else if (a.getFinishTime() != null) {
                if (b.getFinishTime() == null) {
                    return -1;
                }
                return a.getFinishTime().compareTo(b.getFinishTime());
            } else if (a.getStartTime() != null && b.getStartTime() != null) {
                return a.getStartTime().compareTo(b.getStartTime());
            } else {
                return 0;
            }
        });
        return vos;
    }

    @Override
    public DmQueryTicketVO queryTicketDetail(String puid, DmQueryTicketDetailFO fo) {
        DmApprovalDO ticketDO = this.checkTicket(fo.getTicketId());
        if (ticketDO.getApproBiz() == null) {
            return null;
        }
        switch (ticketDO.getApproBiz()) {
            case DM_QUERY:
            case DM_CHANGE:
                break;
            default:
                return null;
        }

        DmApprovalDO approvalDO = this.approvalDal.approvalMapper().queryByBizIdWithoutRawSql(ticketDO.getBizId());
        if (approvalDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_NOT_FOUND_ERROR.name()));
        }

        // key is ticket id
        DmQueryTicketVO vo = new DmQueryTicketVO();
        vo.setContentType(approvalDO.getContentType());
        if (approvalDO.getContentType() == SqlContentType.ATTACHMENT) {
            DmSysAttachmentDO attachment = this.systemDal.attachmentMapper().selectConfirmedByApprovalId(approvalDO.getId());
            if (attachment != null) {
                vo.setAttachmentId(attachment.getId());
                vo.setAttachmentFileName(attachment.getFileName());
                vo.setAttachmentFileSize(attachment.getFileSize());
            }
        }

        vo.setRollBackSql(approvalDO.getRollBackSql());
        vo.setExpectedAffectedRows(approvalDO.getExpectedAffectedRows());
        this.fillAnalysisDetail(vo, approvalDO.getId());

        Boolean rollBackSqlGenerated = null;
        if (StringUtils.isNotEmpty(approvalDO.getTicketInfo())) {
            ApprovalMO ticketInfo = JsonUtils.toObj(approvalDO.getTicketInfo(), ApprovalMO.class);
            String message = ticketInfo.getMessage();
            vo.setTicketMessage(message);
            vo.setAutoExec(ticketInfo.isAutoExec());
            rollBackSqlGenerated = ticketInfo.getRollBackSqlGenerated();
            vo.setRollBackSqlGenerated(rollBackSqlGenerated);
            vo.setRiskLevel(ticketInfo.getRiskLevel());
            vo.setImpactScopeText(ticketInfo.getImpactScopeText());
            // Administrator force-skip marker — additive; null on normally submitted tickets.
            vo.setPrecheckForced(ticketInfo.getPrecheckForced());
            // rowsEstimated passthrough (task 10-11 M3): the detail page marks "affected-rows
            // estimate unavailable" off this flag; legacy rows without impactScope stay null.
            if (StringUtils.isNotEmpty(ticketInfo.getImpactScope())) {
                ImpactScope scope = JsonUtils.toObj(ticketInfo.getImpactScope(), ImpactScope.class);
                if (scope != null) {
                    vo.setRowsEstimated(scope.getRowsEstimated());
                }
            }
        }
        // C10 (design D5, 推荐 a): the persisted grade when present; stock rows (NULL column —
        // NO backfill by contract) derive at READ time from the material-source signals and are
        // NEVER written back (the deriveLegacyStepFinishTimes precedent). A missing generated
        // flag (pre-09-17 stock) or absent material honestly yields UNSPECIFIED.
        com.clougence.clouddm.platform.dal.model.approval.RecoveryType recoveryType
            = approvalDO.getRecoveryType() != null ? approvalDO.getRecoveryType()
                : com.clougence.clouddm.console.web.component.governance.RecoveryTypeInferrer
                    .deriveFromMaterial(rollBackSqlGenerated, approvalDO.getRollBackSql());
        vo.setRecoveryType(recoveryType.name());
        // C10 red line 4: NO recovery_verified column exists — the honesty flag is a read-time
        // CONSTANT false until a real recovery-artifact verification/drill mechanism lands
        // (O-C10-1). Never fake a "verified" signal (the C3 rowsEstimated honest-unknown precedent).
        vo.setRecoveryVerified(false);
        return vo;
    }

    /**
     * C10 (design D7): the ROLLBACK_MATERIAL audit row of the legacy create write point — the
     * GovTicketV2ServiceImpl twin: obj = the whitelist carrier (source / recoveryType /
     * fingerprint / summary≤500 — NEVER the full material text), PURE_URL + the explicit
     * "ticket:&lt;id&gt;" resourceName (the C4/C7 getResourceName bypass), chain = ticket_id +
     * fingerprint with the channel inferred off the real console URI. Audit failure is logged
     * and NEVER rolls back the decided creation (the GHOST_EXECUTE discipline).
     */
    private void auditRollbackMaterial(String puid, String uid, String uri, Long ticketId,
                                       String source,
                                       com.clougence.clouddm.platform.dal.model.approval.RecoveryType recoveryType,
                                       String material) {
        try {
            String fingerprint = com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils.hash(material);
            com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj obj
                = com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj.of(
                    source, recoveryType != null ? recoveryType.name() : null, fingerprint, material);
            rdpOpAuditService.logAndAddOperationAudit(puid, uid, uri, null, ticketId, obj,
                com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.NORMAL,
                com.clougence.clouddm.platform.dal.model.monitor.AuditType.ROLLBACK_MATERIAL,
                com.clougence.clouddm.platform.dal.model.ResourceType.PURE_URL,
                "ticket:" + ticketId,
                com.clougence.rdp.service.model.AuditChainMO.ofTicket(ticketId, fingerprint, null));
        } catch (RuntimeException e) {
            log.error("[ApprovalControl] ROLLBACK_MATERIAL audit failed for ticket {} (creation kept)", ticketId, e);
        }
    }

    private void fillAnalysisDetail(DmQueryTicketVO vo, Long ticketId) {
        List<DmApprovalProcessActivityDO> activities = this.approvalDal.activityMapper().queryByTicketId(ticketId);
        for (DmApprovalProcessActivityDO activity : activities) {
            if (StringUtils.isBlank(activity.getContext())) {
                continue;
            }
            String activityId = activity.getActivityId();
            if (!ApprovalAnalysisStateMO.TYPE_SQL_RECOGNITION.equals(activityId) && !ApprovalAnalysisStateMO.TYPE_BEHAVIOR_ANALYSIS.equals(activityId)
                && !ApprovalAnalysisStateMO.TYPE_SECURITY_RULE.equals(activityId) && !ApprovalAnalysisStateMO.TYPE_DML_EXPLAIN.equals(activityId)) {
                continue;
            }
            ApprovalAnalysisStateMO state = JsonUtils.toObj(activity.getContext(), ApprovalAnalysisStateMO.class);
            if (ApprovalAnalysisStateMO.TYPE_SQL_RECOGNITION.equals(state.getAnalysisType())) {
                vo.setTotalCount(state.getTotalCount());
            } else if (ApprovalAnalysisStateMO.TYPE_BEHAVIOR_ANALYSIS.equals(state.getAnalysisType())) {
                if (state.getTotalCount() != null) {
                    vo.setTotalCount(state.getTotalCount());
                }
                vo.setBehaviors(state.getBehaviors());
            } else if (ApprovalAnalysisStateMO.TYPE_SECURITY_RULE.equals(state.getAnalysisType())) {
                vo.setCheckedList(state.getCheckedInfo());
            }
        }
    }

    //
    // auth Ticket
    //

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void createAuthTicket(String ownerUid, String uid, RdpAddAuthTicketFO fo) {
        DmAuthUserDO user = this.authDal.userMapper().queryByUid(uid);
        if (user != null && user.getAccountType() == AccountType.PRIMARY_ACCOUNT) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_AUTH_TICKET_ROOT_ACCOUNT_UNSUPPORTED.name()));
        }

        List<Long> dsIds = fo.getApplyAuths().stream().map(ApplyAuth::getResId).sorted().collect(Collectors.toList());
        if (CollectionUtils.isEmpty(dsIds)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_AUTH_TICKET_IS_EMPTY_MESSAGE.name()));
        }

        List<DmDsDO> dss = this.datasourceDal.dsMapper().listByIds(dsIds);
        Map<Long, List<Long>> groupByEnv = CollectionUtils.groupBy(dss, DmDsDO::getDsEnvId, DmDsDO::getId);

        for (Long envId : groupByEnv.keySet()) {
            RdpAddAuthTicketFO tfo = new RdpAddAuthTicketFO();
            tfo.setAuthKind(fo.getAuthKind());
            tfo.setApplyAuths(fo.getApplyAuths().stream().filter(a -> groupByEnv.get(envId).contains(a.getResId())).collect(Collectors.toList()));
            this.createAuthTicketItem(ownerUid, uid, tfo, envId);
        }
    }

    private void createAuthTicketItem(String ownerUid, String uid, RdpAddAuthTicketFO fo, long envId) {
        DmAuthUserDO user = this.authDal.userMapper().queryByUid(uid);
        String bizId = this.namingDao.genApprovalBizId();
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setBizId(bizId);
        ticket.setOwnerUid(uid);
        ticket.setPrimaryUid(ownerUid);
        ticket.setTargetInfo(DmI18nUtils.getMessage(I18nRdpLabelKeys.AUTH_TICKET_TARGET.name()));
        ticket.setDescription(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_DESCRIPTION_AUTH.name()));
        ticket.setTicketTitle(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_TITLE_AUTH.name(), user.getUsername()));
        ticket.setTicketStatus(ApprovalStatus.WAIT_APPROVAL);
        ticket.setApproBiz(ApprovalBiz.DATA_SOURCE_AUTH);
        ticket.setFeatures(Collections.emptyList());

        DmSysEnvParamDO paramDO = this.systemDal.envParamMapper().queryByParamKey(ownerUid, EnvParamKeys.AUTH_TICKET_INFO, envId);
        if (paramDO != null) {
            EnvTicketMO ticketMO = JsonUtils.toObj(paramDO.getConfigValue(), EnvTicketMO.class);
            ticket.setApproType(ApprovalType.getByName(ticketMO.getApprovalType()));
            ticket.setApproTemplateIdentity(ticketMO.getTemplateId());
            ticket.setApproTemplateName(ticketMO.getTemplateName());

            if (ticket.getApproType() != ApprovalType.Internal) {
                DmApprovalTemplateDO templateDO = this.approvalFlowService.checkApprovalAndReturnTemplate(ownerUid, ticket.getApproType(), ticketMO.getTemplateId(), null);
                ticket.setApproTemplateName(templateDO.getTemplateName());
            }
        } else {
            ticket.setApproType(ApprovalType.Internal);
            ticket.setApproTemplateIdentity(ApprovalFlowService.INNER_TEMPLATE_ID);
            ticket.setApproTemplateName(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_INTERNAL_TEMPLATE.name()));
        }

        this.fillAuthInfo(fo.getApplyAuths());

        DmAuthApprovalDO authTicket = new DmAuthApprovalDO();
        authTicket.setRdpTicketInsId(bizId);
        authTicket.setApplyAuthInfo(JsonUtils.toJson(fo));
        authTicket.setKindType(fo.getAuthKind());

        this.approvalDal.approvalMapper().insert(ticket);
        this.authDal.approvalMapper().insert(authTicket);
        this.approvalFlowService.createProcess(ticket.getId(), ApprovalBiz.DATA_SOURCE_AUTH, true);
    }

    @Override
    public RdpAuthTicketDetailVO queryAuthTicketDetail(String ownerUid, String uid, long ticketId) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(ticketId);
        DmAuthApprovalDO authTicketInfo = this.authDal.approvalMapper().getAuthTicketInfo(ticketDO.getBizId());
        RdpAddAuthTicketFO fo = JsonUtils.toList(authTicketInfo.getApplyAuthInfo(), new TypeReference<>() {});

        RdpAuthTicketDetailVO vo = new RdpAuthTicketDetailVO();
        if (!CollectionUtils.isEmpty(fo.getApplyAuths())) {
            this.fillAuthInfo(fo.getApplyAuths());
        }
        vo.setApplyAuths(fo.getApplyAuths().stream().map(this::labelI18).collect(Collectors.toList()));
        vo.setAuthKind(fo.getAuthKind());
        return vo;
    }

    private ApplyAuth labelI18(ApplyAuth applyAuth) {
        List<AuthInfo> allAuthLabel = authServiceForManage.getAllAuthLabel(AuthKind.DataSource);
        Map<String, String> collect = allAuthLabel.stream().collect(Collectors.toMap(AuthInfo::getKey, AuthInfo::getKeyI18n));
        List<String> labels = new ArrayList<>();
        for (String authLabel : applyAuth.getAuthLabels()) {
            String i18nKey = collect.get(authLabel);
            if (i18nKey == null) {
                labels.add(authLabel);
                continue;
            }
            labels.add(DmI18nUtils.getMessage(i18nKey));
        }

        applyAuth.setAuthLabels(labels);
        return applyAuth;
    }

    private List<ApplyAuth> fillAuthInfo(List<ApplyAuth> applyAuths) {
        Set<Long> dsIds = applyAuths.stream().map(ApplyAuth::getResId).collect(Collectors.toSet());
        if (dsIds.isEmpty()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_AUTH_TICKET_IS_EMPTY_MESSAGE.name()));
        }

        Map<Long, String> resInstIdMap = new HashMap<>();
        Map<Long, String> resDescMap = new HashMap<>();
        Map<Long, DataSourceType> dataSourceTypeMap = new HashMap<>();
        List<DmDsDO> dss = datasourceDal.dsMapper().listByIdsIncludeDeleted(dsIds);
        for (DmDsDO ds : dss) {
            resInstIdMap.put(ds.getId(), ds.getInstanceId());
            dataSourceTypeMap.put(ds.getId(), ds.getDataSourceType());

            if (StringUtils.isBlank(ds.getInstanceDesc())) {
                resDescMap.put(ds.getId(), ds.getInstanceId());
            } else {
                resDescMap.put(ds.getId(), ds.getInstanceDesc());
            }
        }

        for (ApplyAuth applyAuth : applyAuths) {
            long resId = applyAuth.getResId();
            if (resInstIdMap.containsKey(resId)) {
                applyAuth.setResInstId(resInstIdMap.get(resId));
                applyAuth.setResDesc(resDescMap.get(resId));
                applyAuth.setDataSourceType(dataSourceTypeMap.get(resId));
            } else {
                String resourceId = String.valueOf(resId);
                applyAuth.setResInstId(resourceId);
                applyAuth.setResDesc(resourceId);
            }
        }

        return applyAuths;
    }

    //
    // Sql Ticket
    //

    @Override
    public DmTicketResultVO createSqlTicket(String puid, String uid, DmAddTicketFO fo) {
        return this.createSqlTicket(puid, uid, fo, ApprovalBiz.DM_QUERY);
    }

    @Override
    public DmTicketResultVO createSqlTicket(String puid, String uid, DmAddTicketFO fo, ApprovalBiz approBiz) {
        TransactionTemplate transaction = new TransactionTemplate(this.txManager);
        DmTicketResultVO result = transaction.execute(status -> this.createSqlTicketInTransaction(puid, uid, fo, approBiz));
        if (result != null && result.getTicketId() != null) {
            this.approvalTaskScheduler.trySchedule(result.getTicketId());
        }
        return result;
    }

    private DmTicketResultVO createSqlTicketInTransaction(String puid, String uid, DmAddTicketFO fo, ApprovalBiz approBiz) {
        DsLevels dsLevels = this.dmDsConfigService.parseLevels(fo.getDbLevels());
        DmDsDO dsDO = dsLevels.dsDO();
        // A production release ticket is raised by the release flow from tickets the applicant already
        // filed on PRE, and its PROD target is derived from the pair mapping rather than chosen by the
        // applicant. Production datasources deliberately grant nobody direct access, so requiring one
        // here would make every release fail for exactly the users the ticket workflow exists for.
        if (approBiz != ApprovalBiz.DM_PROD_RELEASE) {
            checkDsAccess(uid, dsDO.getId());
        }
        DmSysEnvDO envDO = this.systemDal.envMapper().queryByEnvID(puid, dsDO.getDsEnvId());

        // check approval
        DmEnvParamTicketDesVO ticketConfig = this.dmEnvParamService.querySqlTicketInfoParam(puid, dsDO.getDsEnvId());
        if (ticketConfig == null || !ticketConfig.isOpenTicket() || StringUtils.isBlank(ticketConfig.getType())) {
            String title = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_TYPE_SQL_TITLE.name());
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_APPROVAL_TYPE_NOT_ENABLE.name(), title));
        }
        if (ticketConfig.isDelete()) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_TEMPLATE_NOT_EXISTS.name()));
        }
        ApprovalType approvalType = ApprovalType.valueOf(ticketConfig.getType());
        if (approvalType != ApprovalType.Internal && approvalType != ApprovalType.External) {
            DmApprovalTemplateDO templateDO = this.approvalProviderService.checkApprovalAndReturnTemplate(puid, approvalType, ticketConfig.getTemplateId(), null);
            ticketConfig.setTemplateName(templateDO.getTemplateName());// update form cache.
        }

        Map<UmiTypes, Object> levelsParam = dsLevels.levelsParam();
        SqlContentType contentType = fo.getContentType();
        // Fetch dsConfig + declare checkResult before switch so risk assessment can use them (design D2).
        DataSourceConfig dsConfig = null;
        if (approBiz != ApprovalBiz.DM_PROD_RELEASE) dsConfig = this.dmDsConfigService.fetchDsConfigFromExists(dsDO.getId());
        SecRulesCheckResult v1CheckResult = new SecRulesCheckResult();
        DmTicketResultVO result = switch (contentType) {
            case INLINE -> {
                // Release SQL is frozen in source snapshots; this row contains only a display comment.
                if (approBiz == ApprovalBiz.DM_PROD_RELEASE) yield new DmTicketResultVO();
                if (StringUtils.isBlank(fo.getRawSql())) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_SQL_REQUIRED_ERROR.name()));
                }

                AnalysisRuleOptions options = AnalysisRuleOptions.builder()
                    .currentUid(uid)
                    .dsId(dsDO.getId())
                    .levels(levelsParam)
                    .requester(Requester.TICKET)
                    .unsupportedLevel(WarnLevel.FAILURE)
                    .build();
                try (StringReader reader = new StringReader(fo.getRawSql()); Stream<SecRulesCheckResult> results = this.queryAnalysisService.analysisRulesStream(//
                        dsConfig, reader, Collections.emptyList(), 1, 0, options)) {
                    results.forEachOrdered(v1CheckResult::merge);
                }
                yield DmConvertUtils.convertToRuleCheckResult(v1CheckResult);
            }
            case ATTACHMENT -> {
                if (fo.getAttachmentId() == null) {
                    throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_SQL_FILE_NOT_FOUND_ERROR.name()));
                }
                yield new DmTicketResultVO();
            }
        };

        // check force
        ApprovalMO mo = new ApprovalMO();
        if (!fo.isForce()) {
            if (result.isFailure() || result.isConfirm()) {
                return result;
            }
        } else {
            result = new DmTicketResultVO();
        }

        // Risk assessment: temporary level without row count (design D2: v1 createSqlTicket writes
        // temporary level; PRE_INIT completion writes back final level with rows).
        // force=true: assessment uses checkResult from before clearing (design: 定级照常).
        try {
            java.util.List<java.util.Set<com.clougence.clouddm.sdk.sql.parser.SplitQueryType>> stmtTypes = new java.util.ArrayList<>();
            if (contentType == SqlContentType.INLINE && StringUtils.isNotBlank(fo.getRawSql()) && dsConfig != null) {
                try (StringReader splitReader = new StringReader(fo.getRawSql());
                     Stream<com.clougence.clouddm.sdk.sql.parser.SplitScript> scripts
                         = this.queryAnalysisService.analysisSplitStream(dsConfig, splitReader, Collections.emptyList(), 1, 0)) {
                    scripts.forEachOrdered(s -> stmtTypes.add(s.getType()));
                }
            }
            com.clougence.clouddm.console.web.component.governance.RiskAssessment v1Risk
                = riskAssessmentService.assess(
                    puid, dsDO.getDsEnvId(), stmtTypes, v1CheckResult, null,
                    envDO != null ? envDO.getEnvName() : null,
                    dsDO.getDataSourceType() != null ? dsDO.getDataSourceType().name() : null, Collections.emptyList());
            mo.setRiskLevel(v1Risk.getLevel().name());
            mo.setImpactScope(com.clougence.utils.JsonUtils.toJson(v1Risk.getScope()));
            mo.setImpactScopeText(v1Risk.getReadableText());
        } catch (Exception e) {
            // Risk assessment failure must not block ticket creation (degradation: no level written)
            log.warn("v1 risk assessment failed for ticket creation, degraded", e);
        }

        // query env bind param
        String targetInfo = "/" + dsLevels.dsDO().getInstanceId();
        if (dsLevels.levelsDef().contains(UmiTypes.Catalog)) {
            targetInfo += String.format("/%s/%s", levelsParam.get(UmiTypes.Catalog), levelsParam.get(UmiTypes.Schema));
        } else {
            targetInfo += String.format("/%s", levelsParam.get(UmiTypes.Schema));
        }

        // RDP ticket ins
        String bizId = this.namingDao.genApprovalBizId();
        DmApprovalDO ticket = new DmApprovalDO();
        ticket.setBizId(bizId);
        ticket.setOwnerUid(uid);
        ticket.setPrimaryUid(puid);
        ticket.setBindDsId(dsDO.getId());
        ticket.setTargetInfo(targetInfo);
        ticket.setDescription(fo.getDescription());
        ticket.setTicketTitle(fo.getTicketTitle());
        ticket.setTicketStatus(ApprovalStatus.PRE_INIT_WAIT);
        ticket.setApproBiz(approBiz);
        ticket.setStatusMessage(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_STATUS_WAIT_EXPLAIN.name()));
        ticket.setApproType(ApprovalType.valueOf(ticketConfig.getType()));
        ticket.setApproTemplateIdentity(ticketConfig.getTemplateId());
        ticket.setApproTemplateName(ticketConfig.getTemplateName());
        ticket.setEnvName(envDO.getEnvName());

        ticket.setContentType(contentType);
        // Biz types without an EXPLAIN stage (DM_PROD_RELEASE: frozen-snapshot replay, no
        // analysis) never get an EXPLAIN process row from createProcess; stamping PRE_INIT on
        // them would make preparePreInit throw "EXPLAIN process not found" on the first sweep.
        if (ApprovalStage.EXPLAIN.checkBiz(approBiz)) {
            ticket.setFeatures(List.of(ApprovalFeature.values()));
        }
        switch (contentType) {
            case INLINE -> ticket.setRawSql(fo.getRawSql());
            case ATTACHMENT -> ticket.setRawSql(null);
        }
        // Rollback SQL: applicant-provided takes priority; blank → system-generated backup template.
        // C10 (design D2/D4): the generation is dialect-aware (this ticket's single ds type — the
        // PG backtick blind-spot fix); grading uses the material-source signals ONLY — the legacy
        // chain carries no structural precheck signals (ATTACHMENT / no material → UNSPECIFIED).
        boolean rollbackUserProvided = StringUtils.isNotBlank(fo.getRollBackSql());
        com.clougence.clouddm.console.web.component.governance.RollbackGenResult rollbackGen = null;
        if (rollbackUserProvided) {
            ticket.setRollBackSql(fo.getRollBackSql());
            mo.setRollBackSqlGenerated(false);
        } else if (contentType == SqlContentType.INLINE && StringUtils.isNotBlank(fo.getRawSql())) {
            rollbackGen = rollbackSqlGenerator.generateTyped(fo.getRawSql(), dsDO.getDataSourceType());
            if (rollbackGen != null && StringUtils.isNotBlank(rollbackGen.getText())) {
                ticket.setRollBackSql(rollbackGen.getText());
                mo.setRollBackSqlGenerated(true);
            }
        }
        com.clougence.clouddm.console.web.component.governance.RecoveryTypeInferrer.Input recoveryInput
            = new com.clougence.clouddm.console.web.component.governance.RecoveryTypeInferrer.Input();
        recoveryInput.setGenerated(mo.getRollBackSqlGenerated());
        recoveryInput.setUserProvided(rollbackUserProvided);
        recoveryInput.setGenResult(rollbackGen);
        ticket.setRecoveryType(com.clougence.clouddm.console.web.component.governance.RecoveryTypeInferrer
            .infer(recoveryInput).getRecoveryType());
        ticket.setTicketInfo(JsonUtils.toJson(mo));
        ticket.setLevels(dsLevels.dbLevels());

        this.approvalDal.approvalMapper().insert(ticket);
        // C10 (design D7): the rollback-material trail — written iff material exists, inside the
        // creation transaction (a rolled-back creation leaves no audit row).
        if (StringUtils.isNotBlank(ticket.getRollBackSql())) {
            auditRollbackMaterial(puid, uid, ROLLBACK_MATERIAL_CREATE_URI, ticket.getId(),
                rollbackUserProvided
                    ? com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj.SOURCE_USER
                    : com.clougence.clouddm.console.web.model.vo.govticket.RollbackMaterialAuditObj.SOURCE_GENERATED,
                ticket.getRecoveryType(), ticket.getRollBackSql());
        }
        if (contentType == SqlContentType.ATTACHMENT) {
            this.approvalService.checkSqlFile(fo.getAttachmentId(), uid);
            this.approvalService.confirmSqlFile(ticket.getId(), fo.getAttachmentId(), uid);
        }

        this.approvalFlowService.createProcess(ticket.getId(), approBiz, mo.getMessage() == null);

        result.setTicketId(ticket.getId());
        return result;
    }

    @Override
    public DmApprovalSqlPreviewVO previewSqlFile(long approvalId, int startLine, int lineCount) {
        var preview = this.approvalService.consumeSqlFile(approvalId, file -> {
            return SqlFilePreviewReader.read(file, startLine, lineCount);
        });
        DmApprovalSqlPreviewVO vo = new DmApprovalSqlPreviewVO();
        vo.setStartLine(preview.startLine());
        vo.setTotalLines(preview.totalLines());
        vo.setContent(preview.content());
        vo.setEof(preview.eof());
        return vo;
    }

    @Override
    public String confirmTicket(String puid, long ticketId, DmConfirmTicketFO fo) {
        var releaseTicket = this.checkTicket(ticketId);
        if (releaseTicket.getApproBiz() == com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE
            && fo.getConfirmActionType() == DmConfirmActionType.CONFIRM) {
            checkJobOperationEnable(releaseTicket, fo.getConfirmUid());
            if (!puid.equals(releaseTicket.getPrimaryUid())) throw new ErrorMessageException("Ticket not found");
            var info = JsonUtils.toObj(releaseTicket.getTicketInfo(), ApprovalMO.class);
            prodReleaseService.confirmRelease(puid, fo.getConfirmUid(), info.getReleaseId());
            return null;
        }
        ApprovalStatus actionStatus = statusFromConfirmAction(fo.getConfirmActionType(), fo.getAutoExecConfig().getAutoExecType());
        if (actionStatus == ApprovalStatus.WAIT_EXEC) {
            String jobBizId = DmTeamUtils.nextExecJobBizId();
            Locale locale = DmI18nUtils.getLocale();
            this.confirmTicketInNewTransaction(ticketId, fo, actionStatus);
            if (!this.approvalTaskScheduler.submitControlTask(ticketId, () -> this.prepareExecJobAsync(ticketId, fo, jobBizId, locale))) {
                String message = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_EXEC_TASK_SUBMIT_BUSY.name());
                this.restoreExecutionConfirmation(ticketId, message);
                throw new ErrorMessageException(message);
            }
            return jobBizId;
        }
        this.confirmTicketInNewTransaction(ticketId, fo, actionStatus);
        return null;
    }

    private void prepareExecJobAsync(long ticketId, DmConfirmTicketFO fo, String jobBizId, Locale locale) {
        try {
            DmApprovalDO rdpTicketDO = this.checkTicket(ticketId);
            checkJobOperationEnable(rdpTicketDO, fo.getConfirmUid());
            if (rdpTicketDO.getTicketStatus() != ApprovalStatus.WAIT_EXEC) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_OPERATOR_TYPE_NOT_MATCH_STATUS.name()));
            }

            DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
            if (dmTicketDO == null) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
            }
            // P3 release branch: DM_PROD_RELEASE tickets trigger ProdReleaseService.startExecution
            if (rdpTicketDO.getApproBiz() == com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE) {
                com.clougence.clouddm.console.web.component.approval.model.ApprovalMO releaseMo
                    = com.clougence.utils.JsonUtils.toObj(dmTicketDO.getTicketInfo(),
                        com.clougence.clouddm.console.web.component.approval.model.ApprovalMO.class);
                if (releaseMo != null && releaseMo.getReleaseId() != null) {
                    this.prodReleaseService.startExecution(releaseMo.getReleaseId(), fo.getConfirmUid());
                }
                return;
            }
            // Phase 7 touchpoint #2: gate-two guard (non-governance/PRE short-circuits to PASS)
            com.clougence.clouddm.console.web.component.governance.GuardConclusion guardConclusion
                = this.govExecutionGuardService.checkByTicket(rdpTicketDO.getPrimaryUid(), dmTicketDO, toJobConfig(fo.getAutoExecConfig()));
            if (guardConclusion.isDeny()) {
                throw new ErrorMessageException(guardConclusion.getSummary());
            }
            // B7 N0 (裁决 #4 / B6 债务 #2): v2 PROD_DML tickets dispatch PER-GROUP v2 jobs — the
            // legacy single-job path below consumes dm_approval.rawSql (= first group only), so a
            // multi-group PROD_DML ticket executed ONLY its first group and the group rows never
            // advanced. Completion writeback for the group jobs lands on the EXISTING
            // handleV2JobCompletion discriminator branch (dependOnGroupId), zero provider change.
            // Legacy tickets (no/unparsable ticketInfo.ticketType) keep the original path
            // byte-for-byte — the discrimination lives HERE, at this single entry point.
            if (isV2ProdDmlTicket(dmTicketDO)) {
                this.dispatchV2GroupsOnConfirm(dmTicketDO, fo, locale, fo.getConfirmUid());
            } else {
                this.createExecJob(fo, rdpTicketDO, dmTicketDO, jobBizId, locale);
                this.updateAutoExecFlag(ticketId, true);
                this.autoExecService.startJob(jobBizId, fo.getConfirmUid());
            }
        } catch (RuntimeException e) {
            log.error("Prepare ticket execution job failed, ticketId={}", ticketId, e);
            try {
                // v2 branch: jobBizId was never used (per-group bizIds are generated inside and
                // cleaned up there before the rethrow) — deleteJob is a safe no-op on the absent
                // bizId. Legacy branch: deletes the PREPARING job exactly as before.
                this.autoExecService.deleteJob(jobBizId);
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup prepared auto execution job failed, jobBizId={}", jobBizId, cleanupError);
            }
            String failure = StringUtils.isBlank(e.getMessage()) ? e.getClass().getSimpleName() : e.getMessage();
            String message = DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_JOB_PREPARE_ERROR_MESSAGE.name(), locale, failure);
            this.restoreExecutionConfirmation(ticketId, message);
        }
    }

    private void confirmTicketInNewTransaction(long ticketId, DmConfirmTicketFO fo, ApprovalStatus actionStatus) {
        TransactionTemplate transaction = new TransactionTemplate(this.txManager);
        transaction.executeWithoutResult(status -> this.confirmTicketInTransaction(ticketId, fo, actionStatus));
    }

    private void confirmTicketInTransaction(long ticketId, DmConfirmTicketFO fo, ApprovalStatus actionStatus) {
        DmApprovalDO rdpTicketDO = this.approvalDal.approvalMapper().selectByIdForUpdate(ticketId);
        if (rdpTicketDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
        }
        checkJobOperationEnable(rdpTicketDO, fo.getConfirmUid());

        if (rdpTicketDO.getTicketStatus() != ApprovalStatus.WAIT_CONFIRM) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_OPERATOR_TYPE_NOT_MATCH_STATUS.name()));
        }
        DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
        if (dmTicketDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
        }
        // 定时执行已下线: SPECIFY_TIME is rejected synchronously here so the ticket stays
        // WAIT_CONFIRM and the operator re-picks IMMEDIATE/MANUAL_EXEC.
        assertScheduledExecutionDisabled(fo.getAutoExecConfig(), actionStatus);

        DmAuthUserDO confirmUser = this.authDal.userMapper().queryByUid(fo.getConfirmUid());
        ApprovalStageMO cContext = new ApprovalStageMO();
        cContext.setExecUserName(Collections.singletonList(confirmUser.getUsername()));
        if (StringUtils.isNotBlank(fo.getComment())) {
            cContext.setExecMsg(fo.getComment());
        }

        this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.CONFIRM, ApprovalProcessStatus.FINISH, JsonUtils.toJson(cContext));

        String execUser = execUserFromConfirmAction(fo.getConfirmActionType(), confirmUser);
        ApprovalStageMO nContext = new ApprovalStageMO();
        if (fo.getAutoExecConfig().getAutoExecType() != AutoExecType.MANUAL_EXEC) {
            nContext.setAutoExecute(true);
        }
        nContext.setExecUserName(Collections.singletonList(execUser));
        if (actionStatus == ApprovalStatus.REJECTED) {
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.REJECT, JsonUtils.toJson(nContext));
        } else if (actionStatus == ApprovalStatus.FINISHED) {
            nContext.setExecMsg(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_STATUS_COMPLETE_MESSAGE.name()));
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.FINISH, JsonUtils.toJson(nContext));
        } else if (actionStatus == ApprovalStatus.WAIT_EXEC) {
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.INIT, JsonUtils.toJson(nContext));
            this.approvalStateService.initializeExecutionProgress(ticketId);
        }
        String statusMessage = actionStatus == ApprovalStatus.WAIT_EXEC ? DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_STATUS_WAIT_EXEC_MESSAGE.name()) : fo.getComment();
        if (ApprovalStatus.isEndStatus(actionStatus)) {
            this.approvalFlowService.transitionTicketToTerminal(ticketId, actionStatus, statusMessage);
        } else {
            this.approvalDal.approvalMapper().updateStatusByEnum(ticketId, actionStatus, statusMessage);
        }
    }

    private void updateAutoExecFlag(long ticketId, boolean autoExec) {
        TransactionTemplate transaction = new TransactionTemplate(this.txManager);
        transaction.executeWithoutResult(status -> {
            DmApprovalDO rdpTicketDO = this.approvalDal.approvalMapper().selectByIdForUpdate(ticketId);
            if (rdpTicketDO == null) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
            }
            DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
            if (dmTicketDO == null) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
            }
            ApprovalMO info = StringUtils.isEmpty(dmTicketDO.getTicketInfo()) ? new ApprovalMO() : JsonUtils.toObj(dmTicketDO.getTicketInfo(), ApprovalMO.class);
            info.setAutoExec(autoExec);
            this.approvalDal.approvalMapper().updateTicketInfo(dmTicketDO.getId(), JsonUtils.toJson(info));
        });
    }

    private void restoreExecutionConfirmation(long ticketId, String message) {
        TransactionTemplate transaction = new TransactionTemplate(this.txManager);
        transaction.executeWithoutResult(status -> {
            DmApprovalDO rdpTicketDO = this.approvalDal.approvalMapper().selectByIdForUpdate(ticketId);
            if (rdpTicketDO == null || rdpTicketDO.getTicketStatus() != ApprovalStatus.WAIT_EXEC) {
                return;
            }
            DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
            if (dmTicketDO != null) {
                ApprovalMO info = StringUtils.isEmpty(dmTicketDO.getTicketInfo()) ? new ApprovalMO() : JsonUtils.toObj(dmTicketDO.getTicketInfo(), ApprovalMO.class);
                info.setAutoExec(false);
                this.approvalDal.approvalMapper().updateTicketInfo(dmTicketDO.getId(), JsonUtils.toJson(info));
            }
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.CONFIRM, ApprovalProcessStatus.INIT, null);
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.INIT, null);
            this.approvalStateService.resetExecutionProgress(ticketId);
            this.approvalDal.approvalMapper().updateStatusByEnum(ticketId, ApprovalStatus.WAIT_CONFIRM, message);
        });
    }

    @Override
    public void restoreExecutionConfirmationByGuard(long ticketId, String message) {
        this.restoreExecutionConfirmation(ticketId, message);
    }

    private static com.clougence.clouddm.platform.dal.model.execution.RsExecAutoJobConfigObj toJobConfig(DmAutoExecConfigFO fo) {
        com.clougence.clouddm.platform.dal.model.execution.RsExecAutoJobConfigObj config
            = new com.clougence.clouddm.platform.dal.model.execution.RsExecAutoJobConfigObj();
        config.setEnableTransactional(fo.isEnableTransactional());
        config.setErrorStrategy(fo.getErrorStrategy());
        config.setRetryWaitTime(fo.getRetryWaitTime());
        config.setRetryCount(fo.getRetryCount());
        config.setLanguageTag(null);
        return config;
    }

    // --------------------------------------------------------------------------------
    // SYSTEM-directed confirm entry (governance promoter) — new methods, does not
    // modify existing confirmTicket / confirmTicketInTransaction / prepareExecJobAsync.
    // Copies the original logic, deletes checkJobOperationEnable (L910/L874) and
    // replaces queryByUid (L920) with hardcoded SYSTEM to avoid NPE.
    // --------------------------------------------------------------------------------

    @Override
    public void confirmTicketBySystem(long ticketId, DmAutoExecConfigFO autoExecConfig) {
        var releaseTicket = this.checkTicket(ticketId);
        if (releaseTicket.getApproBiz() == com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE) {
            var info = JsonUtils.toObj(releaseTicket.getTicketInfo(), ApprovalMO.class);
            prodReleaseService.confirmRelease(releaseTicket.getPrimaryUid(), SYSTEM_OPERATOR, info.getReleaseId());
            return;
        }
        DmConfirmTicketFO fo = new DmConfirmTicketFO();
        fo.setTicketId(ticketId);
        fo.setConfirmActionType(DmConfirmActionType.CONFIRM);
        fo.setConfirmUid(SYSTEM_OPERATOR);
        fo.setAutoExecConfig(autoExecConfig);

        ApprovalStatus actionStatus = statusFromConfirmAction(fo.getConfirmActionType(), fo.getAutoExecConfig().getAutoExecType());
        if (actionStatus == ApprovalStatus.WAIT_EXEC) {
            String jobBizId = DmTeamUtils.nextExecJobBizId();
            Locale locale = DmI18nUtils.getLocale();
            this.confirmTicketBySystemInNewTransaction(ticketId, fo, actionStatus);
            if (!this.approvalTaskScheduler.submitControlTask(ticketId, () -> this.prepareExecJobAsSystemAsync(ticketId, fo, jobBizId, locale))) {
                String message = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_EXEC_TASK_SUBMIT_BUSY.name());
                this.restoreExecutionConfirmation(ticketId, message);
                throw new ErrorMessageException(message);
            }
            return;
        }
        this.confirmTicketBySystemInNewTransaction(ticketId, fo, actionStatus);
    }

    @Override
    public void confirmTicketBySystemForV2(long ticketId, DmAutoExecConfigFO autoExecConfig) {
        DmConfirmTicketFO fo = new DmConfirmTicketFO();
        fo.setTicketId(ticketId);
        fo.setConfirmActionType(DmConfirmActionType.CONFIRM);
        fo.setConfirmUid(SYSTEM_OPERATOR);
        fo.setAutoExecConfig(autoExecConfig);

        ApprovalStatus actionStatus = statusFromConfirmAction(fo.getConfirmActionType(), fo.getAutoExecConfig().getAutoExecType());
        // State transition only — no old-style job creation. Caller creates per-group jobs.
        this.confirmTicketBySystemInNewTransaction(ticketId, fo, actionStatus);
    }

    private void confirmTicketBySystemInNewTransaction(long ticketId, DmConfirmTicketFO fo, ApprovalStatus actionStatus) {
        TransactionTemplate transaction = new TransactionTemplate(this.txManager);
        transaction.executeWithoutResult(status -> this.confirmTicketBySystemInTransaction(ticketId, fo, actionStatus));
    }

    private void confirmTicketBySystemInTransaction(long ticketId, DmConfirmTicketFO fo, ApprovalStatus actionStatus) {
        DmApprovalDO rdpTicketDO = this.approvalDal.approvalMapper().selectByIdForUpdate(ticketId);
        if (rdpTicketDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
        }
        // checkJobOperationEnable intentionally skipped — SYSTEM has no user record.

        if (rdpTicketDO.getTicketStatus() != ApprovalStatus.WAIT_CONFIRM) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_OPERATOR_TYPE_NOT_MATCH_STATUS.name()));
        }
        DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
        if (dmTicketDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
        }
        // SYSTEM copy (双副本同改契约): the same scheduled-execution rejection as the human
        // confirmTicketInTransaction. Today's SYSTEM callers pass IMMEDIATE by construction
        // (auto-advance config / the open command execute), so this is the drift guard.
        assertScheduledExecutionDisabled(fo.getAutoExecConfig(), actionStatus);

        // Hardcode SYSTEM — queryByUid("SYSTEM") returns null → NPE in original path.
        ApprovalStageMO cContext = new ApprovalStageMO();
        cContext.setExecUserName(Collections.singletonList(SYSTEM_OPERATOR));
        if (StringUtils.isNotBlank(fo.getComment())) {
            cContext.setExecMsg(fo.getComment());
        }

        this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.CONFIRM, ApprovalProcessStatus.FINISH, JsonUtils.toJson(cContext));

        ApprovalStageMO nContext = new ApprovalStageMO();
        if (fo.getAutoExecConfig().getAutoExecType() != AutoExecType.MANUAL_EXEC) {
            nContext.setAutoExecute(true);
        }
        nContext.setExecUserName(Collections.singletonList(SYSTEM_OPERATOR));
        if (actionStatus == ApprovalStatus.REJECTED) {
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.REJECT, JsonUtils.toJson(nContext));
        } else if (actionStatus == ApprovalStatus.FINISHED) {
            nContext.setExecMsg(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_STATUS_COMPLETE_MESSAGE.name()));
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.FINISH, JsonUtils.toJson(nContext));
        } else if (actionStatus == ApprovalStatus.WAIT_EXEC) {
            this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.INIT, JsonUtils.toJson(nContext));
            this.approvalStateService.initializeExecutionProgress(ticketId);
        }
        String statusMessage = actionStatus == ApprovalStatus.WAIT_EXEC ? DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_STATUS_WAIT_EXEC_MESSAGE.name()) : fo.getComment();
        if (ApprovalStatus.isEndStatus(actionStatus)) {
            this.approvalFlowService.transitionTicketToTerminal(ticketId, actionStatus, statusMessage);
        } else {
            this.approvalDal.approvalMapper().updateStatusByEnum(ticketId, actionStatus, statusMessage);
        }
    }

    private void prepareExecJobAsSystemAsync(long ticketId, DmConfirmTicketFO fo, String jobBizId, Locale locale) {
        try {
            DmApprovalDO rdpTicketDO = this.checkTicket(ticketId);
            // checkJobOperationEnable intentionally skipped — SYSTEM has no user record.
            if (rdpTicketDO.getTicketStatus() != ApprovalStatus.WAIT_EXEC) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_OPERATOR_TYPE_NOT_MATCH_STATUS.name()));
            }

            DmApprovalDO dmTicketDO = this.approvalDal.approvalMapper().queryByBizId(rdpTicketDO.getBizId());
            if (dmTicketDO == null) {
                throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
            }
            // P3 release branch (SYSTEM path): DM_PROD_RELEASE tickets trigger ProdReleaseService.startExecution
            // — mirrors prepareExecJobAsync L1099-1107. Without this branch, release tickets driven by
            // confirmTicketBySystem (e.g. External execute command) would fall through to createExecJob
            // which is the wrong path for release stmts. Manual confirmTicket path is untouched.
            if (rdpTicketDO.getApproBiz() == com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz.DM_PROD_RELEASE) {
                com.clougence.clouddm.console.web.component.approval.model.ApprovalMO releaseMo
                    = com.clougence.utils.JsonUtils.toObj(dmTicketDO.getTicketInfo(),
                        com.clougence.clouddm.console.web.component.approval.model.ApprovalMO.class);
                if (releaseMo != null && releaseMo.getReleaseId() != null) {
                    this.prodReleaseService.startExecution(releaseMo.getReleaseId(), fo.getConfirmUid());
                }
                return;
            }
            // Phase 7 touchpoint #2 (SYSTEM path): gate-two guard — same as prepareExecJobAsync
            com.clougence.clouddm.console.web.component.governance.GuardConclusion guardConclusion
                = this.govExecutionGuardService.checkByTicket(rdpTicketDO.getPrimaryUid(), dmTicketDO, toJobConfig(fo.getAutoExecConfig()));
            if (guardConclusion.isDeny()) {
                throw new ErrorMessageException(guardConclusion.getSummary());
            }
            // B7 N0 (SYSTEM copy — 双副本同改契约; open command execute reaches THIS copy via
            // GovOpenApiServiceImpl.executeTicket → confirmTicketBySystem): identical v2
            // per-group dispatch as prepareExecJobAsync, only the operator uid delta (the
            // established "EXACTLY three deltas" copy contract, governance-contracts :180).
            if (isV2ProdDmlTicket(dmTicketDO)) {
                this.dispatchV2GroupsOnConfirm(dmTicketDO, fo, locale, SYSTEM_OPERATOR);
            } else {
                this.createExecJob(fo, rdpTicketDO, dmTicketDO, jobBizId, locale);
                this.updateAutoExecFlag(ticketId, true);
                this.autoExecService.startJob(jobBizId, SYSTEM_OPERATOR);
            }
        } catch (RuntimeException e) {
            log.error("Prepare ticket execution job failed (SYSTEM), ticketId={}", ticketId, e);
            try {
                // v2 branch: jobBizId was never used (per-group bizIds are generated inside and
                // cleaned up there before the rethrow) — deleteJob is a safe no-op on the absent
                // bizId. Legacy branch: deletes the PREPARING job exactly as before.
                this.autoExecService.deleteJob(jobBizId);
            } catch (RuntimeException cleanupError) {
                e.addSuppressed(cleanupError);
                log.error("Cleanup prepared auto execution job failed, jobBizId={}", jobBizId, cleanupError);
            }
            String failure = StringUtils.isBlank(e.getMessage()) ? e.getClass().getSimpleName() : e.getMessage();
            String message = DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_JOB_PREPARE_ERROR_MESSAGE.name(), locale, failure);
            this.restoreExecutionConfirmation(ticketId, message);
        }
    }

    private void createExecJob(DmConfirmTicketFO fo, DmApprovalDO rdpTicket, DmApprovalDO dmTicket, String jobBizId, Locale locale) {
        DsCacheEntry dsCacheEntry = objectCacheDao.queryByDsId(rdpTicket.getBindDsId());
        Long dsEnvId = dsCacheEntry.getEnvId();

        List<String> levels = new ArrayList<>();
        levels.add(dsEnvId.toString());
        levels.add(rdpTicket.getBindDsId().toString());

        if (dmTicket.getLevels() != null) {
            levels.addAll(dmTicket.getLevels());
        } else {
            String[] split = rdpTicket.getTargetInfo().split("/");
            levels.addAll(Arrays.asList(split).subList(1, split.length));
        }

        DsLevels dsLevels = dmDsConfigService.parseLevels(levels);
        DataSourceConfig dsConfig = dmDsConfigService.fetchDsConfigFromExists(rdpTicket.getBindDsId());
        DmAutoExecConfigFO config = fo.getAutoExecConfig();
        AutoExecCreateMO request = AutoExecCreateMO.builder()//
            .dsLevels(dsLevels)
            .jobBizId(jobBizId)
            .bizId(rdpTicket.getBizId())
            .execType(config.getAutoExecType())
            .transactional(config.isEnableTransactional())
            .errorStrategy(config.getErrorStrategy())
            .retryWaitTime(config.getRetryWaitTime())
            .retryCount(config.getRetryCount())
            .execTime(config.getExecTime())
            .languageTag(locale.toLanguageTag())
            .build();
        this.approvalService.consumeSqlFile(dmTicket.getId(), sqlFile -> {
            try (Reader reader = Files.newBufferedReader(sqlFile, StandardCharsets.UTF_8);
                    Stream<SplitScript> scripts = this.queryAnalysisService.analysisSplitStream(dsConfig, reader, null, 1, 0)) {
                this.autoExecService.createJob(request, scripts);
                return null;
            }
        });
    }

    // ==================== B7 N0: PROD_DML human/SYSTEM confirm → v2 per-group dispatch ====================

    /**
     * B7 N0 discriminator (裁决 #4): a v2 PROD_DML ticket carries {@code ticketInfo.ticketType
     * == "PROD_DML"} (machine-written by GovTicketV2ServiceImpl.submit — the ONLY writer of the
     * field, PRE_DDL/PROD_DML whitelist). Tolerant parse: null/blank/unparsable ticketInfo →
     * false → the caller keeps the legacy createExecJob path byte-for-byte (old tickets without
     * ticketType, and non-DM_CHANGE approvals whose ticketInfo never carries the field).
     * <p>
     * PRE_DDL note: PRE_DDL tickets never reach the confirm-exec entries in practice (the
     * auto-advance scheduler SYSTEM-confirms them via confirmTicketBySystemForV2 + its own
     * per-group loop); should one ever land here, the discriminator keeps it on the legacy path
     * = the status-quo behavior (N0 changes PROD_DML only — design §2.1).
     */
    private static boolean isV2ProdDmlTicket(DmApprovalDO dmTicket) {
        if (dmTicket == null || StringUtils.isEmpty(dmTicket.getTicketInfo())) {
            return false;
        }
        try {
            ApprovalMO mo = JsonUtils.toObj(dmTicket.getTicketInfo(), ApprovalMO.class);
            return mo != null && TICKET_TYPE_PROD_DML.equals(mo.getTicketType());
        } catch (Exception e) {
            // JsonUtils sneaky-throws the CHECKED JsonProcessingException — catch Exception, not
            // RuntimeException (B6 sweep-parse lesson). Unparsable → legacy path (status quo).
            return false;
        }
    }

    /**
     * B7 N0 (design §2.2): dispatch per-group v2 jobs for a confirmed PROD_DML ticket — the
     * mirror of GovAutoAdvanceServiceImpl.systemAutoConfirmForV2's per-group loop
     * (PENDING/FAILED filter → captureIfMissing → nextExecJobBizId → createGroupJob → startJob),
     * with the two deltas the human-confirm chain mandates:
     * <ul>
     *   <li><b>config projection from the confirm FO</b> — enableTransactional / errorStrategy /
     *       retryWaitTime / retryCount / execType / execTime all pass through (auto-advance
     *       builds its config server-side instead). MANUAL_EXEC never reaches here
     *       (statusFromConfirmAction returns FINISHED — no control task is submitted);
     *       SPECIFY_TIME keeps its scheduled semantics via the extended createGroupJob
     *       (schedule_time = execTime; the INIT job is held by the scheduler scan).</li>
     *   <li><b>strict failure semantics</b> — the current chain's contract is "失败即完整恢复"
     *       (auto-advance log-continues; the human chain must not): any exception in the loop OR
     *       in the trailing dispatch mark → best-effort REVERSE-order cleanup → rethrow into the
     *       caller's existing catch (restoreExecutionConfirmation). The cleanup is RACE-FREE by
     *       construction, not by timing: {@code deleteJobIfNotDispatched} deletes a created job
     *       ONLY while it is still pre-dispatch (PREPARING/INIT, checked under the job row lock —
     *       the scheduler's INIT→PACKAGING claim is a row-locked CAS) and ONLY a real deletion
     *       resets the group row EXECUTING→PENDING (createGroupJob flips the group inside its own
     *       committed transaction, and a stuck EXECUTING row would be skipped by the
     *       PENDING/FAILED filter on re-confirm, stranding the ticket). A job the scheduler
     *       already claimed survives the cleanup and keeps running — deleting it would orphan
     *       the live sidecar execution (callbacks no-op on deleted rows) and, with the group
     *       reset, silently DOUBLE-EXECUTE the group's DML on re-confirm; its completion
     *       writeback owns the group state and the SUCCESS-retained filter keeps re-confirm
     *       non-overlapping. (The 5s scheduler grace on schedule_time makes this the rare path —
     *       the loop is normally milliseconds — but the guard, not the grace, is the contract.)</li>
     * </ul>
     * Step-times (:415 contract): v2 group jobs carry no dependOnBizId, so the legacy dispatch
     * hook (AutoExecServiceImpl dispatchJob → markExecutionDispatched(dependOnBizId)) never
     * fires for them — close PREPARATION explicitly after the loop, mirroring
     * systemAutoConfirmForV2 / retryGroup / External-resubmit. The mark runs INSIDE the guarded
     * region: if it fails, the just-created jobs are torn down by the same race-free cleanup
     * (they are within the grace window) instead of running on against a restored ticket.
     * <p>
     * NO updateAutoExecFlag here: ticketInfo.autoExec gates the LEGACY execution card in
     * ticketDetail.vue, which has no data for v2 tickets (no dependOnBizId job) — setting it
     * would render an empty fake-INIT card. The v2 group section is the execution presentation,
     * identical to the PRE_DDL status quo (裁决 #20 诚实呈现). The legacy branch keeps the
     * updateAutoExecFlag call at its original position, byte-for-byte.
     * <p>
     * The confirmTicket-provided {@code jobBizId} parameter of the callers is deliberately NOT
     * reused (per-group bizIds are generated here, mirroring the auto-advance loop); the
     * callers' catch-block deleteJob(jobBizId) is a safe no-op on the absent bizId.
     *
     * @param dmTicket    the ticket row (id = the group rows' ticket_id key; ticketInfo parsed)
     * @param fo          the confirm FO (autoExecConfig projection source)
     * @param locale      request-captured locale (languageTag for worker messages)
     * @param operatorUid human confirmer uid (manual copy) or SYSTEM_OPERATOR (SYSTEM copy)
     */
    private void dispatchV2GroupsOnConfirm(DmApprovalDO dmTicket, DmConfirmTicketFO fo, Locale locale, String operatorUid) {
        long ticketId = dmTicket.getId();
        DmAutoExecConfigFO config = fo.getAutoExecConfig();
        String languageTag = locale.toLanguageTag();
        List<DmTicketDbStmtDO> groups = this.ticketDbStmtDal.stmtMapper().queryByTicketId(ticketId);
        // B7 N1b: the flags carrier for the shared dispatcher's positional lookup (tolerant parse
        // — a PROD_DML ticket's flags are set only by the DML_BATCH marking seam; unparsable →
        // null → the flags branch never fires and the decision falls through to legacy).
        ApprovalMO ticketMO = parseTicketInfoTolerant(dmTicket.getTicketInfo());

        // Cleanup tracking (strict failure path): one parallel-list entry per DISPATCHED group in
        // dispatch order (reverse-order teardown). LEGACY entries carry the created job bizId
        // (deleteJobIfNotDispatched — the N0 race-free guard); SEGMENT entries carry null (the
        // orchestrator generated the job bizId internally → the group-keyed guard variant).
        List<Long> dispatchedGroupIds = new ArrayList<>();
        List<String> dispatchedJobBizIds = new ArrayList<>();
        try {
            int position = 0;
            for (DmTicketDbStmtDO group : groups) {
                final int groupPosition = position++;
                String execStatus = group.getExecStatus();
                if (!EXEC_STATUS_PENDING.equals(execStatus) && !EXEC_STATUS_FAILED.equals(execStatus)) {
                    continue; // skip non-eligible groups (SUCCESS retained — resubmit contract)
                }
                // B7 N1b (design §2.3): the per-group decision order (segments → flags → legacy)
                // is SINGLE-POINTED in V2GroupDispatch — a DML_BATCH-segmented PROD_DML group now
                // routes into the segment orchestrator here exactly like the auto-advance chain
                // (before N1b this loop created plain group jobs for EVERY eligible group, which
                // a segmented group's createGroupJob would refuse — "no current AUTOEXEC segment").
                // The legacy branch keeps the confirm-chain extended createGroupJob projection
                // (execType/execTime/retry passthrough — the pin-verified 10-arg signature).
                com.clougence.clouddm.console.web.component.governance.V2GroupDispatch.Outcome outcome
                    = com.clougence.clouddm.console.web.component.governance.V2GroupDispatch.dispatch(
                        dmTicket, group, groupPosition, ticketMO,
                        config.isEnableTransactional(), config.getErrorStrategy(), languageTag, operatorUid,
                        com.clougence.clouddm.console.web.service.govticket.GovTicketV2Service.GHOST_VIA_AUTO_ROUTE,
                        this.ticketSegmentService, this.govTicketV2Service, this.schemaSnapshotService,
                        (g, jobBizId, uid) -> {
                            // Sub-task A parity (captureIfMissing) runs INSIDE the shared
                            // dispatcher's legacy branch, before this launcher. Track between
                            // create and start: a startJob failure must still leave the created
                            // job deletable (N0 reverse-order double-cleanup pin).
                            this.autoExecService.createGroupJob(g, jobBizId,
                                config.isEnableTransactional(), config.getErrorStrategy(),
                                config.getRetryWaitTime(), config.getRetryCount(),
                                config.getAutoExecType(), config.getExecTime(),
                                languageTag, uid);
                            dispatchedGroupIds.add(g.getId());
                            dispatchedJobBizIds.add(jobBizId);
                            this.autoExecService.startJob(jobBizId, uid);
                        });
                if (outcome.getPath() != com.clougence.clouddm.console.web.component.governance.V2GroupDispatch.Path.LEGACY) {
                    // a segment/ghost dispatch owns its group through the orchestrator — track the
                    // group for the guarded cleanup (its AUTOEXEC-first-segment job, if still
                    // pre-dispatch, is deletable by the group-keyed guard; a launched GHOST
                    // session / DML_BATCH task SURVIVES the cleanup by design — the N0 survive
                    // principle: a live body's writeback owns the group state, and cancelling a
                    // started batch task would discard its checkpoint and re-execute committed
                    // batches on re-confirm)
                    dispatchedGroupIds.add(group.getId());
                    dispatchedJobBizIds.add(null);
                }
            }

            // Step-times fix mirror (systemAutoConfirmForV2 :242): close PREPARATION at the real
            // dispatch moment — the legacy dependOnBizId-keyed hook never fires for v2 group jobs.
            // Inside the guarded region: a failure here triggers the same race-free cleanup.
            this.approvalStateService.markExecutionDispatched(dmTicket.getBizId());
        } catch (RuntimeException e) {
            // 失败即完整恢复: reverse-order best-effort teardown of everything dispatched above,
            // then rethrow — the caller's existing catch runs restoreExecutionConfirmation.
            // deleteJobIfNotDispatched / deleteGroupJobIfNotDispatched are the race-free guards:
            // a job the scheduler already claimed (PACKAGING+) is LEFT RUNNING (deleting it would
            // orphan the live sidecar execution and double-execute the group on re-confirm) and
            // its group row is NOT reset — the job's completion writeback owns the group state,
            // and the SUCCESS-retained PENDING/FAILED filter keeps a re-confirm non-overlapping.
            for (int i = dispatchedGroupIds.size() - 1; i >= 0; i--) {
                Long dispatchedGroupId = dispatchedGroupIds.get(i);
                String dispatchedBizId = dispatchedJobBizIds.get(i);
                boolean deleted;
                try {
                    deleted = dispatchedBizId != null
                        ? this.autoExecService.deleteJobIfNotDispatched(dispatchedBizId)
                        : this.autoExecService.deleteGroupJobIfNotDispatched(dispatchedGroupId);
                } catch (RuntimeException cleanupError) {
                    deleted = false; // unknown state — conservatively treat as surviving
                    e.addSuppressed(cleanupError);
                    log.error("Cleanup v2 group dispatch failed, ticketId={}, groupId={}, jobBizId={}",
                        ticketId, dispatchedGroupId, dispatchedBizId, cleanupError);
                }
                if (!deleted) {
                    continue; // job absent or still dispatched / live segment body: its writeback owns the group row
                }
                try {
                    this.ticketDbStmtDal.stmtMapper().updateExecStatus(dispatchedGroupId, EXEC_STATUS_PENDING, null);
                    if (dispatchedBizId == null) {
                        // segment group whose AUTOEXEC first-segment job was deleted pre-dispatch:
                        // restore the exact pre-dispatch shape (the runtime's EXECUTING segment
                        // points at a dead job; dispatchFirstSegment rebuilds it anyway, and the
                        // sweep only probes EXECUTING groups — the resubmit reset precedent)
                        this.ticketDbStmtDal.stmtMapper().updateExecSegments(dispatchedGroupId, null);
                    }
                } catch (RuntimeException cleanupError) {
                    e.addSuppressed(cleanupError);
                    log.error("Reset v2 group exec status failed, ticketId={}, groupId={}", ticketId, dispatchedGroupId, cleanupError);
                }
            }
            throw e;
        }
    }

    /**
     * 定时执行已下线: execution is triggered by the external execute command or by an operator
     * choosing immediate execution, so a new SPECIFY_TIME confirm is rejected SYNCHRONOUSLY at
     * the entry (both copies — 双副本同改契约). The ticket stays WAIT_CONFIRM and the operator
     * re-picks IMMEDIATE or MANUAL_EXEC. Historical SPECIFY_TIME jobs already in
     * {@code dm_exec_auto_job} are unaffected; the dispatcher still drains them.
     * <p>
     * Gated on {@code actionStatus == WAIT_EXEC}: a REFUSE carrying a stale SPECIFY_TIME config
     * must never be blocked.
     */
    private void assertScheduledExecutionDisabled(DmAutoExecConfigFO config, ApprovalStatus actionStatus) {
        if (actionStatus != ApprovalStatus.WAIT_EXEC
            || config == null || config.getAutoExecType() != AutoExecType.SPECIFY_TIME) {
            return;
        }
        throw new ErrorMessageException(DmI18nUtils.getMessage(
            I18nDmMsgKeys.GOV_TICKET_SCHEDULE_EXECUTION_DISABLED.name()));
    }

    /** tolerant ticketInfo parse (the isV2ProdDmlTicket discipline): unparsable → null, never throws. */
    private static ApprovalMO parseTicketInfoTolerant(String ticketInfo) {
        if (StringUtils.isEmpty(ticketInfo)) {
            return null;
        }
        try {
            return JsonUtils.toObj(ticketInfo, ApprovalMO.class);
        } catch (Exception e) {
            // JsonUtils sneaky-throws the CHECKED JsonProcessingException — catch Exception
            return null;
        }
    }

    @Override
    public DmPageVO<DmAutoExecTaskVO> queryExecTaskList(String puid, String uid, DmQueryTaskListFO fo) {
        DmApprovalDO ticketDO = this.checkTicket(fo.getTicketId());
        return this.autoExecService.queryAutoExecTaskSummaryList(//
                ticketDO.getBizId(), checkOperationEnableWithResult(ticketDO, uid), fo.getTaskStatus(), fo.getPage(), AUTO_EXEC_TASK_SQL_SUMMARY_LENGTH);
    }

    @Override
    public String queryExecTaskSql(String puid, String uid, DmQueryAutoExecFO fo) {
        DmApprovalDO ticketDO = this.checkTicket(fo.getTicketId());
        return this.autoExecService.queryAutoExecTaskSql(ticketDO.getBizId(), fo.getTaskId());
    }

    @Override
    public DmAutoExecJobVO queryExecJobInfo(String puid, String uid, long ticketId) {
        DmApprovalDO ticketDO = this.checkTicket(ticketId);
        return this.autoExecService.queryAutoExecJob(ticketDO.getBizId(), checkOperationEnableWithResult(ticketDO, uid));
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void retryJob(String puid, String uid, long ticketId) {
        DmApprovalDO ticketDO = this.checkTicket(ticketId);
        checkJobOperationEnable(ticketDO, uid);

        this.autoExecService.retryJob(ticketDO.getBizId());

        this.approvalStateService.initializeExecutionProgress(ticketId);
        approvalDal.approvalMapper().updateStatusByEnum(ticketId, ApprovalStatus.WAIT_EXEC, null);
        this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.INIT, null);
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void skipTask(String puid, String uid, DmQueryAutoExecFO fo) {
        DmApprovalDO ticketDO = this.checkTicket(fo.getTicketId());
        checkJobOperationEnable(ticketDO, uid);
        this.govExecutionGuardService.assertNotGovernanceProd(ticketDO);
        this.autoExecService.skipTask(ticketDO.getBizId(), fo.getTaskId());
    }

    @Override
    public void canceledSkipTask(String puid, String uid, DmQueryAutoExecFO fo) {
        DmApprovalDO ticketDO = this.checkTicket(fo.getTicketId());
        checkJobOperationEnable(ticketDO, uid);
        this.govExecutionGuardService.assertNotGovernanceProd(ticketDO);
        this.autoExecService.continueTask(ticketDO.getBizId(), fo.getTaskId());
    }

    @Override
    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public void endAutoExecJob(String puid, String uid, long ticketId) {
        DmApprovalDO ticketDO = this.checkTicket(ticketId);
        checkJobOperationEnable(ticketDO, uid);

        this.autoExecService.endJob(ticketDO.getBizId());

        DmApprovalProcessDO rdpTicketProcessDO = this.approvalDal.processMapper().queryByStage(ticketId, ApprovalStage.EXECUTION);
        ApprovalStageMO mo;
        if (!StringUtils.isEmpty(rdpTicketProcessDO.getStageContext())) {
            mo = JsonUtils.toObj(rdpTicketProcessDO.getStageContext(), ApprovalStageMO.class);
        } else {
            mo = new ApprovalStageMO();
        }
        DmAuthUserDO rdpUserDO = authDal.userMapper().queryByUid(uid);
        mo.setExecMsg(DmI18nUtils.getMessage(I18nDmMsgKeys.TICKET_CLOSE_AT_CONSOLE_BY_END_JOB_MESSAGE.name(), rdpUserDO.getUsername()));

        this.approvalStateService.updateProcessStatus(ticketId, ApprovalStage.EXECUTION, ApprovalProcessStatus.CLOSED, JsonUtils.toJson(mo));
        this.approvalFlowService.transitionTicketToTerminal(ticketDO.getId(), ApprovalStatus.CLOSED, null);
    }

    @Override
    public void stopJob(String puid, String uid, long ticketId) {
        DmApprovalDO ticketDO = this.checkTicket(ticketId);
        checkJobOperationEnable(ticketDO, uid);

        this.autoExecService.stopJob(ticketDO.getBizId());
    }

    @Override
    public List<DmBizLogVO> queryExecLog(DmQueryExecLogFO fo) {
        DmExecAutoJobDO jobDO = this.executionDal.autoJobMapper().selectById(fo.getJobId());
        if (jobDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_JOB_NOT_EXISTS_ERROR_MESSAGE.name()));
        }

        List<DmMonBizLogDO> logDOS;
        if (fo.getDependBizType() == LogDependBizType.AUTO_EXEC_JOB) {
            logDOS = this.monitorDal.bizLogMapper().queryListByBizId(jobDO.getBizId());
        } else {
            if (fo.getTaskId() == null) {
                throw new ErrorMessageException("taskId must not null");
            }
            DmExecAutoTaskDO execTaskDO = executionDal.autoTaskMapper().selectById(fo.getTaskId());
            logDOS = this.monitorDal.bizLogMapper().queryListByBizId(execTaskDO.getBizId());
        }

        return logDOS.stream().map((b -> {
            DmBizLogVO vo = new DmBizLogVO();
            vo.setContent(b.getContent());
            vo.setId(b.getId());
            vo.setLogLevel(b.getLogLevel());
            vo.setDependOnBizType(b.getDependOnBizType());
            vo.setTime(DateFormatType.s_yyyyMMdd_HHmmss.format(b.getGmtCreate()));
            return vo;
        })).collect(Collectors.toList());
    }

    //
    // ThirdParty support
    //

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    public boolean refreshCache(DmApprovalDO ticketDO) {
        if (StringUtils.isEmpty(ticketDO.getApproIdentity())) {
            return false;
        }
        try {
            approvalProviderService.refreshApprovalStatus(ticketDO.getId());
        } catch (ThirdPartyApiException e) {
            if (e.getErrorType() != ThirdPartyApiErrorType.CONNECTION_ERROR) {
                this.approvalFlowService.failTicket(ticketDO.getId(), DmI18nUtils.getMessage(e.getMessageKey(), e.getMessageArgs()), ticketDO.getPrimaryUid());
            }
            return false;
        }

        return true;
    }

    @Override
    public List<RdpApproTemplateVO> listTemplates(String ownerUid, ApprovalType approvalType) {
        return this.approvalProviderService.listTemplates(ownerUid, approvalType);
    }

    @Override
    public List<RdpApproTemplateVO> refreshTemplates(String ownerUid, ApprovalType approvalType) {
        return this.approvalProviderService.refreshTemplates(ownerUid, approvalType);
    }

    @Override
    public List<Map<String, Object>> getTicketTypes(String ownerUid) {
        return this.approvalProviderService.getTicketTypes(ownerUid);
    }

    @Override
    public void addTemplateByUrl(String ownerUid, ApprovalType approvalType, String templateUrl) {
        this.approvalProviderService.addTemplateByUrl(ownerUid, approvalType, templateUrl);
    }

    @Override
    public void removeTemplateById(String ownerUid, ApprovalType approvalType, String templateId) {
        this.approvalProviderService.removeTemplateById(ownerUid, approvalType, templateId);
    }

    //
    // utils
    //

    private void checkJobOperationEnable(DmApprovalDO ticketDO, String uid) {
        if (!checkOperationEnableWithResult(ticketDO, uid)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nDmMsgKeys.AUTO_EXEC_JOB_NO_PERMISSION_OPERATION_ERROR_MESSAGE.name()));
        }
    }

    /**
     * Requesting a change is not the same as processing it, but the applicant must still have
     * access to the target datasource: a role label alone must not let a user file tickets
     * against a datasource the permission model never granted them.
     */
    private void checkDsAccess(String uid, long dsId) {
        List<Long> authedDsIds = this.dmResAuthService.listResByUserContainAnyAuth(uid, AuthKind.DataSource);
        if (authedDsIds == null || !authedDsIds.contains(dsId)) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.AUTH_NO_AUTH_ERROR.name(), SecDataAuthLabel.DM_DAUTH_QUERY));
        }
    }

    /**
     * Detail-page button flags must reflect the same role labels the controller enforces:
     * person membership alone is not enough, because global datasource-auth users are added
     * to the person list without the APPROVE/EXECUTE labels.
     */
    private boolean roleHasAuthLabel(String uid, String label) {
        DmAuthUserDO user = this.authDal.userMapper().queryByUid(uid);
        if (user == null || user.getRoleId() == null) {
            return false;
        }
        DmAuthRoleDO role = this.authDal.roleMapper().selectById(user.getRoleId());
        return role != null && CollectionUtils.isNotEmpty(role.getRoleAuthLabels())
               && role.getRoleAuthLabels().contains(label);
    }

    private boolean checkOperationEnableWithResult(DmApprovalDO ticketDO, String uid) {
        DmAuthUserDO rdpUserDO = authDal.userMapper().queryByUid(uid);
        DmAuthRoleDO rdpRoleDO = authDal.roleMapper().selectById(rdpUserDO.getRoleId());
        if (rdpUserDO.getAccountType() == AccountType.PRIMARY_ACCOUNT) {
            return true;
        }
        if (rdpRoleDO.getRoleAuthLabels().contains(SecRoleAuthLabel.RDP_WORKER_ORDER_EXECUTE) && ticketDO.getOwnerUid().equals(uid)) {
            return true;
        }

        List<RsAuthPersonObj> rdpTicketApproPersonDOS = this.authDal.userMapper()
            .queryApproPerson(AccountType.SUB_ACCOUNT, rdpUserDO.getParentId(), ticketDO.getBindDsId(), ticketDO.getTargetInfo());
        for (RsAuthPersonObj rdpTicketApproPersonDO : rdpTicketApproPersonDOS) {
            // Only the ticket-processing authorization counts here. queryApproPerson returns every
            // account with ANY resource grant on the path, so a read-only query grant must not
            // turn into execution-control authority over another user's job.
            if (rdpTicketApproPersonDO.getUid().equals(uid) && CollectionUtils.isNotEmpty(rdpTicketApproPersonDO.getResAuthLabel())
                && rdpTicketApproPersonDO.getResAuthLabel().contains(SecDataAuthLabel.DM_DAUTH_TICKET)) {
                return true;
            }
        }
        return false;
    }

    protected ApprovalStatus statusFromConfirmAction(DmConfirmActionType actionType, AutoExecType autoExecType) {
        switch (actionType) {
            case REFUSE: {
                return ApprovalStatus.REJECTED;
            }
            case CONFIRM: {
                if (autoExecType == AutoExecType.MANUAL_EXEC) {
                    return ApprovalStatus.FINISHED;
                } else {
                    return ApprovalStatus.WAIT_EXEC;
                }
            }
            default:
                throw new UnsupportedOperationException("Not supported confirm action type " + actionType.name());
        }
    }

    protected String execUserFromConfirmAction(DmConfirmActionType actionType, DmAuthUserDO confirmUser) {
        return switch (actionType) {
            case REFUSE -> null;
            case CONFIRM -> confirmUser.getUsername();
            default -> throw new UnsupportedOperationException("Not supported confirm action type " + actionType.name());
        };
    }

    private DmApprovalDO checkTicket(long ticketId) {
        DmApprovalDO ticketDO = this.approvalDal.approvalMapper().queryById(ticketId);
        if (ticketDO == null) {
            throw new ErrorMessageException(DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_NOT_EXIST_ERROR.name()));
        }

        return ticketDO;
    }

}
