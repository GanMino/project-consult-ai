package com.consultai.consult;

import com.consultai.common.AppException;
import com.consultai.project.ProjectPathSandbox;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.NoHeadException;
import org.eclipse.jgit.revwalk.RevCommit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Executes the three strictly read-only code exploration tools ({@code list_dir}, {@code read_file},
 * {@code search_code}) inside {@link ProjectPathSandbox}.
 */
@Component
public class CodeToolExecutor {

    static final int MAX_DIR_ENTRIES = 500;
    static final int MAX_READ_LINES = 400;
    static final int MAX_READ_BYTES = 32 * 1024;
    static final int MAX_SEARCH_MATCHES = 100;
    static final int MAX_FIND_FILES = 200;
    static final int DEFAULT_GIT_LOG_LIMIT = 10;
    static final int MAX_GIT_LOG_LIMIT = 30;
    private static final int BINARY_PROBE_BYTES = 8192;
    private static final int MAX_LINE_PREVIEW_CHARS = 300;
    private static final long DEFAULT_SEARCH_TIMEOUT_SECONDS = 10L;
    private static final DateTimeFormatter GIT_DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final List<String> RG_IGNORED_GLOBS = List.of(
            "!.git", "!.git/**", "!node_modules/**", "!target/**", "!dist/**", "!build/**",
            "!.env", "!.env.*", "!*.pem", "!*.key", "!*.p12", "!*.pfx", "!id_rsa*", "!id_ed25519*"
    );

    private final ProjectPathSandbox sandbox;
    private final ObjectMapper objectMapper;
    private final String rgBinary;
    private final long searchTimeoutSeconds;

    @Autowired
    public CodeToolExecutor(ProjectPathSandbox sandbox, ObjectMapper objectMapper) {
        this(sandbox, objectMapper, detectDefaultRgBinary(), DEFAULT_SEARCH_TIMEOUT_SECONDS);
    }

    public CodeToolExecutor(
            ProjectPathSandbox sandbox,
            ObjectMapper objectMapper,
            String rgBinary,
            long searchTimeoutSeconds
    ) {
        this.sandbox = sandbox;
        this.objectMapper = objectMapper;
        this.rgBinary = rgBinary;
        this.searchTimeoutSeconds = searchTimeoutSeconds;
    }

    private static String detectDefaultRgBinary() {
        Path homebrewRg = Path.of("/opt/homebrew/bin/rg");
        if (Files.isExecutable(homebrewRg)) {
            return homebrewRg.toString();
        }
        return "rg";
    }

    public List<ToolSpecification> toolSpecifications() {
        return List.of(
                ToolSpecification.builder()
                        .name("list_dir")
                        .description("List files and subdirectories inside the project root (ignores build outputs, .git, and secrets).")
                        .parameters(JsonObjectSchema.builder()
                                .addStringProperty("path", "Relative directory path from project root; defaults to '.'")
                                .addIntegerProperty("depth", "Traversal depth 1..5; defaults to 2")
                                .build())
                        .build(),
                ToolSpecification.builder()
                        .name("read_file")
                        .description("Read a text file by 1-based line range (up to 400 lines / 32KB per call) and report total lines.")
                        .parameters(JsonObjectSchema.builder()
                                .addStringProperty("path", "Relative file path from project root")
                                .addIntegerProperty("startLine", "1-based start line (default 1)")
                                .addIntegerProperty("endLine", "1-based inclusive end line (max startLine + 399)")
                                .required("path")
                                .build())
                        .build(),
                ToolSpecification.builder()
                        .name("search_code")
                        .description("Search text or regex pattern across non-ignored project source files using ripgrep.")
                        .parameters(JsonObjectSchema.builder()
                                .addStringProperty("pattern", "Search literal or regex pattern")
                                .addStringProperty("glob", "Optional file glob filter, e.g. '*.java' or 'frontend/**'")
                                .required("pattern")
                                .build())
                        .build(),
                ToolSpecification.builder()
                        .name("find_files")
                        .description("Find source file paths by filename or glob pattern inside the project root (ignores build outputs, .git, and secrets).")
                        .parameters(JsonObjectSchema.builder()
                                .addStringProperty("glob", "Filename or path glob pattern, e.g. '*Controller*.java', '*.vue', or '*Order*'")
                                .addStringProperty("path", "Optional relative directory scope from project root; defaults to '.'")
                                .required("glob")
                                .build())
                        .build(),
                ToolSpecification.builder()
                        .name("git_log")
                        .description("Inspect recent read-only Git commit history for the repository or a specific relative file or directory path.")
                        .parameters(JsonObjectSchema.builder()
                                .addStringProperty("path", "Optional relative file or directory path inside project root")
                                .addIntegerProperty("limit", "Number of recent commits to return (1..30, default 10)")
                                .build())
                        .build()
        );
    }

