package com.clougence.clouddm.console.web.component.governance;

import java.util.List;
import java.util.Objects;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseStmtDO;
import com.clougence.clouddm.platform.dal.model.prodrelease.ReleaseExecutionMode;
import com.clougence.utils.JsonUtils;

/** Shared ticket boundary for initial dispatch, completion callbacks and recovery sweeps. */
public final class ReleaseExecutionPolicy {
    private ReleaseExecutionPolicy() {}

    public static ReleaseExecutionMode mode(DmProdReleaseDO release) {
        return release.getExecutionMode() == null ? ReleaseExecutionMode.AUTO : release.getExecutionMode();
    }

    public static boolean perTicket(DmProdReleaseDO release) {
        return mode(release) == ReleaseExecutionMode.PER_TICKET_CONFIRM;
    }

    public static List<Long> ticketOrder(DmProdReleaseDO release) {
        if (release.getExecutionTicketOrder() == null) return List.of();
        return JsonUtils.toListUseType(release.getExecutionTicketOrder(), Long.class);
    }

    public static Long nextTicket(DmProdReleaseDO release, List<DmProdReleaseStmtDO> stmts) {
        List<Long> order = ticketOrder(release);
        if (order.isEmpty() || stmts.stream().anyMatch(s -> !order.contains(s.getSourceTicketId()))) {
            throw new IllegalStateException("Release source ticket execution order is missing or invalid");
        }
        return order.stream().filter(id -> stmts.stream().anyMatch(s ->
            Objects.equals(id, s.getSourceTicketId()) && !"SUCCESS".equals(s.getExecStatus())))
            .findFirst().orElse(null);
    }

    public static boolean allows(DmProdReleaseDO release, DmProdReleaseStmtDO stmt) {
        return !perTicket(release) || (release.getActiveTicketId() != null
            && Objects.equals(release.getActiveTicketId(), stmt.getSourceTicketId()));
    }

    public static boolean activeTicketComplete(DmProdReleaseDO release, List<DmProdReleaseStmtDO> stmts) {
        if (!perTicket(release) || release.getActiveTicketId() == null) return false;
        var current = stmts.stream().filter(s -> allows(release, s)).toList();
        return !current.isEmpty() && current.stream().allMatch(s -> "SUCCESS".equals(s.getExecStatus()));
    }
}
