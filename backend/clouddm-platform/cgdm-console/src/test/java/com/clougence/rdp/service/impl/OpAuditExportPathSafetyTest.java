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
package com.clougence.rdp.service.impl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.clougence.clouddm.console.web.model.fo.ExportOpAuditFO;

import jakarta.servlet.http.HttpServletResponse;

/**
 * D-04 (task 10-25-exec-safety-identity-guards M3): the operation-audit export temp files must
 * stay STRICTLY inside the application export directory. Two layers, both pinned here:
 * <ul>
 * <li><b>layer 1 — entry whitelist</b>: {@code sanitizeExportId} accepts only
 *     {@code [A-Za-z0-9_-]{1,64}} (exactly the frontend OperationLog.vue progress-correlation
 *     token shape — the external ID is KEPT, per the M3.1 investigation: the progress poller
 *     discards events whose exportId differs from the caller-generated one, so a server-forced
 *     UUID would break the correlation). {@code ../} escapes, absolute paths, NUL bytes,
 *     separators, dots and overlong values are request-level IllegalArgumentException (400
 *     semantics); blank keeps the pre-existing server-side UUID allocation;</li>
 * <li><b>layer 2 — canonical containment</b>: {@code isInsideExportDir} requires the canonical
 *     path to start with {@code exportDir + separator} (the dir itself and sibling-prefix traps
 *     like {@code exportEvil/} fail; unnormalizable paths fail closed). The check GUARDS the try
 *     block in exportAuditLog, so the finally deleteQuietly can only ever see contained files —
 *     an escaped-path deletion is structurally unreachable.</li>
 * </ul>
 * Discipline: JUnit4 + hand-written mocks + a real temp directory (no Spring context / MockMvc /
 * mockStatic; no real credentials).
 */
public class OpAuditExportPathSafetyTest {

    private File tempRoot;   // stands in for GlobalConfUtils.getAppDataHome()
    private File exportDir;  // tempRoot/export

    @Before
    public void setUp() throws Exception {
        tempRoot = Files.createTempDirectory("opaudit-export-safety").toFile();
        exportDir = new File(tempRoot, "export");
        assertTrue(exportDir.mkdirs());
    }

    @After
    public void tearDown() throws Exception {
        if (tempRoot != null && tempRoot.exists()) {
            try (Stream<java.nio.file.Path> walk = Files.walk(tempRoot.toPath())) {
                walk.sorted(Comparator.reverseOrder()).map(java.nio.file.Path::toFile).forEach(File::delete);
            }
        }
    }

    // ==================================================================================
    // layer 1 — the entry whitelist matrix
    // ==================================================================================

    private static void assertRejected(String rawExportId) {
        try {
            RdpOpAuditServiceImpl.sanitizeExportId(rawExportId);
            fail("exportId must be rejected at request level: <" + rawExportId + ">");
        } catch (IllegalArgumentException expected) {
            assertTrue("the rejection names the whitelist contract",
                expected.getMessage().contains("[A-Za-z0-9_-]{1,64}"));
        }
    }

    @Test
    public void sanitizeExportId_traversalAndAbsolutePaths_rejected() {
        assertRejected("../evil");                       // parent escape
        assertRejected("..%2Fevil");                     // encoded separator — % is not whitelisted
        assertRejected("a/b");                           // nested path
        assertRejected("a\\b");                          // windows separator
        assertRejected("/tmp/evil");                     // absolute path
        assertRejected("C:\\evil");                      // windows absolute
        assertRejected("../../../../etc/passwd");        // deep escape
    }

    @Test
    public void sanitizeExportId_nulByteAndIllegalChars_rejected() {
        assertRejected("a\u0000b");                      // NUL byte (the truncation trick)
        assertRejected("id.csv");                        // dot — no extension smuggling
        assertRejected(".");
        assertRejected("..");
        assertRejected("a b");                           // space
        assertRejected("id;rm -rf ~");                   // shell metacharacters
        assertRejected("导出文件");                       // non-ASCII
        assertRejected("id\nx");                         // control character
    }

    @Test
    public void sanitizeExportId_overlong_rejected_boundary64Accepted() {
        String chars64 = "a".repeat(64);
        assertEquals("64 chars is the inclusive upper bound", chars64,
            RdpOpAuditServiceImpl.sanitizeExportId(chars64));
        assertRejected("a".repeat(65));
    }

    @Test
    public void sanitizeExportId_legalTokens_verbatim_noBehaviorChange() {
        // 合法 UUID/前端关联键行为不变: a legal id is returned VERBATIM (the progress poller's
        // correlation key must survive untouched)
        String uuid = UUID.randomUUID().toString();
        assertEquals(uuid, RdpOpAuditServiceImpl.sanitizeExportId(uuid));
        String frontendShape = System.currentTimeMillis() + "-1a2b3c4d"; // OperationLog.vue token
        assertEquals(frontendShape, RdpOpAuditServiceImpl.sanitizeExportId(frontendShape));
        assertEquals("a", RdpOpAuditServiceImpl.sanitizeExportId("a"));
        assertEquals("A_b-9", RdpOpAuditServiceImpl.sanitizeExportId("A_b-9"));
    }

