package com.clougence.clouddm.console.web.component.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.governance.RiskLevel;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerPreviewFO;
import com.clougence.clouddm.console.web.model.fo.ownership.OwnershipFilterFO;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeLedgerPreviewVO;
import com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO;
import com.clougence.clouddm.console.web.service.governance.GovLedgerService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.utils.JsonUtils;
import lombok.extern.slf4j.Slf4j;

/** Selection-stage page of the single 16-char public link. */
@Service
@Slf4j
public class TicketSelectionPublicLinkService {
    @Resource private ApprovalDal approvalDal;
    @Resource private TicketDbStmtDal ticketDbStmtDal;
    @Resource private GovLedgerService govLedgerService;
    @Resource private ReleasePublicLinkService releasePublicLinkService;
    @Resource private com.clougence.clouddm.console.web.component.publiclink.PublicSnapshotWriter snapshotWriter;

    public record Grant(String puid, List<Long> ticketIds, long expiresAt) {}

    public OpenDbChangeLedgerPreviewVO create(String puid, DbChangeLedgerPreviewFO fo) {
        requireIds(fo.getTicketIds());
        List<Long> ids = fo.getTicketIds().stream().sorted().toList();
        Map<Long, DmApprovalDO> tickets = load(puid, ids);
        String risk = aggregate(ids.stream().map(tickets::get).toList());
        Long groupId = tickets.get(ids.get(0)).getProjectGroupId();
        if (groupId == null || tickets.values().stream().anyMatch(t -> !Objects.equals(groupId, t.getProjectGroupId()))) {
            throw new ErrorMessageException("Selected tickets must belong to the same project group");
        }
        OwnershipFilterFO filter = new OwnershipFilterFO();
        filter.setProjectGroupId(groupId);
        var candidates = govLedgerService.list(puid, filter).stream().filter(row -> !row.isPromoted())
            .map(row -> row.getTicketId()).collect(java.util.stream.Collectors.toSet());
        if (!candidates.containsAll(ids)) {
            throw new ErrorMessageException("Selected tickets are no longer available in the ledger; refresh and reselect");
        }
        // One 16-char token covers selection, approval and execution: reserve it with the ticket
        // set now, render the selection page, and let create-by-token bind the same token later.
        var reserved = releasePublicLinkService.reserveSelectionLink(puid, ids);
        log.info("[TicketPreview] requestId={}, stage=link_resolved, puid={}, ticketIds={}, riskLevel={}",
            org.slf4j.MDC.get("requestId"), puid, ids, risk);
        PublicTicketSelectionVO selection = detailFor(puid, ids, reserved.expiresAt());
        // Fail the request when the page cannot be written: a returned link must be readable.
        snapshotWriter.writeSelectionAtReleasePath(reserved.token(), selection);
        return new OpenDbChangeLedgerPreviewVO(risk, releasePublicLinkService.selectionLink(reserved.token()));
    }

    private PublicTicketSelectionVO detailFor(String puid, List<Long> ids, long expiresAt) {
        Map<Long, DmApprovalDO> rows = load(puid, ids);
        List<PublicTicketSelectionVO.Ticket> tickets = new ArrayList<>();
        for (Long id : ids) {
            DmApprovalDO row = rows.get(id);
            ApprovalMO mo = JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class);
            List<PublicTicketSelectionVO.Group> groups = ticketDbStmtDal.stmtMapper().queryByTicketId(id).stream()
                .map(g -> new PublicTicketSelectionVO.Group(Long.toString(g.getId()), g.getDbName(), g.getSqlContent(),
                    g.getExecStatus())).toList();
            tickets.add(new PublicTicketSelectionVO.Ticket(Long.toString(id), row.getTicketTitle(), mo.getTicketType(),
                row.getTicketStatus() == null ? null : row.getTicketStatus().name(), mo.getProjectName(),
                mo.getProjectGroupName(), label(level(mo)), groups));
        }
        return new PublicTicketSelectionVO(aggregate(ids.stream().map(rows::get).toList()), expiresAt, tickets);
    }

    /** Command caller authentication remains mandatory; the token only locates the source set. */
    public Grant resolveForRelease(String puid, String token) {
        var grant = releasePublicLinkService.resolveSelectionToken(puid, token);
        load(puid, grant.ticketIds());
        return new Grant(grant.puid(), grant.ticketIds(), grant.expiresAt());
    }

    private Map<Long, DmApprovalDO> load(String puid, List<Long> ids) {
        Map<Long, DmApprovalDO> result = new HashMap<>();
        for (DmApprovalDO row : approvalDal.approvalMapper().selectBatchIds(ids)) {
            if (!Objects.equals(puid, row.getPrimaryUid()) || row.getApproBiz() != ApprovalBiz.DM_CHANGE) throw invalid();
            ApprovalMO mo = JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class);
            if (mo == null || !("PRE_DDL".equals(mo.getTicketType()) || "PROD_DML".equals(mo.getTicketType()))) throw invalid();
            result.put(row.getId(), row);
        }
        if (result.size() != ids.size()) throw invalid();
        return result;
    }

    private String aggregate(List<DmApprovalDO> tickets) {
        RiskLevel risk = RiskLevel.LOW;
        for (DmApprovalDO row : tickets) risk = RiskLevel.max(risk, level(JsonUtils.toObj(row.getTicketInfo(), ApprovalMO.class)));
        return label(risk);
    }

    private RiskLevel level(ApprovalMO mo) {
        try { return RiskLevel.valueOf(mo.getRiskLevel()); }
        catch (IllegalArgumentException | NullPointerException ignored) { return RiskLevel.LOW; }
    }

    private String label(RiskLevel level) {
        return switch (level) { case LOW -> "低"; case MEDIUM -> "中"; case HIGH -> "高"; case CRITICAL -> "极高"; };
    }

    private void requireIds(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 50 || ids.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(ids).size() != ids.size()) {
            throw new ErrorMessageException("ticketIds must contain 1 to 50 distinct positive ticket IDs");
        }
    }

    private ErrorMessageException invalid() { return new ErrorMessageException("Ticket preview link or selection is invalid or expired"); }
}
