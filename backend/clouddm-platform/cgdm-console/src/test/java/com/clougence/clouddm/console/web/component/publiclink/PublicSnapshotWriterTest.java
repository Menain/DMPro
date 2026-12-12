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
package com.clougence.clouddm.console.web.component.publiclink;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.component.config.ConsoleConfig;
import com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.ProdReleaseDetailVO;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Static pages must be self-contained, escaped, and addressable only by the exact token name. */
public class PublicSnapshotWriterTest {

    private static final String RELEASE_TOKEN = "aB1234567890cDef";

    @Rule
    public TemporaryFolder      folder          = new TemporaryFolder();

    private PublicSnapshotWriter writer;
    private Path                 root;

    @Before
    public void setUp() throws Exception {
        root = folder.newFolder("snapshots").toPath();
        ConsoleConfig config = mock(ConsoleConfig.class);
        when(config.getReleasePublicSnapshotDir()).thenReturn(root.toString());
        writer = new PublicSnapshotWriter();
        ReflectionTestUtils.setField(writer, "config", config);
        writer.init();
    }

    @Test
    public void releasePageEscapesSqlAndRendersStatus() throws Exception {
        ProdReleaseDetailVO detail = new ProdReleaseDetailVO();
        detail.setReleaseNo("REL-1");
        detail.setTitle("变更<script>alert(1)</script>");
        detail.setStatus("APPROVING");
        ProdReleaseDetailVO.StmtGroup group = new ProdReleaseDetailVO.StmtGroup();
        group.setProdDbName("orders");
        ProdReleaseDetailVO.StmtEntry stmt = new ProdReleaseDetailVO.StmtEntry();
        stmt.setSeq(1);
        stmt.setSqlContent("ALTER TABLE t ADD COLUMN c INT; -- <script>alert(2)</script>");
        stmt.setExecStatus("PENDING");
        group.setStmts(List.of(stmt));
        detail.setStmtGroups(List.of(group));

        writer.writeRelease(RELEASE_TOKEN, detail);

        String html = Files.readString(root.resolve("public/release").resolve(RELEASE_TOKEN + ".html"), StandardCharsets.UTF_8);
        assertTrue(html.contains("审批中"));
        assertTrue(html.contains("orders"));
        assertTrue(html.contains("&lt;script&gt;alert(2)&lt;/script&gt;"));
        assertFalse(html.contains("<script>alert(2)</script>"));
        assertFalse(html.contains("http://"));
        assertFalse(html.contains("https://"));
    }

    @Test
    public void selectionPageCanBeServedAtTheReleaseTokenPath() throws Exception {
        PublicTicketSelectionVO selection = new PublicTicketSelectionVO("高", System.currentTimeMillis() + 86_400_000L,
            List.of(new PublicTicketSelectionVO.Ticket("12", "工单标题", "PROD_DML", "WAIT_RELEASE", "项目", "项目组", "高",
                List.of(new PublicTicketSelectionVO.Group("1", "orders", "UPDATE orders SET active=1", "PENDING")))));

        writer.writeSelectionAtReleasePath(RELEASE_TOKEN, selection);

        String html = Files.readString(root.resolve("public/release").resolve(RELEASE_TOKEN + ".html"), StandardCharsets.UTF_8);
        assertTrue(html.contains("工单标题"));
        assertTrue(html.contains("UPDATE orders SET active=1"));
        assertFalse(Files.exists(root.resolve("public/tickets")));
    }

    @Test
    public void invalidTokenNeverBecomesAFilename() {
        writer.writeRelease("../escape", new ProdReleaseDetailVO());
        writer.writeSelectionAtReleasePath("../../etc/passwd", new PublicTicketSelectionVO("低", 0L, List.of()));

        assertFalse(Files.exists(root.resolve("public")));
    }
}