    @Test
    public void sanitizeExportId_blank_serverSideUuid_preExistingShape() {
        for (String blank : new String[] { null, "", "   " }) {
            String generated = RdpOpAuditServiceImpl.sanitizeExportId(blank);
            assertTrue("the fallback stays a plain UUID (pre-existing behavior)",
                RdpOpAuditServiceImpl.EXPORT_ID_PATTERN.matcher(generated).matches());
            assertEquals(36, generated.length());
        }
        assertNotEquals(RdpOpAuditServiceImpl.sanitizeExportId(null),
            RdpOpAuditServiceImpl.sanitizeExportId(null));
    }

    // ==================================================================================
    // layer 2 — the canonical containment matrix
    // ==================================================================================

    @Test
    public void isInsideExportDir_containedFiles_true() {
        assertTrue(RdpOpAuditServiceImpl.isInsideExportDir(
            new File(exportDir, UUID.randomUUID() + ".resultset"), exportDir));
        assertTrue(RdpOpAuditServiceImpl.isInsideExportDir(
            new File(exportDir, UUID.randomUUID() + ".csv"), exportDir));
        // a nested subdir still counts as inside (the prefix carries the separator)
        assertTrue(RdpOpAuditServiceImpl.isInsideExportDir(
            new File(new File(exportDir, "sub"), "f.resultset"), exportDir));
    }

    @Test
    public void isInsideExportDir_escapedAndSiblingPrefix_false() {
        assertFalse("the ../ escape is caught AFTER canonicalization (the file need not exist)",
            RdpOpAuditServiceImpl.isInsideExportDir(new File(exportDir, "../escaped.resultset"), exportDir));
        assertFalse("absolute outside path",
            RdpOpAuditServiceImpl.isInsideExportDir(new File("/etc/passwd"), exportDir));
        // the sibling name-prefix trap: ".../exportEvil/f" shares the "export" text prefix but is
        // NOT inside — the separator-inclusive prefix rejects it
        File sibling = new File(tempRoot, "exportEvil");
        assertFalse(RdpOpAuditServiceImpl.isInsideExportDir(new File(sibling, "f.resultset"), exportDir));
        assertFalse("the directory itself is not 'inside'",
            RdpOpAuditServiceImpl.isInsideExportDir(exportDir, exportDir));
    }

    // ==================================================================================
    // entry wiring — exportAuditLog rejects at request level, before ANY file object / side
    // effect; the finally cleanup never sees an escaped path (it is unreachable for one).
    // ==================================================================================

    @Test
    public void exportAuditLog_illegalExportId_rejectedAtEntry_beforeAnyDependencyOrFile() throws Exception {
        // the service is instantiated BARE (no dal injected): an NPE would prove the validation
        // is not the first statement — the IAE proves the escape never reaches File construction
        RdpOpAuditServiceImpl service = new RdpOpAuditServiceImpl();
        File canary = new File(tempRoot, "evil.resultset"); // the "../evil" target OUTSIDE exportDir
        Files.writeString(canary.toPath(), "canary", StandardCharsets.UTF_8);

        ExportOpAuditFO fo = new ExportOpAuditFO();
        fo.setExportId("../evil");
        fo.setFormatName("csv");
        fo.setPuid("puid-test");
        try {
            service.exportAuditLog(fo, mock(HttpServletResponse.class));
            fail("the traversal exportId must be rejected at request level");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("exportId"));
        }

        assertTrue("no out-of-bounds file was touched/deleted (the finally never ran on it)",
            canary.exists());
    }

    @Test
    public void exportAuditLog_legalExportId_passesLayer1_flowProceedsUnchanged() {
        // 合法 UUID 行为不变: with a legal exportId the entry validation passes and the flow
        // proceeds into the pre-existing formatName/convert branch (here: the blank-formatName
        // rejection — thrown AFTER the exportId layer, proving a legal id is not interfered with)
        RdpOpAuditServiceImpl service = new RdpOpAuditServiceImpl();
        ExportOpAuditFO fo = new ExportOpAuditFO();
        fo.setExportId(UUID.randomUUID().toString());
        fo.setFormatName("  ");
        fo.setPuid("puid-test");
        try {
            service.exportAuditLog(fo, mock(HttpServletResponse.class));
            fail("the blank formatName must keep its pre-existing rejection");
        } catch (IllegalArgumentException expected) {
            assertTrue("the flow reached the formatName guard (the exportId layer passed)",
                expected.getMessage().contains("formatName"));
        }
    }
}
