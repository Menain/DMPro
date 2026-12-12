package com.clougence.clouddm.console.web.controller.skill;

import static com.clougence.clouddm.console.web.global.jwtsession.RequestAuth.AuthStrategy.Ignore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.constants.DmControllerUrlPrefix;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.vo.skill.SkillVersionVO;

/**
 * Serves the dbms-ai-sql skill package from the console itself.
 * <p>
 * The package is copied into the classpath at build time from {@code skills/dbms-ai-sql/}; this
 * surface is intentionally public ({@code /api/skill} is outside the JWT and AK/SK interceptor
 * prefixes) so a client can check and pull a new skill version before its credentials are usable.
 * The content is documentation and the unsigned client script only — no credentials, no business
 * data. Clients verify {@code bundleSha256} before replacing local files.
 * <p>
 * A {@code skills/dbms-ai-sql/} directory next to the running backend (or the one named by
 * {@code -Dclouddm.skill.dir}) takes precedence over the classpath copy. The directory is
 * re-scanned on every request, so replacing the four files updates the served package without a
 * rebuild or restart; bumping {@code VERSION} and the {@code SKILL.md} frontmatter is still
 * required so installed clients can detect the change.
 */
@RestController
@RequestMapping(value = DmControllerUrlPrefix.SKILL_PREFIX)
public class SkillApi {

    static final String               RESOURCE_ROOT      = "skills/dbms-ai-sql";
    static final String               SKILL_DIR_PROPERTY = "clouddm.skill.dir";
    private static final List<String> FILES              = List.of("SKILL.md", "dbms.py", "INSTALL.md", "VERSION");
    private static final long         NOT_LOADED         = Long.MIN_VALUE;

    private volatile SkillBundle cachedBundle;
    private volatile long        cachedSignature = NOT_LOADED;

    @RequestAuth(strategy = Ignore)
    @GetMapping("/version")
    public ResWebData<SkillVersionVO> version() {
        SkillBundle current = loadBundle();
        SkillVersionVO vo = new SkillVersionVO();
        vo.setVersion(current.version());
        vo.setBundleSha256(current.sha256());
        vo.setFiles(current.files());
        return ResWebDataUtils.buildSuccess(vo);
    }

    @RequestAuth(strategy = Ignore)
    @GetMapping("/bundle")
    public ResponseEntity<byte[]> bundle() {
        SkillBundle current = loadBundle();
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"dbms-ai-sql-" + current.version() + ".zip\"")
            .contentType(MediaType.parseMediaType("application/zip"))
            .body(current.bytes());
    }

    @RequestAuth(strategy = Ignore)
    @GetMapping("/files/{name}")
    public ResponseEntity<byte[]> file(@PathVariable("name") String name) {
        if (!FILES.contains(name)) {
            throw new ErrorMessageException("unknown skill file: " + name);
        }
        return ResponseEntity.ok().contentType(mediaType(name)).body(read(name, resolveSkillDir()));
    }

    private SkillBundle loadBundle() {
        Path dir = resolveSkillDir();
        long signature = dir == null ? NOT_LOADED : signature(dir);
        SkillBundle current = cachedBundle;
        if (current != null && signature == cachedSignature) {
            return current;
        }
        synchronized (this) {
            if (cachedBundle == null || signature != cachedSignature) {
                cachedBundle = build(dir);
                cachedSignature = signature;
            }
            return cachedBundle;
        }
    }

    private SkillBundle build(Path dir) {
        Map<String, byte[]> contents = new LinkedHashMap<>();
        for (String name : FILES) {
            contents.put(name, read(name, dir));
        }
        String version = new String(contents.get("VERSION"), StandardCharsets.UTF_8).trim();
        List<SkillVersionVO.SkillFileVO> files = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : contents.entrySet()) {
            SkillVersionVO.SkillFileVO file = new SkillVersionVO.SkillFileVO();
            file.setName(entry.getKey());
            file.setSize(entry.getValue().length);
            file.setSha256(sha256(entry.getValue()));
            files.add(file);
        }
        byte[] zip = zip(contents);
        return new SkillBundle(version, zip, sha256(zip), files);
    }

    /**
     * Directory holding a complete four-file skill package wins over the classpath copy: the
     * backend starts in {@code backend/}, so the repository/deployment layout puts it at
     * {@code ../skills/dbms-ai-sql}. A partial directory is ignored so a half-synced update does
     * not break the served package.
     */
    private Path resolveSkillDir() {
        List<String> candidates = new ArrayList<>();
        String configured = System.getProperty(SKILL_DIR_PROPERTY);
        if (configured != null && !configured.isBlank()) {
            candidates.add(configured);
        }
        candidates.add(RESOURCE_ROOT);
        candidates.add("../" + RESOURCE_ROOT);
        candidates.add("../../" + RESOURCE_ROOT);
        for (String candidate : candidates) {
            Path dir = Paths.get(candidate);
            if (hasAllFiles(dir)) {
                return dir;
            }
        }
        return null;
    }

    private boolean hasAllFiles(Path dir) {
        for (String name : FILES) {
            if (!Files.isRegularFile(dir.resolve(name))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Size plus modification time of the four files: cheap to compute per request and changes
     * whenever an operator replaces the package, which is what invalidates the cached bundle.
     */
    private long signature(Path dir) {
        long signature = 1L;
        for (String name : FILES) {
            Path file = dir.resolve(name);
            try {
                signature = signature * 31 + Files.getLastModifiedTime(file).toMillis();
                signature = signature * 31 + Files.size(file);
            } catch (IOException e) {
                throw new IllegalStateException("read skill file failed: " + file, e);
            }
        }
        return signature;
    }

    private byte[] read(String name, Path dir) {
        if (dir != null) {
            return readFile(dir.resolve(name));
        }
        ClassPathResource resource = new ClassPathResource(RESOURCE_ROOT + "/" + name);
        if (resource.exists()) {
            try (InputStream in = resource.getInputStream()) {
                return in.readAllBytes();
            } catch (IOException e) {
                throw new IllegalStateException("read skill resource failed: " + name, e);
            }
        }
        throw new IllegalStateException("skill resource missing: " + resource.getPath()
                                        + " and no complete skills/dbms-ai-sql directory next to the backend working directory");
    }

    private byte[] readFile(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalStateException("read skill file failed: " + file, e);
        }
    }

    private byte[] zip(Map<String, byte[]> contents) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : contents.entrySet()) {
                ZipEntry item = new ZipEntry("dbms-ai-sql/" + entry.getKey());
                item.setTime(0L);
                zip.putNextEntry(item);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException("build skill bundle failed", e);
        }
        return out.toByteArray();
    }

    private String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private MediaType mediaType(String name) {
        if (name.endsWith(".md")) {
            return MediaType.parseMediaType("text/markdown; charset=UTF-8");
        }
        if (name.endsWith(".py")) {
            return MediaType.parseMediaType("text/x-python; charset=UTF-8");
        }
        return MediaType.parseMediaType("text/plain; charset=UTF-8");
    }

    private record SkillBundle(String version, byte[] bytes, String sha256, List<SkillVersionVO.SkillFileVO> files) {
    }
}