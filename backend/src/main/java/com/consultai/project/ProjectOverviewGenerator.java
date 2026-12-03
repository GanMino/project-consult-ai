package com.consultai.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Generates structured Markdown overview (tech stack across root + 1st-level modules,
 * submodule inventory, filtered directory tree, and README excerpt).
 */
@Component
public class ProjectOverviewGenerator {

    private static final int MAX_OVERVIEW_CHARS = 12000;
    private static final int MAX_README_CHARS = 2000;
    private static final int MAX_TREE_ENTRIES = 150;
    private static final int MAX_TREE_DEPTH = 3;

    private final ProjectPathSandbox sandbox;
    private final GitSubmoduleInitializer submoduleInitializer;
    private final ObjectMapper objectMapper;

    public ProjectOverviewGenerator(
            ProjectPathSandbox sandbox,
            GitSubmoduleInitializer submoduleInitializer,
            ObjectMapper objectMapper
    ) {
        this.sandbox = sandbox;
        this.submoduleInitializer = submoduleInitializer;
        this.objectMapper = objectMapper;
    }

    public String generate(Path rootDir, SubmoduleSyncReport submoduleReport) {
        if (rootDir == null || !Files.isDirectory(rootDir)) {
            throw new IllegalStateException("工程目录不存在，无法生成概览");
        }
        StringBuilder sb = new StringBuilder();

        // 1. Submodule discovery (reused for tech stack scan & inventory section)
        List<SubmoduleStatusItem> submodules = submoduleInitializer.inspectDeclaredSubmodules(rootDir, submoduleReport);

        // 2. Tech stack detection (root + 1st-level directories + declared submodules)
        List<String> stacks = detectTechStacks(rootDir, submodules);
        sb.append("## 技术栈识别\n");
        if (stacks.isEmpty()) {
            sb.append("- 未检测到常见构建或包管理标记文件\n");
        } else {
            for (String stack : stacks) {
                sb.append("- ").append(stack).append("\n");
            }
        }
        sb.append("\n");

        // 3. Git submodule inventory (if .gitmodules exists or report non-empty)
        if (!submodules.isEmpty()) {
            sb.append("## Git 子模块清单\n");
            for (SubmoduleStatusItem item : submodules) {
                sb.append("- `").append(item.path()).append("`")
                        .append(" [").append(item.status()).append("]")
                        .append(" -> `").append(item.resolvedUrl() != null ? item.resolvedUrl() : item.rawUrl()).append("`");
                if (item.message() != null && !item.message().isBlank()) {
                    sb.append("（").append(item.message()).append("）");
                }
                sb.append("\n");
            }
            sb.append("\n");
        }

        // 3. Directory tree
        sb.append("## 目录结构\n```text\n");
        List<String> treeLines = new ArrayList<>();
        collectTree(rootDir, rootDir, 0, treeLines);
        if (treeLines.isEmpty()) {
            sb.append("(空目录)\n");
        } else {
            for (String line : treeLines) {
                sb.append(line).append("\n");
            }
            if (treeLines.size() >= MAX_TREE_ENTRIES) {
                sb.append("... (条目已达上限 ").append(MAX_TREE_ENTRIES).append(")\n");
            }
        }
        sb.append("```\n\n");

        // 4. README excerpt
        String readme = readReadmeExcerpt(rootDir);
        if (readme != null && !readme.isBlank()) {
            sb.append("## README 摘要\n\n").append(readme).append("\n");
        }

        String full = sb.toString().trim();
        if (full.length() > MAX_OVERVIEW_CHARS) {
            return full.substring(0, MAX_OVERVIEW_CHARS) + "\n...(概览已截断)";
        }
        return full;
    }

    private List<String> detectTechStacks(Path rootDir, List<SubmoduleStatusItem> submodules) {
        Set<String> detected = new LinkedHashSet<>();
        Set<Path> scannedDirs = new LinkedHashSet<>();
        scanDirectoryMarkers(rootDir, ".", detected);
        scannedDirs.add(rootDir.toAbsolutePath().normalize());

        try (Stream<Path> children = Files.list(rootDir)) {
            children.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(child -> {
                        String name = child.getFileName().toString();
                        if (!sandbox.isIgnoredDirName(name) && !sandbox.isSensitiveRelativePath(Path.of(name))) {
                            Path norm = child.toAbsolutePath().normalize();
                            if (scannedDirs.add(norm)) {
                                scanDirectoryMarkers(child, name, detected);
                            }
                        }
                    });
        } catch (IOException ignored) {
        }

        for (SubmoduleStatusItem sub : submodules) {
            if (sub.path() == null || sub.path().isBlank()) {
                continue;
            }
            Path subDir = rootDir.resolve(sub.path().trim()).normalize();
            if (subDir.startsWith(rootDir.normalize())
                    && Files.isDirectory(subDir)
                    && !sandbox.isSensitiveRelativePath(rootDir.relativize(subDir))
                    && scannedDirs.add(subDir.toAbsolutePath().normalize())) {
                scanDirectoryMarkers(subDir, sub.path().trim().replace('\\', '/'), detected);
            }
        }
        return List.copyOf(detected);
    }

