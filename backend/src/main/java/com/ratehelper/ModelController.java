package com.ratehelper;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(value = "/api/workspaces/{workspaceId}/models", headers = "X-RateHelper=workspace")
public class ModelController {
    record Draft(String url, String name, String apiKey) {}
    record ModelInfo(String id, String url, String name, boolean hasKey) {}
    private record Stored(String url, String name, String apiKey) {
        ModelInfo info(String id) {
            return new ModelInfo(id, url, name, !apiKey.isBlank());
        }
    }
    record Selected(ModelInfo info, OpenAIChatModel model, String apiKey) {
        String redact(String text) {
            return text.replace(apiKey, "[已隐藏]");
        }
    }

    private final boolean enabled;
    private final Stored fallback;
    private final ObjectMapper mapper;
    private final WorkspaceController workspaces;
    private final Path directory;

    public ModelController(WorkspaceController workspaces, ObjectMapper mapper,
                           @Value("${ratehelper.root}") String root,
                           @Value("${ratehelper.chat.enabled}") boolean enabled,
                           @Value("${ratehelper.chat.api-key}") String key,
                           @Value("${ratehelper.chat.base-url}") String url,
                           @Value("${ratehelper.chat.model}") String name) {
        this.workspaces = workspaces;
        this.mapper = mapper;
        this.enabled = enabled;
        this.fallback = new Stored(url, name, key);
        this.directory = Path.of(root).toAbsolutePath().resolve(".ratehelper/model-config");
    }

    void requireEnabled() {
        if (!enabled) throw error(HttpStatus.SERVICE_UNAVAILABLE, "后端大模型调用已关闭。");
    }

    @GetMapping
    List<ModelInfo> list(@PathVariable String workspaceId, @RequestParam(required = false) String path) throws IOException {
        checkWorkspace(workspaceId, path);
        return List.of(read(workspaceId, "balanced").info("balanced"), read(workspaceId, "fast").info("fast"));
    }

    @PutMapping("/{slot}")
    synchronized ModelInfo save(@PathVariable String workspaceId, @PathVariable String slot,
                                @RequestParam(required = false) String path, @RequestBody Draft draft) throws IOException {
        checkWorkspace(workspaceId, path);
        Stored next = validated(workspaceId, slot, draft);
        Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Model directory unavailable");
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        Path temporary = Files.createTempFile(directory, "model-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            mapper.writeValue(temporary.toFile(), next);
            Files.move(temporary, file(workspaceId, slot), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return next.info(slot);
    }

    @PostMapping("/{slot}/test")
    Map<String, String> test(@PathVariable String workspaceId, @PathVariable String slot,
                             @RequestParam(required = false) String path, @RequestBody Draft draft) throws IOException {
        requireEnabled();
        checkWorkspace(workspaceId, path);
        Stored configuration = validated(workspaceId, slot, draft);
        try {
            var agent = ReActAgent.builder().name("model-connection-test").model(build(configuration)).build();
            var reply = agent.call("只回复 OK。", RuntimeContext.builder().userId("local-test")
                    .sessionId(UUID.randomUUID().toString()).build()).block(Duration.ofSeconds(30));
            if (reply != null && !reply.getTextContent().isBlank()) return Map.of("message", "连接成功。");
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof io.agentscope.extensions.model.openai.exception.OpenAIException provider) {
                    Integer status = provider.getStatusCode();
                    String reason = switch (status == null ? 0 : status) {
                        case 400, 404, 422 -> "模型名称或接口地址无效，请使用服务商公布的调用标识。";
                        case 401, 403 -> "模型认证失败，请检查 API Key 和调用权限。";
                        case 402 -> "模型账户余额不足。";
                        case 429 -> "模型请求受到限流，请稍后再试。";
                        default -> "模型服务暂时不可用，请稍后重试。";
                    };
                    throw error(HttpStatus.BAD_GATEWAY, reason);
                }
                if (cause instanceof java.util.concurrent.TimeoutException ||
                        cause instanceof java.net.http.HttpTimeoutException)
                    throw error(HttpStatus.GATEWAY_TIMEOUT, "模型连接超时（30 秒），请检查网络后重试。");
            }
        }
        throw error(HttpStatus.BAD_GATEWAY, "模型连接失败，请检查 Base URL、模型名称和 API Key。");
    }

    Selected select(String workspace, String slot) throws IOException {
        String id = slot == null ? "balanced" : slot;
        Stored configuration = read(workspace, id);
        if (configuration.apiKey().isBlank() || configuration.name().isBlank())
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "请先配置所选模型的名称和 API Key。");
        return new Selected(configuration.info(id), build(configuration), configuration.apiKey());
    }

    private static OpenAIChatModel build(Stored model) {
        return OpenAIChatModel.builder().apiKey(model.apiKey()).baseUrl(model.url())
                .modelName(model.name()).stream(false).build();
    }

    private void checkWorkspace(String id, String path) throws IOException {
        if (!WorkspaceSkills.validWorkspace(id)) throw error(HttpStatus.BAD_REQUEST, "工作区标识无效。");
        if (id.startsWith("disk-") && !id.equals("disk-" + workspaces.open(path).id()))
            throw error(HttpStatus.FORBIDDEN, "目录与当前工作区不匹配。");
    }

    private Path file(String id, String slot) {
        if (!WorkspaceSkills.validWorkspace(id) || !List.of("balanced", "fast").contains(slot))
            throw error(HttpStatus.BAD_REQUEST, "模型标识无效。");
        return directory.resolve(id + "-" + slot + ".json");
    }

    private Stored read(String id, String slot) throws IOException {
        Path path = file(id, slot);
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Model directory unavailable");
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS))
            return "balanced".equals(slot) ? fallback : new Stored("", "", "");
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return mapper.readValue(input, Stored.class);
        }
    }

    private Stored validated(String id, String slot, Draft draft) throws IOException {
        String url = clean(draft.url()).replaceFirst("/+$", "");
        String name = clean(draft.name());
        String key = clean(draft.apiKey());
        if (url.length() > 500 || name.isBlank() || name.length() > 100 || key.length() > 2048)
            throw error(HttpStatus.BAD_REQUEST, "请检查 Base URL、模型名称和 API Key。");
        URI address;
        try {
            address = URI.create(url);
        } catch (IllegalArgumentException rejected) {
            throw error(HttpStatus.BAD_REQUEST, "Base URL 格式无效。");
        }
        String host = address.getHost();
        boolean local = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
        if (host == null || (!"https".equalsIgnoreCase(address.getScheme()) &&
                !(local && "http".equalsIgnoreCase(address.getScheme()))) ||
                address.getRawQuery() != null || address.getRawUserInfo() != null || address.getRawFragment() != null)
            throw error(HttpStatus.BAD_REQUEST, "请使用 HTTPS Base URL。本机测试地址支持 HTTP。");
        Stored saved = read(id, slot);
        if (key.isBlank()) {
            if (!url.equals(saved.url().replaceFirst("/+$", "")))
                throw error(HttpStatus.BAD_REQUEST, "更换模型服务地址时请重新填写 API Key。");
            key = saved.apiKey();
        }
        if (key.isBlank() || key.chars().anyMatch(Character::isISOControl) || name.contains(key) || url.contains(key))
            throw error(HttpStatus.BAD_REQUEST, "请填写有效的 API Key，且勿将其放在地址或名称中。");
        return new Stored(url, name, key);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> rejected(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason()));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<Map<String, String>> unavailable(IOException failure) {
        return ResponseEntity.internalServerError().body(Map.of("message", "无法读取或保存模型配置。"));
    }
}
