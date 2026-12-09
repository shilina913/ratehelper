package com.ratehelper;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

@RestController
@RequestMapping(value = "/api/workspaces/{workspaceId}/skills", headers = "X-RateHelper=workspace")
public class WorkspaceSkills {
    private static final int TEXT_LIMIT = 64 * 1024;
    private static final int ZIP_LIMIT = 5 * 1024 * 1024;
    private static final Pattern SKILL_FILE = Pattern.compile("^(?:[^./\\\\][^/\\\\]*/)?SKILL\\.md$");
    private static final Pattern FRONTMATTER = Pattern.compile("\\A---\\R(.*?)\\R---(?:\\R|\\z)(.*)", Pattern.DOTALL);

    record Skill(String id, String name, String description, String content, boolean enabled) {}
    record Settings(Skill skill, boolean bankEnabled) {}
    record Toggle(boolean enabled, String skillId) {}

    private final Path directory;
    private final ObjectMapper mapper;
    private final WorkspaceController workspaces;
    private final org.springframework.beans.factory.ObjectProvider<PluginController> plugins;

    public WorkspaceSkills(@Value("${ratehelper.root}") String root, ObjectMapper mapper,
                           WorkspaceController workspaces, org.springframework.beans.factory.ObjectProvider<PluginController> plugins) throws IOException {
        this.directory = Path.of(root).toRealPath().resolve(".ratehelper");
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid settings directory");
        this.mapper = mapper;
        this.workspaces = workspaces;
        this.plugins = plugins;
    }

    static boolean validWorkspace(String id) {
        return id != null && id.matches("(?:fx|empty|dir-[0-9]+|disk-[0-9a-f-]{36})");
    }

    private Path file(String id) {
        if (!validWorkspace(id)) throw invalid("工作区标识无效。");
        return directory.resolve(id + ".json");
    }

    private void checkDirectory(String id, String path) throws IOException {
        file(id);
        if (id.startsWith("disk-") && !id.equals("disk-" + workspaces.open(path).id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目录与当前工作区不匹配。");
    }

    synchronized Settings settings(String id) throws IOException {
        Path file = file(id);
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return new Settings(null, id.equals("fx"));
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return mapper.readValue(input, Settings.class);
        }
    }

    private Settings write(String id, Settings settings) throws IOException {
        Path temporary = Files.createTempFile(directory, "settings-", ".tmp");
        try {
            mapper.writeValue(temporary.toFile(), settings);
            Files.move(temporary, file(id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return settings;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @GetMapping
    Settings list(@PathVariable String workspaceId, @RequestParam(required = false) String path) throws IOException {
        checkDirectory(workspaceId, path);
        return settings(workspaceId);
    }

    @PostMapping(consumes = "multipart/form-data")
    Settings install(@PathVariable String workspaceId, @RequestParam(required = false) String path,
                     @RequestParam MultipartFile file) throws IOException {
        checkDirectory(workspaceId, path);
        Skill skill = readSkill(file);
        synchronized (this) {
            return write(workspaceId, new Settings(skill, settings(workspaceId).bankEnabled()));
        }
    }

    @PutMapping
    synchronized Settings toggle(@PathVariable String workspaceId, @RequestParam(required = false) String path,
                                 @RequestBody Toggle toggle) throws IOException {
        checkDirectory(workspaceId, path);
        Settings current = settings(workspaceId);
        Skill skill = current.skill();
        if (skill == null || !skill.id().equals(toggle.skillId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Skill 已更换，请刷新后重试。");
        return write(workspaceId, new Settings(
                new Skill(skill.id(), skill.name(), skill.description(), skill.content(), toggle.enabled()),
                current.bankEnabled()));
    }

    @PutMapping("/bank")
    Settings bank(@PathVariable String workspaceId, @RequestParam(required = false) String path,
                               @RequestBody Toggle toggle) throws IOException {
        checkDirectory(workspaceId, path);
        plugins.getObject().toggleExisting(workspaceId, toggle.enabled());
        synchronized (this) {
            return write(workspaceId, new Settings(settings(workspaceId).skill(), toggle.enabled()));
        }
    }

    private Skill readSkill(MultipartFile upload) throws IOException {
        if (upload.isEmpty() || upload.getSize() > ZIP_LIMIT) throw invalid("请选择不超过 5 MB 的 ZIP。");
        Path temporary = Files.createTempFile(directory, "skill-", ".zip");
        try {
            upload.transferTo(temporary);
            try (var zip = new ZipFile(temporary.toFile(), StandardCharsets.UTF_8)) {
                if (zip.size() > 300) throw invalid("ZIP 内最多允许 300 个条目。");
                var matches = zip.stream().filter(entry -> !entry.isDirectory())
                        .filter(entry -> SKILL_FILE.matcher(entry.getName()).matches()).toList();
                if (matches.isEmpty()) throw invalid("ZIP 中缺少 SKILL.md。");
                if (matches.size() != 1) throw invalid("ZIP 中必须只有一份可安装的 SKILL.md。");
                try (var input = zip.getInputStream(matches.getFirst())) {
                    byte[] bytes = input.readNBytes(TEXT_LIMIT + 1);
                    if (bytes.length > TEXT_LIMIT) throw invalid("SKILL.md 最大支持 64 KB。");
                    return parse(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString());
                }
            }
        } catch (ZipException | IllegalArgumentException failure) {
            throw invalid("无法读取 ZIP 文件。");
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Skill parse(String text) {
        var header = FRONTMATTER.matcher(text.replaceFirst("^\\uFEFF", ""));
        if (!header.matches()) throw invalid("SKILL.md 需要 YAML 元数据和正文。");
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        Object raw;
        try {
            raw = new Yaml(new SafeConstructor(options)).load(header.group(1));
        } catch (YAMLException failure) {
            throw invalid("SKILL.md 元数据格式无效。");
        }
        String content = header.group(2).strip();
        if (!(raw instanceof Map<?, ?> fields) || !(fields.get("name") instanceof String name)
                || name.isBlank() || name.length() > 80 || !(fields.get("description") instanceof String description)
                || description.isBlank() || description.length() > 1024 || content.isBlank())
            throw invalid("SKILL.md 需要有效的 name、description 和正文。");
        return new Skill(UUID.randomUUID().toString(), name.strip(), description.strip(), content, true);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> rejection(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason()));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<Map<String, String>> unavailable(IOException failure) {
        return ResponseEntity.internalServerError().body(Map.of("message", "无法读取或保存工作区 Skill。"));
    }
}
