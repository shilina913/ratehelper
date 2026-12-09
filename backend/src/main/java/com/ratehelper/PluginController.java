package com.ratehelper;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(value = "/api/workspaces/{workspaceId}/plugin", headers = "X-RateHelper=workspace")
public class PluginController {
    record Field(String path, String type, boolean required) {}
    record Configuration(String name, String url, String method, int timeout, boolean enabled,
                         Map<String, Field> input, Map<String, Field> output) {}
    record View(Configuration configuration, String source) {}
    record Trial(Configuration configuration, BankQuoteTool.Query query) {}
    private final Path directory;
    private final String fallbackUrl;
    private final ObjectMapper mapper;
    private final WorkspaceController workspaces;
    private final WorkspaceSkills skills;

    public PluginController(@Value("${ratehelper.root}") String root,
                            @Value("${ratehelper.bank.quote-url}") String fallback,
                            ObjectMapper mapper, WorkspaceController workspaces, WorkspaceSkills skills) throws IOException {
        directory = Path.of(root).toRealPath().resolve(".ratehelper");
        fallbackUrl = fallback;
        this.mapper = mapper;
        this.workspaces = workspaces;
        this.skills = skills;
    }

    private Path file(String id) {
        if (!WorkspaceSkills.validWorkspace(id)) throw invalid("工作区标识无效。");
        return directory.resolve(id + "-plugin.json");
    }

    private void authorize(String id, String path) throws IOException {
        file(id);
        if (id.startsWith("disk-") && !id.equals("disk-" + workspaces.open(path).id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "工作区与目录不匹配。");
    }

    @GetMapping
    View get(@PathVariable String workspaceId, @RequestParam(required = false) String path) throws IOException {
        authorize(workspaceId, path);
        return new View(configuration(workspaceId), Files.exists(file(workspaceId)) ? "工作区配置" :
                fallbackUrl.isBlank() ? "待配置" : "环境变量后备");
    }

    synchronized Configuration configuration(String id) throws IOException {
        Path file = file(id);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                return mapper.readValue(stream, Configuration.class);
            }
        }
        Map<String, Field> input = new LinkedHashMap<>();
        for (String name : List.of("baseCurrency", "quoteCurrency", "rateType"))
            input.put(name, new Field(name, "string", true));
        Map<String, Field> output = new LinkedHashMap<>();
        for (String name : List.of("status", "price", "publishedAt", "source"))
            output.put(name, new Field("/" + name, "string", true));
        output.put("unit", new Field("/unit", "integer", true));
        for (String name : input.keySet()) output.put(name, new Field("/" + name, "string", false));
        return new Configuration("银行挂牌价", fallbackUrl, "GET", 5000, skills.settings(id).bankEnabled(), input, output);
    }

    @PutMapping
    synchronized View save(@PathVariable String workspaceId, @RequestParam(required = false) String path,
                           @RequestBody Configuration configuration) throws IOException {
        authorize(workspaceId, path);
        validate(configuration);
        write(workspaceId, configuration);
        return new View(configuration, "工作区配置");
    }

    synchronized void toggleExisting(String id, boolean enabled) throws IOException {
        if (Files.exists(file(id), LinkOption.NOFOLLOW_LINKS)) {
            Configuration c = configuration(id);
            write(id, new Configuration(c.name(), c.url(), c.method(), c.timeout(), enabled, c.input(), c.output()));
        }
    }

    private void write(String id, Configuration configuration) throws IOException {
        Path temporary = Files.createTempFile(directory, "plugin-", ".tmp");
        try {
            mapper.writeValue(temporary.toFile(), configuration);
            Files.move(temporary, file(id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @PostMapping("/trial")
    BankQuoteTool.Lookup trial(@PathVariable String workspaceId, @RequestParam(required = false) String path,
                               @RequestBody Trial trial) throws IOException {
        authorize(workspaceId, path);
        validate(trial.configuration());
        return new BankQuoteTool(mapper).lookup(trial.query(), trial.configuration());
    }

    static void validate(Configuration c) {
        if (c == null || c.name() == null || c.name().isBlank() || c.name().length() > 80 ||
                c.url() == null || c.url().length() > 1000 || !"GET".equals(c.method()) ||
                c.timeout() < 100 || c.timeout() > 30000)
            throw invalid("请填写插件名称、HTTP(S) 地址和 100–30000 毫秒超时。");
        if (!c.url().isBlank()) {
            URI uri;
            try { uri = URI.create(c.url()); } catch (IllegalArgumentException error) { throw invalid("接口地址无效。"); }
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null ||
                    uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
                throw invalid("接口地址须为不含查询参数的 HTTP(S) 地址。");
        }
        if (c.input() == null || !c.input().keySet().equals(Set.of("baseCurrency", "quoteCurrency", "rateType")) ||
                c.output() == null || !c.output().keySet().containsAll(Set.of("status", "price", "unit", "publishedAt", "source")) ||
                !Set.of("status", "price", "unit", "publishedAt", "source", "baseCurrency", "quoteCurrency", "rateType").containsAll(c.output().keySet()))
            throw invalid("输入输出定义缺少必需字段或包含未知字段。");
        Set<String> names = new HashSet<>();
        for (Field f : c.input().values()) {
            if (f == null || !"string".equals(f.type()) || !f.required() || f.path() == null ||
                    !f.path().matches("[a-zA-Z_][a-zA-Z0-9_]{0,79}") || !names.add(f.path()))
                throw invalid("输入需要唯一参数名、string 类型和必填标记。");
        }
        for (var entry : c.output().entrySet()) {
            Field f = entry.getValue();
            if (f == null || f.path() == null || !f.path().startsWith("/") || f.path().length() > 200 ||
                    !("unit".equals(entry.getKey()) ? "integer" : "string").equals(f.type()) ||
                    (Set.of("status", "price", "unit", "publishedAt", "source").contains(entry.getKey()) && !f.required()))
                throw invalid("输出路径须为 JSON Pointer，unit 为 integer，其余字段为 string。");
            try { JsonPointer.compile(f.path()); } catch (IllegalArgumentException error) { throw invalid("输出路径无效。"); }
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    @ExceptionHandler(IOException.class)
    ResponseEntity<?> unavailable(IOException error) {
        return ResponseEntity.internalServerError().body(Map.of("message", "工作区插件配置读写失败。"));
    }
}
