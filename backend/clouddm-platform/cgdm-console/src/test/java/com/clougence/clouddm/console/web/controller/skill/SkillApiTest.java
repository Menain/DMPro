package com.clougence.clouddm.console.web.controller.skill;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.Test;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.vo.skill.SkillVersionVO;

public class SkillApiTest {

    @Test
    public void version_exposesVersionAndManifest() {
        SkillVersionVO vo = new SkillApi().version().getData();

        assertFalse(vo.getVersion().isEmpty());
        assertEquals(4, vo.getFiles().size());
        assertEquals(64, vo.getBundleSha256().length());
        assertTrue(vo.getFiles().stream().anyMatch(file -> "dbms.py".equals(file.getName())));
    }

    @Test
    public void bundle_isZipWithAllSkillFiles() throws Exception {
        SkillApi api = new SkillApi();
        byte[] zip = api.bundle().getBody();

        Set<String> names = new HashSet<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                names.add(entry.getName());
            }
        }

        assertEquals(Set.of("dbms-ai-sql/SKILL.md", "dbms-ai-sql/dbms.py",
            "dbms-ai-sql/INSTALL.md", "dbms-ai-sql/VERSION"), names);
        assertEquals(api.version().getData().getBundleSha256(), sha256(zip));
    }

    @Test
    public void version_matchesSkillFrontmatter() {
        SkillApi api = new SkillApi();
        String version = api.version().getData().getVersion();
        String skill = new String(api.file("SKILL.md").getBody(), StandardCharsets.UTF_8);
        assertTrue("SKILL.md frontmatter must carry version " + version,
            skill.contains("version: " + version));
    }

    @Test
    public void file_servesSkillDoc() {
        String body = new String(new SkillApi().file("SKILL.md").getBody(), StandardCharsets.UTF_8);
        assertTrue(body.contains("# DBMS AI SQL"));
    }

    @Test
    public void file_rejectsUnknownName() {
        try {
            new SkillApi().file("../VERSION");
            fail("must reject files outside the manifest");
        } catch (ErrorMessageException expected) {
        }
    }

    @Test
    public void version_reloadsFromSkillDirectoryWithoutRestart() throws Exception {
        Path dir = Files.createTempDirectory("skill-dir-");
        writePackage(dir, "9.9.9");
        System.setProperty(SkillApi.SKILL_DIR_PROPERTY, dir.toString());
        try {
            SkillApi api = new SkillApi();
            assertEquals("9.9.9", api.version().getData().getVersion());

            writePackage(dir, "9.9.10");
            assertEquals("9.9.10", api.version().getData().getVersion());
        } finally {
            System.clearProperty(SkillApi.SKILL_DIR_PROPERTY);
        }
    }

    @Test
    public void version_ignoresIncompleteSkillDirectory() throws Exception {
        Path dir = Files.createTempDirectory("skill-dir-partial-");
        Files.writeString(dir.resolve("VERSION"), "0.0.1\n", StandardCharsets.UTF_8);
        System.setProperty(SkillApi.SKILL_DIR_PROPERTY, dir.toString());
        try {
            SkillVersionVO vo = new SkillApi().version().getData();
            assertFalse("0.0.1".equals(vo.getVersion()));
            assertEquals(4, vo.getFiles().size());
        } finally {
            System.clearProperty(SkillApi.SKILL_DIR_PROPERTY);
        }
    }

    private void writePackage(Path dir, String version) throws Exception {
        Files.writeString(dir.resolve("SKILL.md"), "# DBMS AI SQL\nversion: " + version + "\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("dbms.py"), "# client\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("INSTALL.md"), "# install\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("VERSION"), version + "\n", StandardCharsets.UTF_8);
    }

    private String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}