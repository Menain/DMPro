package com.clougence.clouddm.console.web.service.ghost;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;
import com.clougence.clouddm.console.web.service.ghost.asyntask.GhostAsyncTaskConfig;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAsyncTaskDO;
import com.clougence.utils.JsonUtils;

public class GhostExecutionAdmissionTest {
    private DmExecAsyncTaskDO row(long id, String state, String key, String status) {
        var cfg = new GhostAsyncTaskConfig();
        cfg.setDispatchState(state);
        cfg.setTargetKey(key);
        cfg.setLastStatus(status);
        var row = new DmExecAsyncTaskDO();
        row.setId(id);
        row.setConfigData(JsonUtils.toJson(cfg));
        return row;
    }

    private boolean admitted(int limit, DmExecAsyncTaskDO... others) {
        var candidate = row(10, "QUEUED", "server|db|table", "QUEUED");
        return GhostExecutionAdmission.canStart(candidate,
            JsonUtils.toObj(candidate.getConfigData(), GhostAsyncTaskConfig.class), List.of(others), limit);
    }

    @Test public void capacityAndLiveResizing() {
        var a = row(1, "LAUNCHED", "a", "RUNNING");
        var b = row(2, "LAUNCHED", "b", "PAUSED");
        assertFalse(admitted(2, a, b));
        assertTrue(admitted(3, a, b));
        assertFalse(admitted(1, a, b));
    }

    @Test public void sameTableSerializesEvenWhenCapacityIsFree() {
        assertFalse(admitted(20, row(1, "LAUNCHED", "server|db|table", "RUNNING")));
        assertTrue(admitted(20, row(1, "LAUNCHED", "server|db|another", "RUNNING")));
    }

    @Test public void sameTableUsesEnqueueOrderWithoutBlockingUnrelatedTables() {
        assertFalse(admitted(20, row(1, "QUEUED", "server|db|table", "QUEUED")));
        assertTrue(admitted(20, row(11, "QUEUED", "server|db|table", "QUEUED")));
        assertTrue(admitted(20, row(1, "QUEUED", "another", "QUEUED")));
    }

    @Test public void completedRetainedSessionDoesNotConsumeCapacity() {
        assertTrue(admitted(1, row(1, "TERMINAL", "server|db|table", "COMPLETED")));
        assertTrue(admitted(1, row(1, "CANCELLED", "server|db|table", "ABORTED")));
    }

    @Test public void unknownStartKeepsReservationEvenWithFailedTrackingTask() {
        assertFalse(admitted(20, row(1, "STARTING", "server|db|table", "FAILED")));
        assertFalse(admitted(1, row(1, "STARTING", "other", "FAILED")));
        assertTrue(admitted(1, row(1, "CLOSED", "server|db|table", "FAILED")));
    }

    @Test public void legacyLiveTaskWithoutPhysicalKeyBlocksNewStarts() {
        assertFalse(admitted(20, row(1, null, null, "RUNNING")));
        assertTrue(admitted(20, row(1, null, null, "COMPLETED")));
    }

    @Test public void physicalIdentityPreservesMySqlIdentifierCaseRules() {
        assertEquals("abcd-1234|1|db|table", GhostExecutionAdmission.targetKey("abcd-1234|1", "DB", "Table"));
        assertEquals("abcd-1234|0|DB|Table", GhostExecutionAdmission.targetKey("abcd-1234|0", "DB", "Table"));
    }

    @Test(expected = IllegalStateException.class) public void missingPhysicalIdentityFailsClosed() {
        GhostExecutionAdmission.targetKey(null, "db", "table");
    }
}
