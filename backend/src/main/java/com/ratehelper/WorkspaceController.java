package com.ratehelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(value = "/api/workspaces", headers = "X-RateHelper=workspace")
public class WorkspaceController {
    private static final int LIMIT = 65536;
    private final Path root;

    public WorkspaceController(@Value("${ratehelper.root}") String location) throws IOException {
        root = Files.createDirectories(Path.of(location).toAbsolutePath()).toRealPath();
    }

    record Entry(String path, String id, String instructions, Map<String, String> documents) {}
    record Request(String path, String instructions, String previous) {}
    record Listing(String root, List<String> directories) {}

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private Path resolve(String name) throws IOException {
        if (name == null || name.isBlank() || name.startsWith("/") || name.contains("\\"))
            throw invalid("请输入工作区根目录下的相对路径。");
        Path path = root;
        for (String part : name.split("/", -1)) {
            if (part.isBlank() || part.startsWith(".") || !part.equals(part.strip()) || part.contains("\0"))
                throw invalid("目录名称无效。");
            path = path.resolve(part);
            if (Files.isSymbolicLink(path)) throw invalid("不能使用符号链接。");
        }
        return path;
    }

    @GetMapping
    Listing list() throws IOException {
        try (var files = Files.walk(root, 6)) {
            var names = files.filter(p -> !p.equals(root) && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS))
                .map(root::relativize).map(Path::toString)
                .filter(p -> !p.startsWith(".") && !p.contains("/.")).sorted().toList();
            return new Listing(root.toString(), names);
        }
    }

    private String read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
            throw invalid("目录根部需要有效的 Agent.md。");
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(LIMIT + 1);
            if (bytes.length > LIMIT) throw invalid(file.getFileName() + " 超过 64 KB。");
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }
    }

    private Entry snapshot(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw invalid("目录不存在。");
        Path actual = directory.toRealPath();
        if (!actual.startsWith(root) || actual.equals(root)) throw invalid("目录超出工作区范围。");
        String instructions = read(actual.resolve("Agent.md"));
        if (instructions.isBlank()) throw invalid("Agent.md 不能为空。");
        Map<String, String> documents = new TreeMap<>();
        // A nested workspace owns its own documents.
        Files.walkFileTree(actual, new SimpleFileVisitor<>() {
            int total;
            int visited;

            @Override
            public FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs) {
                if (!dir.equals(actual) && (dir.getFileName().toString().startsWith(".")
                        || Files.exists(dir.resolve("Agent.md"), LinkOption.NOFOLLOW_LINKS)))
                    return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                if (++visited > 500) throw invalid("目录最多支持 500 个文件。");
                String name = file.getFileName().toString();
                if (attrs.isRegularFile() && !name.startsWith(".") && !name.equalsIgnoreCase("Agent.md")
                        && name.matches("(?i).+\\.(md|txt)")) {
                    String content = read(file);
                    total += content.getBytes(StandardCharsets.UTF_8).length;
                    if (total > 512 * 1024) throw invalid("文本资料合计超过 512 KB。");
                    documents.put(actual.relativize(file).toString(), content);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        String id = UUID.nameUUIDFromBytes(actual.toString().getBytes(StandardCharsets.UTF_8)).toString();
        return new Entry(root.relativize(actual).toString(), id, instructions, documents);
    }

    @GetMapping("/context")
    synchronized Entry open(@RequestParam String path) throws IOException {
        return snapshot(resolve(path));
    }

    @PostMapping
    synchronized Entry create(@RequestBody Request request) throws IOException {
        Path directory = resolve(request.path());
        if (!directory.getParent().equals(root)) throw invalid("新建工作区请填写单个目录名。");
        Files.createDirectory(directory);
        try {
            Files.writeString(directory.resolve("Agent.md"),
                "# 工作区指令\n仅使用当前目录的资料。银行插件不可用时请说明原因。\n", StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            Files.deleteIfExists(directory);
            throw failure;
        }
        return snapshot(directory);
    }

    @PutMapping
    synchronized Entry save(@RequestBody Request request) throws IOException {
        Path directory = resolve(request.path());
        String value = request.instructions();
        if (value == null || value.isBlank() || value.getBytes(StandardCharsets.UTF_8).length > LIMIT)
            throw invalid("指令不能为空，最大 64 KB。");
        Entry current = snapshot(directory);
        if (!current.instructions().equals(request.previous()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文件已在其他位置更新，请重新读取后编辑。");
        Path temp = Files.createTempFile(directory, ".agent-", ".tmp");
        try {
            Files.writeString(temp, value);
            Files.move(temp, directory.resolve("Agent.md"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return new Entry(current.path(), current.id(), value, current.documents());
    }

    @ExceptionHandler(ResponseStatusException.class)
    org.springframework.http.ResponseEntity<?> invalidRequest(ResponseStatusException error) {
        return org.springframework.http.ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    @ExceptionHandler(IOException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> fileError(IOException error) {
        return Map.of("message", error instanceof FileAlreadyExistsException ? "目录已存在，请打开已有目录。" :
            "文件读写失败，请检查目录、权限和 UTF-8 编码。");
    }
}