    public String listDir(Path projectRoot, String rawPath, Integer rawDepth) {
        String targetRel = (rawPath == null || rawPath.isBlank()) ? "." : rawPath.trim();
        int depth = rawDepth == null ? 2 : Math.max(1, Math.min(5, rawDepth));

        Path realRoot = toRealRoot(projectRoot);
        Path dir = sandbox.resolveFileOrDir(realRoot, targetRel);
        if (!Files.isDirectory(dir)) {
            throw AppException.badRequest("NOT_A_DIRECTORY", "目标路径不是目录: " + targetRel);
        }

        List<String> lines = new ArrayList<>();
        boolean[] truncated = {false};
        collectDirTree(realRoot, dir, 0, depth, lines, truncated);

        String displayDir = realRoot.equals(dir) ? "." : realRoot.relativize(dir).toString().replace('\\', '/');
        StringBuilder out = new StringBuilder();
        out.append("Directory: ").append(displayDir).append(" (depth=").append(depth).append(")\n");
        if (lines.isEmpty()) {
            out.append("(空目录或全部条目被过滤)");
            return out.toString();
        }
        for (String line : lines) {
            out.append(line).append("\n");
        }
        if (truncated[0]) {
            out.append("... (结果已截断，最多显示 ").append(MAX_DIR_ENTRIES).append(" 条)");
        }
        return out.toString().trim();
    }

    private void collectDirTree(
            Path realRoot,
            Path currentDir,
            int level,
            int maxDepth,
            List<String> lines,
            boolean[] truncated
    ) {
        if (level >= maxDepth || truncated[0]) {
            return;
        }
        List<Path> children;
        try (Stream<Path> stream = Files.list(currentDir)) {
            children = stream.sorted((a, b) -> {
                boolean da = Files.isDirectory(a);
                boolean db = Files.isDirectory(b);
                if (da != db) return da ? -1 : 1;
                return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
            }).toList();
        } catch (IOException ex) {
            return;
        }

        String indent = "  ".repeat(level);
        for (Path entry : children) {
            if (lines.size() >= MAX_DIR_ENTRIES) {
                truncated[0] = true;
                return;
            }
            String name = entry.getFileName().toString();
            boolean isDir = Files.isDirectory(entry);
            Path rel = realRoot.relativize(entry);
            if ((isDir && sandbox.isIgnoredDirName(name)) || sandbox.isSensitiveRelativePath(rel)) {
                continue;
            }
            if (Files.isSymbolicLink(entry)) {
                try {
                    if (!entry.toRealPath().startsWith(realRoot)) {
                        continue;
                    }
                } catch (IOException ex) {
                    continue;
                }
            }
            lines.add(indent + (isDir ? name + "/" : name));
            if (isDir) {
                collectDirTree(realRoot, entry, level + 1, maxDepth, lines, truncated);
            }
        }
    }

