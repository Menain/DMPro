package com.clougence.clouddm.console.web.service.ghost;

import java.util.List;
import java.util.Locale;
import com.clougence.clouddm.console.web.service.ghost.asyntask.GhostAsyncTaskConfig;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAsyncTaskDO;
import com.clougence.utils.JsonUtils;

/** Admission is serialized by GhostServiceImpl, across all users and execution nodes. */
final class GhostExecutionAdmission {
    private GhostExecutionAdmission() {}

    static String targetKey(String identity, String database, String table) {
        if (identity == null || !identity.matches("[a-fA-F0-9-]+\\|[012]")) {
            throw new IllegalStateException("cannot resolve MySQL server identity for gh-ost queue");
        }
        if (!identity.endsWith("|0")) {
            database = database.toLowerCase(Locale.ROOT);
            table = table.toLowerCase(Locale.ROOT);
        }
        return identity.toLowerCase(Locale.ROOT) + "|" + database + "|" + table;
    }

    static boolean canStart(DmExecAsyncTaskDO task, GhostAsyncTaskConfig cfg,
                            List<DmExecAsyncTaskDO> candidates, int limit) {
        int running = 0;
        for (var other : candidates) {
            if (task.getId().equals(other.getId())) continue;
            var otherCfg = JsonUtils.toObj(other.getConfigData(), GhostAsyncTaskConfig.class);
            if (otherCfg == null) return false;
            String state = otherCfg.getDispatchState();
            boolean queued = "QUEUED".equals(state);
            // STARTING is an uncertain external side effect, even when its task is terminal.
            boolean active = "STARTING".equals(state) || "LAUNCHED".equals(state) || (!queued && !"CLOSED".equals(state) && !"CANCELLED".equals(state)
                && !"COMPLETED".equals(otherCfg.getLastStatus())
                && !"FAILED".equals(otherCfg.getLastStatus())
                && !"ABORTED".equals(otherCfg.getLastStatus()));
            if (active) running++;
            // Old in-flight tasks have no physical key: serialize new launches until they end.
            if (active && (otherCfg.getTargetKey() == null || cfg.getTargetKey().equals(otherCfg.getTargetKey()))) return false;
            if (queued && other.getId() < task.getId() && cfg.getTargetKey().equals(otherCfg.getTargetKey())) return false;
        }
        return running < limit;
    }
}
