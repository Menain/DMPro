package com.clougence.clouddm.sdk.execute.resource;

import static org.junit.Assert.*;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import com.clougence.clouddm.base.metadata.ds.ToolConfig;
import com.clougence.clouddm.sdk.execute.tools.*;

public class ToolObjectCloseTest {
    @Test
    public void ghostCloseFailureRetainsHandleAndResourceUntilRetryConfirmsExit() {
        ToolConfig config = new ToolConfig();
        config.setToolName("GHOST");
        AtomicBoolean shouldFail = new AtomicBoolean(true);
        AtomicInteger released = new AtomicInteger();
        Tool tool = failingTool(shouldFail);
        ToolObject resource = new ToolObject(config, tool);
        resource.addCloseListener(released::incrementAndGet);

        try {
            resource.close();
            fail("shutdown failure must propagate");
        } catch (IllegalStateException expected) {
            assertFalse(resource.isClose());
            assertSame(tool, resource.getTarget());
            assertEquals(0, released.get());
        }
        shouldFail.set(false);
        resource.close();
        resource.close();
        assertTrue(resource.isClose());
        assertEquals(1, released.get());
    }

    @Test
    public void otherToolsKeepBestEffortCloseBehaviour() {
        ToolConfig config = new ToolConfig();
        config.setToolName("OTHER");
        ToolObject resource = new ToolObject(config, failingTool(new AtomicBoolean(true)));
        AtomicInteger released = new AtomicInteger();
        resource.addCloseListener(released::incrementAndGet);
        resource.close();
        assertTrue(resource.isClose());
        assertEquals(1, released.get());
    }

    private static Tool failingTool(AtomicBoolean shouldFail) {
        return new Tool() {
            public void init(ToolSessionContextDTO context) {}
            public ToolResultDTO tailLog(ToolRequestDTO request) { return null; }
            public ToolResultDTO tailStatus(ToolRequestDTO request) { return null; }
            public ToolResultDTO invoke(String method, ToolRequestDTO request) { return null; }
            public void close() {
                if (shouldFail.get()) throw new IllegalStateException("process still alive");
            }
        };
    }
}