    public ProjectFileViewDto readFile(Path projectRoot, String rawPath, Integer startLine, Integer endLine) {
        Path realRoot = toRealRoot(projectRoot);
        Path target = sandbox.resolveFileOrDir(realRoot, rawPath);
        if (!Files.isRegularFile(target)) {
            throw AppException.badRequest("NOT_A_FILE", "目标路径不是普通文件: " + rawPath);
        }

        String relPath = realRoot.relativize(target).toString().replace('\\', '/');
        if (isBinaryFile(target)) {
            return new ProjectFileViewDto(relPath, 1, 0, 0, false, true, "该文件为二进制文件，不支持文本读取");
        }

        int reqStart = startLine == null ? 1 : Math.max(1, startLine);
        int maxAllowedEnd = reqStart + MAX_READ_LINES - 1;
        int reqEnd = (endLine == null || endLine < reqStart)
                ? maxAllowedEnd
                : Math.min(endLine, maxAllowedEnd);

        StringBuilder content = new StringBuilder();
        int totalLines = 0;
        int actualEnd = reqStart - 1;
        int accumulatedBytes = 0;
        boolean byteCapped = false;

        try (BufferedReader reader = Files.newBufferedReader(target, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                totalLines++;
                if (totalLines < reqStart) {
                    continue;
                }
                if (totalLines <= reqEnd && !byteCapped) {
                    String withNewline = (actualEnd >= reqStart ? "\n" : "") + line;
                    int bytesLen = withNewline.getBytes(StandardCharsets.UTF_8).length;
                    if (accumulatedBytes + bytesLen > MAX_READ_BYTES) {
                        if (actualEnd < reqStart) {
                            String clipped = truncateUtf8(line, MAX_READ_BYTES);
                            content.append(clipped);
                            actualEnd = totalLines;
                        }
                        byteCapped = true;
                        continue;
                    }
                    content.append(withNewline);
                    accumulatedBytes += bytesLen;
                    actualEnd = totalLines;
                }
            }
        } catch (MalformedInputException ex) {
            return new ProjectFileViewDto(relPath, 1, 0, 0, false, true, "该文件编码非 UTF-8 文本，暂不支持展示");
        } catch (IOException ex) {
            throw AppException.badRequest("FILE_READ_FAILED", "读取文件失败: " + ex.getMessage());
        }

        if (totalLines == 0) {
            return new ProjectFileViewDto(relPath, 1, 0, 0, false, false, "");
        }
        int effectiveEnd = Math.min(actualEnd, totalLines);
        boolean truncated = byteCapped || effectiveEnd < totalLines;
        return new ProjectFileViewDto(relPath, reqStart, effectiveEnd, totalLines, truncated, false, content.toString());
    }

    public String formatReadFileForTool(ProjectFileViewDto view) {
        if (view.binary()) {
            return "File: " + view.path() + " [BINARY] " + view.content();
        }
        if (view.totalLines() == 0) {
            return "File: " + view.path() + " (empty file, totalLines=0)";
        }
        if (view.startLine() > view.totalLines()) {
            return "File: " + view.path() + " (startLine=" + view.startLine()
                    + " exceeds totalLines=" + view.totalLines() + ")";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(view.path())
                .append(" (lines ").append(view.startLine()).append("-").append(view.endLine())
                .append(" of ").append(view.totalLines())
                .append(", truncated=").append(view.truncated()).append(")\n");

        String[] lines = view.content().split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            sb.append(view.startLine() + i).append("| ").append(lines[i]).append("\n");
        }
        return sb.toString().trim();
    }

