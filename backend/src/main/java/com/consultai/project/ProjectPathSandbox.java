package com.consultai.project;

import com.consultai.common.AppException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Enforces path-jail boundaries, symlink containment, and sensitive-file blocking across projects.
 */
@Component
public class ProjectPathSandbox {

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", "node_modules", "target", "dist", "build", ".idea", ".vscode", "__pycache__", ".gradle"
    );

    private static final Set<String> SENSITIVE_EXTENSIONS = Set.of(
            ".pem", ".key", ".p12", ".pfx", ".jks", ".keystore"
    );

    public boolean isIgnoredDirName(String name) {
        if (name == null) {
            return false;
        }
        return IGNORED_DIRS.contains(name.toLowerCase(Locale.ROOT));
    }

    public boolean isSensitiveRelativePath(Path relativePath) {
        if (relativePath == null) {
            return false;
        }
        for (Path segmentPath : relativePath) {
            String segment = segmentPath.toString().toLowerCase(Locale.ROOT);
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if (isSensitiveSegment(segment)) {
                return true;
            }
        }
        return false;
    }

    private boolean isSensitiveSegment(String segmentLower) {
        if (".git".equals(segmentLower) || ".env".equals(segmentLower) || segmentLower.startsWith(".env.")) {
            return true;
        }
        if (segmentLower.startsWith("id_rsa")
                || segmentLower.startsWith("id_ed25519")
                || segmentLower.startsWith("id_ecdsa")
                || segmentLower.startsWith("id_dsa")) {
            return true;
        }
        for (String ext : SENSITIVE_EXTENSIONS) {
            if (segmentLower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public Path resolveFileOrDir(Path projectRoot, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw AppException.badRequest("INVALID_PATH", "路径不能为空");
        }
        String normalizedInput = normalizeRelativeInput(relativePath);
        Path realRoot = requireExistingDirRoot(projectRoot);

        Path candidate = ".".equals(normalizedInput)
                ? realRoot
                : realRoot.resolve(normalizedInput).normalize();
        if (!candidate.startsWith(realRoot)) {
            throw AppException.badRequest("PATH_OUT_OF_BOUNDS", "路径不允许超出工程根目录");
        }
        if (!Files.exists(candidate)) {
            throw AppException.notFound("PATH_NOT_FOUND", "指定的文件或目录不存在: " + normalizedInput);
        }

        Path realTarget;
        try {
            realTarget = candidate.toRealPath();
        } catch (IOException ex) {
            throw AppException.badRequest("INVALID_PATH", "无法解析路径: " + normalizedInput);
        }

        if (!realTarget.startsWith(realRoot)) {
            throw AppException.badRequest("SYMLINK_ESCAPE_BLOCKED", "禁止通过符号链接访问工程外部路径");
        }

        Path rel = realRoot.relativize(realTarget);
        if (isSensitiveRelativePath(rel)) {
            throw AppException.forbidden("SENSITIVE_PATH_BLOCKED", "禁止访问敏感凭据或 Git 元数据文件");
        }
        return realTarget;
    }

    public Path resolveHostSubDirectory(Path mountRoot, String subPath) {
        if (subPath == null || subPath.isBlank()) {
            throw AppException.badRequest("INVALID_SUBPATH", "子目录路径不能为空");
        }
        String normalizedInput = normalizeRelativeInput(subPath);
        if (".".equals(normalizedInput)) {
            throw AppException.badRequest("INVALID_SUBPATH", "请指定宿主机挂载根目录下的具体子目录");
        }

        Path realRoot = requireExistingDirRoot(mountRoot);
        Path candidate = realRoot.resolve(normalizedInput).normalize();
        if (!candidate.startsWith(realRoot) || candidate.equals(realRoot)) {
            throw AppException.badRequest("PATH_OUT_OF_BOUNDS", "子目录路径越界");
        }
        if (!Files.exists(candidate) || !Files.isDirectory(candidate)) {
            throw AppException.badRequest("DIRECTORY_NOT_FOUND", "指定的宿主机子目录不存在: " + normalizedInput);
        }

        Path realTarget;
        try {
            realTarget = candidate.toRealPath();
        } catch (IOException ex) {
            throw AppException.badRequest("INVALID_SUBPATH", "无法解析宿主机目录路径");
        }
        if (!realTarget.startsWith(realRoot) || realTarget.equals(realRoot)) {
            throw AppException.badRequest("SYMLINK_ESCAPE_BLOCKED", "禁止通过符号链接越出挂载根目录");
        }
        if (!Files.isDirectory(realTarget)) {
            throw AppException.badRequest("DIRECTORY_NOT_FOUND", "目标路径不是有效目录");
        }
        Path rel = realRoot.relativize(realTarget);
        if (isSensitiveRelativePath(rel)) {
            throw AppException.forbidden("SENSITIVE_PATH_BLOCKED", "禁止挂载敏感目录");
        }
        return realTarget;
    }

    public void deleteDirectorySafely(Path managedRoot, Path targetDir) {
        if (managedRoot == null || targetDir == null) {
            return;
        }
        Path normRoot = managedRoot.toAbsolutePath().normalize();
        Path normTarget = targetDir.toAbsolutePath().normalize();
        if (!normTarget.startsWith(normRoot) || normTarget.equals(normRoot)) {
            throw new IllegalArgumentException("Refusing to delete path outside managed storage: " + normTarget);
        }
        if (!Files.exists(normTarget)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(normTarget)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ex) {
                    throw new IllegalStateException("Failed to delete path: " + path, ex);
                }
            });
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to clean managed directory: " + normTarget, ex);
        }
    }

    private Path requireExistingDirRoot(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", "工程根目录不可用");
        }
        try {
            return root.toRealPath();
        } catch (IOException ex) {
            throw AppException.badRequest("PROJECT_ROOT_UNAVAILABLE", "无法解析工程根目录");
        }
    }

    private String normalizeRelativeInput(String rawPath) {
        if (rawPath.indexOf('\0') >= 0) {
            throw AppException.badRequest("INVALID_PATH", "路径包含非法空字符");
        }
        String unified = rawPath.trim().replace('\\', '/');
        if (unified.startsWith("/") || (unified.length() >= 2 && unified.charAt(1) == ':')) {
            throw AppException.badRequest("PATH_OUT_OF_BOUNDS", "不允许使用绝对路径");
        }
        return unified;
    }
}