    private void scanDirectoryMarkers(Path dir, String scopeLabel, Set<String> detected) {
        if (Files.isRegularFile(dir.resolve("pom.xml"))) {
            detected.add(formatScoped(scopeLabel, "Java / Maven (`pom.xml`)"));
        }
        if (Files.isRegularFile(dir.resolve("build.gradle")) || Files.isRegularFile(dir.resolve("build.gradle.kts"))) {
            detected.add(formatScoped(scopeLabel, "Java / Gradle"));
        }
        if (Files.isRegularFile(dir.resolve("go.mod"))) {
            detected.add(formatScoped(scopeLabel, "Go (`go.mod`)"));
        }
        if (Files.isRegularFile(dir.resolve("Cargo.toml"))) {
            detected.add(formatScoped(scopeLabel, "Rust (`Cargo.toml`)"));
        }
        if (Files.isRegularFile(dir.resolve("pyproject.toml")) || Files.isRegularFile(dir.resolve("requirements.txt"))) {
            detected.add(formatScoped(scopeLabel, "Python"));
        }
        if (Files.isRegularFile(dir.resolve("Dockerfile")) || Files.isRegularFile(dir.resolve("docker-compose.yml"))) {
            detected.add(formatScoped(scopeLabel, "Docker / Compose"));
        }

        Path pkgJson = dir.resolve("package.json");
        if (Files.isRegularFile(pkgJson)) {
            detected.add(formatScoped(scopeLabel, describeNodePackage(pkgJson)));
        }
    }

    private String formatScoped(String scope, String label) {
        return ".".equals(scope) ? label : "[" + scope + "] " + label;
    }

    private String describeNodePackage(Path pkgJson) {
        List<String> tags = new ArrayList<>();
        tags.add("Node.js");
        try {
            JsonNode node = objectMapper.readTree(pkgJson.toFile());
            StringBuilder deps = new StringBuilder();
            appendKeys(node.get("dependencies"), deps);
            appendKeys(node.get("devDependencies"), deps);
            String depNames = deps.toString().toLowerCase(Locale.ROOT);
            if (depNames.contains("typescript")) tags.add("TypeScript");
            if (depNames.contains("vue")) tags.add("Vue");
            if (depNames.contains("react")) tags.add("React");
            if (depNames.contains("next")) tags.add("Next.js");
            if (depNames.contains("vite")) tags.add("Vite");
        } catch (Exception ignored) {
        }
        return String.join(" / ", tags) + " (`package.json`)";
    }

    private void appendKeys(JsonNode obj, StringBuilder out) {
        if (obj != null && obj.isObject()) {
            obj.fieldNames().forEachRemaining(name -> out.append(name).append(' '));
        }
    }

    private void collectTree(Path rootDir, Path currentDir, int depth, List<String> lines) {
        if (depth >= MAX_TREE_DEPTH || lines.size() >= MAX_TREE_ENTRIES) {
            return;
        }
        List<Path> entries;
        try (Stream<Path> stream = Files.list(currentDir)) {
            entries = stream.sorted((a, b) -> {
                boolean da = Files.isDirectory(a);
                boolean db = Files.isDirectory(b);
                if (da != db) {
                    return da ? -1 : 1;
                }
                return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
            }).toList();
        } catch (IOException ex) {
            return;
        }

        String indent = "  ".repeat(depth);
        for (Path entry : entries) {
            if (lines.size() >= MAX_TREE_ENTRIES) {
                return;
            }
            String name = entry.getFileName().toString();
            Path rel = rootDir.relativize(entry);
            boolean isDir = Files.isDirectory(entry);
            if ((isDir && sandbox.isIgnoredDirName(name)) || sandbox.isSensitiveRelativePath(rel)) {
                continue;
            }
            lines.add(indent + (isDir ? name + "/" : name));
            if (isDir && !Files.isSymbolicLink(entry)) {
                collectTree(rootDir, entry, depth + 1, lines);
            }
        }
    }

    private String readReadmeExcerpt(Path rootDir) {
        for (String candidate : List.of("README.md", "readme.md", "README.MD", "README.txt", "README")) {
            Path p = rootDir.resolve(candidate);
            if (Files.isRegularFile(p)) {
                try {
                    String content = Files.readString(p, StandardCharsets.UTF_8).trim();
                    if (content.length() > MAX_README_CHARS) {
                        return content.substring(0, MAX_README_CHARS) + "\n...(README 已截断)";
                    }
                    return content;
                } catch (IOException ignored) {
                }
            }
        }
        return null;
    }
}