    public String searchCode(Path projectRoot, String pattern, String glob) {
        if (pattern == null || pattern.isBlank()) {
            throw AppException.badRequest("INVALID_SEARCH_PATTERN", "搜索关键词不能为空");
        }
        if (pattern.indexOf('\0') >= 0) {
            throw AppException.badRequest("INVALID_SEARCH_PATTERN", "搜索词包含非法空字符");
        }

        String sanitizedGlob = validateGlob(glob);

        Path realRoot = toRealRoot(projectRoot);
        List<String> cmd = new ArrayList<>();
        cmd.add(rgBinary);
        cmd.add("--json");
        cmd.add("--max-count");
        cmd.add(String.valueOf(MAX_SEARCH_MATCHES));
        cmd.add("--max-filesize");
        cmd.add("1M");
        for (String ignoredGlob : RG_IGNORED_GLOBS) {
            cmd.add("--glob");
            cmd.add(ignoredGlob);
        }
        if (sanitizedGlob != null) {
            cmd.add("--glob=" + sanitizedGlob);
        }
        cmd.add("--");
        cmd.add(pattern);
        cmd.add(".");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(realRoot.toFile());
        pb.redirectErrorStream(true);

        Process process;
        try {
            process = pb.start();
        } catch (IOException ex) {
            return "search_code 不可用：" + ex.getMessage();
        }

        CompletableFuture<List<String>> readerFuture = CompletableFuture.supplyAsync(() -> {
            List<String> rawLines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (rawLines.size() < 2000) {
                        rawLines.add(line);
                    }
                }
            } catch (IOException ignored) {
            }
            return rawLines;
        });

        boolean finished;
        try {
            finished = process.waitFor(searchTimeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return "search_code 执行被中断";
        }

        if (!finished) {
            process.destroyForcibly();
            return "search_code 执行超时（超过 " + searchTimeoutSeconds + " 秒），请缩小搜索关键词或增加 glob 过滤";
        }

        List<String> rawOutput;
        try {
            rawOutput = readerFuture.get(2, TimeUnit.SECONDS);
        } catch (Exception ex) {
            rawOutput = List.of();
        }

        int exitCode = process.exitValue();
        List<String> matches = new ArrayList<>();
        List<String> nonJsonMessages = new ArrayList<>();

        for (String rawLine : rawOutput) {
            if (!rawLine.startsWith("{")) {
                if (!rawLine.isBlank()) {
                    nonJsonMessages.add(rawLine);
                }
                continue;
            }
            try {
                JsonNode root = objectMapper.readTree(rawLine);
                if (!"match".equals(root.path("type").asText())) {
                    continue;
                }
                JsonNode data = root.path("data");
                String matchedPath = normalizeMatchPath(data.path("path").path("text").asText(""));
                if (matchedPath.isEmpty() || sandbox.isSensitiveRelativePath(Path.of(matchedPath))) {
                    continue;
                }
                int lineNumber = data.path("line_number").asInt(0);
                String text = data.path("lines").path("text").asText("").replace("\r", "").replace("\n", "");
                if (text.length() > MAX_LINE_PREVIEW_CHARS) {
                    text = text.substring(0, MAX_LINE_PREVIEW_CHARS) + "...";
                }
                matches.add(matchedPath + ":" + lineNumber + ": " + text);
                if (matches.size() >= MAX_SEARCH_MATCHES) {
                    break;
                }
            } catch (Exception ignored) {
            }
        }

        if (matches.isEmpty()) {
            if (exitCode > 1 && !nonJsonMessages.isEmpty()) {
                return "search_code 检索参数或正则错误：" + String.join(" ", nonJsonMessages);
            }
            return "未找到匹配的代码片段（pattern=" + pattern + "）";
        }

        StringBuilder sb = new StringBuilder();
        for (String match : matches) {
            sb.append(match).append("\n");
        }
        if (matches.size() >= MAX_SEARCH_MATCHES) {
            sb.append("... (命中已达上限 ").append(MAX_SEARCH_MATCHES).append(" 条，建议缩小检索范围)");
        }
        return sb.toString().trim();
    }

    public String findFiles(Path projectRoot, String glob, String rawPath) {
        String sanitizedGlob = validateGlob(glob);
        if (sanitizedGlob == null) {
            throw AppException.badRequest("INVALID_GLOB", "glob 文件名过滤表达式不能为空");
        }

        String targetRel = (rawPath == null || rawPath.isBlank()) ? "." : rawPath.trim();
        Path realRoot = toRealRoot(projectRoot);
        Path searchDir = sandbox.resolveFileOrDir(realRoot, targetRel);
        if (!Files.isDirectory(searchDir)) {
            throw AppException.badRequest("NOT_A_DIRECTORY", "目标路径不是目录: " + targetRel);
        }
        String searchDirRel = realRoot.equals(searchDir)
                ? "."
                : realRoot.relativize(searchDir).toString().replace('\\', '/');

        List<String> cmd = new ArrayList<>();
        cmd.add(rgBinary);
        cmd.add("--files");
        for (String ignoredGlob : RG_IGNORED_GLOBS) {
            cmd.add("--glob");
            cmd.add(ignoredGlob);
        }
        cmd.add("--glob=" + sanitizedGlob);
        cmd.add("--");
        cmd.add(searchDirRel);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(realRoot.toFile());
        pb.redirectErrorStream(true);

        Process process;
        try {
            process = pb.start();
        } catch (IOException ex) {
            return "find_files 不可用：" + ex.getMessage();
        }

        CompletableFuture<List<String>> readerFuture = CompletableFuture.supplyAsync(() -> {
            List<String> rawLines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (rawLines.size() < 2000) {
                        rawLines.add(line);
                    }
                }
            } catch (IOException ignored) {
            }
            return rawLines;
        });

        boolean finished;
        try {
            finished = process.waitFor(searchTimeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return "find_files 执行被中断";
        }
        if (!finished) {
            process.destroyForcibly();
            return "find_files 执行超时（超过 " + searchTimeoutSeconds + " 秒），请缩小目录或过滤条件";
        }

        List<String> rawOutput;
        try {
            rawOutput = readerFuture.get(2, TimeUnit.SECONDS);
        } catch (Exception ex) {
            rawOutput = List.of();
        }

        int exitCode = process.exitValue();
        List<String> files = new ArrayList<>();
        List<String> errLines = new ArrayList<>();
        for (String rawLine : rawOutput) {
            String normalized = normalizeMatchPath(rawLine);
            if (normalized.isEmpty()) {
                continue;
            }
            if (normalized.startsWith("rg:") || exitCode > 1) {
                errLines.add(rawLine);
                continue;
            }
            if (sandbox.isSensitiveRelativePath(Path.of(normalized))) {
                continue;
            }
            files.add(normalized);
            if (files.size() >= MAX_FIND_FILES) {
                break;
            }
        }

        if (files.isEmpty()) {
            if (exitCode > 1 && !errLines.isEmpty()) {
                return "find_files 检索参数错误：" + String.join(" ", errLines);
            }
            return "未找到匹配文件（glob=" + sanitizedGlob + ", path=" + searchDirRel + "）";
        }

        StringBuilder sb = new StringBuilder();
        for (String file : files) {
            sb.append(file).append("\n");
        }
        if (files.size() >= MAX_FIND_FILES) {
            sb.append("... (结果已达上限 ").append(MAX_FIND_FILES).append(" 个文件，建议缩小路径或 glob 范围)");
        }
        return sb.toString().trim();
    }

    public String gitLog(Path projectRoot, String rawPath, Integer rawLimit) {
        Path realRoot = toRealRoot(projectRoot);
        int limit = rawLimit == null ? DEFAULT_GIT_LOG_LIMIT : Math.max(1, Math.min(MAX_GIT_LOG_LIMIT, rawLimit));

        Path resolvedTarget = null;
        if (rawPath != null && !rawPath.isBlank()) {
            resolvedTarget = sandbox.resolveFileOrDir(realRoot, rawPath.trim());
        }

        Path probeDir = resolvedTarget == null
                ? realRoot
                : (Files.isDirectory(resolvedTarget) ? resolvedTarget : resolvedTarget.getParent());
        Path gitWorkTree = findNearestGitWorkTree(realRoot, probeDir);
        if (gitWorkTree == null) {
            return "当前工程不是 Git 仓库或暂无提交历史";
        }

        String repoRelPath = null;
        if (resolvedTarget != null && !resolvedTarget.equals(gitWorkTree)) {
            repoRelPath = gitWorkTree.relativize(resolvedTarget).toString().replace('\\', '/');
        }

        try (Git git = Git.open(gitWorkTree.toFile())) {
            var logCmd = git.log().setMaxCount(limit);
            if (repoRelPath != null && !repoRelPath.isEmpty()) {
                logCmd.addPath(repoRelPath);
            }
            List<String> lines = new ArrayList<>();
            for (RevCommit commit : logCmd.call()) {
                String sha = commit.abbreviate(7).name();
                Instant committedAt = commit.getAuthorIdent() != null
                        ? commit.getAuthorIdent().getWhenAsInstant()
                        : Instant.ofEpochSecond(commit.getCommitTime());
                String dateStr = GIT_DATE_FMT.format(committedAt.atZone(ZoneOffset.UTC).toLocalDate());
                String author = commit.getAuthorIdent() != null && commit.getAuthorIdent().getName() != null
                        ? commit.getAuthorIdent().getName()
                        : "-";
                String msg = commit.getShortMessage() != null ? commit.getShortMessage().trim() : "";
                if (msg.length() > MAX_LINE_PREVIEW_CHARS) {
                    msg = msg.substring(0, MAX_LINE_PREVIEW_CHARS) + "...";
                }
                lines.add(sha + " " + dateStr + " " + author + " - " + msg);
            }
            if (lines.isEmpty()) {
                return repoRelPath != null
                        ? "未找到路径的 Git 提交记录（path=" + repoRelPath + "）"
                        : "当前 Git 仓库暂无提交记录";
            }
            return String.join("\n", lines);
        } catch (NoHeadException ex) {
            return "当前 Git 仓库暂无提交记录";
        } catch (Exception ex) {
            return "读取 Git 提交记录失败：" + ex.getMessage();
        }
    }

    private Path findNearestGitWorkTree(Path realRoot, Path startDir) {
        Path cur = startDir != null ? startDir.toAbsolutePath().normalize() : realRoot;
        while (cur != null && cur.startsWith(realRoot)) {
            if (Files.exists(cur.resolve(".git"))) {
                return cur;
            }
            if (cur.equals(realRoot)) {
                break;
            }
            cur = cur.getParent();
        }
        return null;
    }

    private String validateGlob(String glob) {
        if (glob == null || glob.isBlank()) {
            return null;
        }
        String trimmedGlob = glob.trim();
        if (trimmedGlob.indexOf('\0') >= 0
                || trimmedGlob.indexOf('\n') >= 0
                || trimmedGlob.indexOf('\r') >= 0
                || trimmedGlob.contains("..")) {
            throw AppException.badRequest("INVALID_GLOB", "glob 过滤表达式包含非法字符");
        }
        return trimmedGlob;
    }

    private String normalizeMatchPath(String raw) {
        String unified = raw.replace('\\', '/').trim();
        if (unified.startsWith("./")) {
            return unified.substring(2);
        }
        return unified;
    }

    private Path toRealRoot(Path projectRoot) {
        if (projectRoot == null || !Files.isDirectory(projectRoot)) {
            throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", "工程根目录不可用");
        }
        try {
            return projectRoot.toRealPath();
        } catch (IOException ex) {
            throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", "无法解析工程根目录");
        }
    }

    private boolean isBinaryFile(Path file) {
        byte[] buf = new byte[BINARY_PROBE_BYTES];
        try (InputStream in = Files.newInputStream(file)) {
            int n = in.read(buf);
            for (int i = 0; i < n; i++) {
                if (buf[i] == 0) {
                    return true;
                }
            }
            return false;
        } catch (IOException ex) {
            return false;
        }
    }

    private String truncateUtf8(String text, int maxBytes) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return text;
        }
        int end = maxBytes;
        while (end > 0 && (bytes[end] & 0b1100_0000) == 0b1000_0000) {
            end--;
        }
        return new String(bytes, 0, end, StandardCharsets.UTF_8) + "...(行内容过长已截断)";
    }
}
