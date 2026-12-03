package com.consultai.project;

import com.consultai.crypto.SecretSanitizer;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.util.FS;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Safely validates {@code .gitmodules} entries and recursively syncs/initializes/updates Git submodules.
 */
@Component
public class GitSubmoduleInitializer {

    public static final int MAX_DEPTH = 3;
    public static final int MAX_TOTAL_SUBMODULES = 50;
    private static final int TIMEOUT_SECONDS = 120;

    @FunctionalInterface
    public interface SubmoduleSyncExecutor {
        void syncAndUpdate(
                Path repoDir,
                String subName,
                String subPath,
                String resolvedUrl,
                CredentialsProvider creds
        ) throws Exception;
    }

    private final SubmoduleSyncExecutor syncExecutor;

    @Autowired
    public GitSubmoduleInitializer() {
        this(GitSubmoduleInitializer::defaultSyncAndUpdate);
    }

    public GitSubmoduleInitializer(SubmoduleSyncExecutor syncExecutor) {
        this.syncExecutor = syncExecutor;
    }

    public SubmoduleSyncReport syncAndUpdateSubmodules(
            Path repoDir,
            URI parentRepoUri,
            CredentialsProvider parentCreds,
            String... secretsToSanitize
    ) {
        List<SubmoduleStatusItem> items = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        AtomicInteger totalCounter = new AtomicInteger(0);

        syncRecursive(repoDir, parentRepoUri, parentCreds, 1, totalCounter, items, warnings, secretsToSanitize);
        return new SubmoduleSyncReport(List.copyOf(items), List.copyOf(warnings));
    }

    private void syncRecursive(
            Path repoDir,
            URI parentRepoUri,
            CredentialsProvider parentCreds,
            int depth,
            AtomicInteger totalCounter,
            List<SubmoduleStatusItem> items,
            List<String> warnings,
            String[] secretsToSanitize
    ) {
        Path gitmodulesPath = repoDir.resolve(".gitmodules");
        if (!Files.isRegularFile(gitmodulesPath)) {
            return;
        }
        if (depth > MAX_DEPTH) {
            throw new SubmoduleSecurityException("Git 子模块递归深度超过上限（最大 " + MAX_DEPTH + " 层）");
        }

        FileBasedConfig cfg = readGitmodules(gitmodulesPath);
        Set<String> subsections = cfg.getSubsections("submodule");
        if (subsections.isEmpty()) {
            return;
        }

        Path realRepoRoot = resolveRealRoot(repoDir);

        for (String subName : subsections) {
            int count = totalCounter.incrementAndGet();
            if (count > MAX_TOTAL_SUBMODULES) {
                throw new SubmoduleSecurityException("Git 子模块总数超过上限（最多 " + MAX_TOTAL_SUBMODULES + " 个）");
            }

            String rawPath = cfg.getString("submodule", subName, "path");
            String rawUrl = cfg.getString("submodule", subName, "url");
            Path subDir = validateSubmodulePath(realRepoRoot, rawPath);

            String resolvedUrl = GitUrlValidator.resolveSubmoduleUrl(parentRepoUri, rawUrl);
            if (isDangerousLocalUrl(resolvedUrl)) {
                throw new SubmoduleSecurityException(
                        "检测到非法本地子模块协议或路径（" + rawPath + " -> " + resolvedUrl + "），已拦截"
                );
            }

            if (!GitUrlValidator.isHttpOrHttps(resolvedUrl)) {
                String msg = "子模块 " + rawPath + " 使用非 HTTP(S) 协议（" + resolvedUrl + "），已跳过";
                items.add(new SubmoduleStatusItem(rawPath, rawUrl, resolvedUrl, "SKIPPED", msg));
                warnings.add(msg);
                continue;
            }

            URI childUri = URI.create(resolvedUrl);
            CredentialsProvider effectiveCreds = GitUrlValidator.isSameOrigin(parentRepoUri, childUri)
                    ? parentCreds
                    : null;

            try {
                syncExecutor.syncAndUpdate(realRepoRoot, subName, rawPath.trim(), resolvedUrl, effectiveCreds);
                items.add(new SubmoduleStatusItem(rawPath, rawUrl, resolvedUrl, "OK", "已同步"));

                if (Files.isRegularFile(subDir.resolve(".gitmodules"))) {
                    syncRecursive(
                            subDir,
                            childUri,
                            effectiveCreds,
                            depth + 1,
                            totalCounter,
                            items,
                            warnings,
                            secretsToSanitize
                    );
                }
            } catch (SubmoduleSecurityException secEx) {
                throw secEx;
            } catch (Exception ex) {
                String safeReason = SecretSanitizer.sanitize(extractReason(ex), secretsToSanitize);
                String msg = "子模块 " + rawPath + " 拉取失败：" + safeReason;
                items.add(new SubmoduleStatusItem(rawPath, rawUrl, resolvedUrl, "FAILED", safeReason));
                warnings.add(msg);
            }
        }
    }

    public List<SubmoduleStatusItem> inspectDeclaredSubmodules(Path repoDir, SubmoduleSyncReport syncReport) {
        Path gitmodulesPath = repoDir.resolve(".gitmodules");
        if (!Files.isRegularFile(gitmodulesPath)) {
            return syncReport != null ? syncReport.items() : List.of();
        }
        FileBasedConfig cfg = readGitmodules(gitmodulesPath);
        List<SubmoduleStatusItem> result = new ArrayList<>();
        for (String subName : cfg.getSubsections("submodule")) {
            String rawPath = cfg.getString("submodule", subName, "path");
            String rawUrl = cfg.getString("submodule", subName, "url");
            SubmoduleStatusItem matched = findReportItem(syncReport, rawPath);
            if (matched != null) {
                result.add(matched);
                continue;
            }
            String status = isSubmodulePopulated(repoDir, rawPath) ? "OK" : "UNINITIALIZED";
            String msg = "OK".equals(status) ? "目录非空" : "未初始化或目录为空";
            result.add(new SubmoduleStatusItem(rawPath, rawUrl, rawUrl, status, msg));
        }
        return result;
    }

    private SubmoduleStatusItem findReportItem(SubmoduleSyncReport report, String path) {
        if (report == null || report.items() == null || path == null) {
            return null;
        }
        return report.items().stream()
                .filter(item -> path.equals(item.path()))
                .findFirst()
                .orElse(null);
    }

    private boolean isSubmodulePopulated(Path repoDir, String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return false;
        }
        Path candidate = repoDir.toAbsolutePath().normalize().resolve(rawPath.trim()).normalize();
        if (!candidate.startsWith(repoDir.toAbsolutePath().normalize()) || !Files.isDirectory(candidate)) {
            return false;
        }
        try (var stream = Files.list(candidate)) {
            return stream.findAny().isPresent();
        } catch (IOException ex) {
            return false;
        }
    }

    private FileBasedConfig readGitmodules(Path gitmodulesPath) {
        FileBasedConfig cfg = new FileBasedConfig(gitmodulesPath.toFile(), FS.DETECTED);
        try {
            cfg.load();
            return cfg;
        } catch (Exception ex) {
            throw new SubmoduleSecurityException("解析 .gitmodules 失败: " + ex.getMessage());
        }
    }

    private Path resolveRealRoot(Path repoDir) {
        try {
            return repoDir.toRealPath();
        } catch (IOException ex) {
            throw new SubmoduleSecurityException("无法解析仓库根目录: " + ex.getMessage());
        }
    }

    private Path validateSubmodulePath(Path realRepoRoot, String rawPath) {
        if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
            throw new SubmoduleSecurityException("子模块 path 为空或包含非法字符");
        }
        String unified = rawPath.trim().replace('\\', '/');
        if (unified.startsWith("/") || (unified.length() >= 2 && unified.charAt(1) == ':')) {
            throw new SubmoduleSecurityException("子模块禁止使用绝对路径: " + rawPath);
        }
        for (String seg : unified.split("/")) {
            if ("..".equals(seg) || ".".equals(seg)) {
                throw new SubmoduleSecurityException("子模块路径包含越界片段: " + rawPath);
            }
        }
        Path candidate = realRepoRoot.resolve(unified).normalize();
        if (!candidate.startsWith(realRepoRoot) || candidate.equals(realRepoRoot)) {
            throw new SubmoduleSecurityException("子模块路径越出仓库根目录: " + rawPath);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw new SubmoduleSecurityException("子模块路径不允许为符号链接: " + rawPath);
        }
        return candidate;
    }

    private boolean isDangerousLocalUrl(String resolvedUrl) {
        if (resolvedUrl == null || resolvedUrl.isBlank()) {
            return true;
        }
        String lower = resolvedUrl.trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith("file:")) {
            return true;
        }
        if (lower.startsWith("/") || (lower.length() >= 2 && lower.charAt(1) == ':')) {
            return true;
        }
        return false;
    }

    private static void defaultSyncAndUpdate(
            Path repoDir,
            String subName,
            String subPath,
            String resolvedUrl,
            CredentialsProvider creds
    ) throws Exception {
        Path subDir = repoDir.resolve(subPath).normalize();
        if (!subDir.startsWith(repoDir)) {
            throw new SubmoduleSecurityException("子模块路径越界: " + subPath);
        }

        ObjectId targetOid = resolveGitlinkOid(repoDir, subPath);
        String subBranch = readSubmoduleBranch(repoDir, subName);

        boolean validExistingRepo = isPopulatedGitRepo(subDir);
        if (validExistingRepo) {
            try (Git subGit = Git.open(subDir.toFile())) {
                StoredConfig subCfg = subGit.getRepository().getConfig();
                subCfg.setString("remote", "origin", "url", resolvedUrl);
                subCfg.save();

                var fetchCmd = subGit.fetch().setRemote("origin").setDepth(1).setTimeout(TIMEOUT_SECONDS);
                if (creds != null) {
                    fetchCmd.setCredentialsProvider(creds);
                }
                try {
                    fetchCmd.call();
                } catch (Exception ex) {
                    if (!GitRepositoryService.isAuthFailure(ex) && GitRepositoryService.isShallowUnsupported(ex)) {
                        var fullFetch = subGit.fetch().setRemote("origin").setTimeout(TIMEOUT_SECONDS);
                        if (creds != null) {
                            fullFetch.setCredentialsProvider(creds);
                        }
                        fullFetch.call();
                    } else {
                        throw ex;
                    }
                }
            }
        } else {
            deleteSubtreeQuietly(subDir);
            deleteSubtreeQuietly(repoDir.resolve(".git/modules").resolve(subPath).normalize());
            Files.createDirectories(subDir);

            try {
                runSubmoduleClone(subDir, resolvedUrl, subBranch, creds, true);
            } catch (Exception ex) {
                if (!GitRepositoryService.isAuthFailure(ex) && GitRepositoryService.isShallowUnsupported(ex)) {
                    deleteSubtreeQuietly(subDir);
                    Files.createDirectories(subDir);
                    runSubmoduleClone(subDir, resolvedUrl, subBranch, creds, false);
                } else {
                    throw ex;
                }
            }
        }

        try (Git subGit = Git.open(subDir.toFile())) {
            checkoutTargetOrFetchDeeper(subGit, targetOid, creds);
        }
    }

    private static void runSubmoduleClone(
            Path subDir,
            String resolvedUrl,
            String subBranch,
            CredentialsProvider creds,
            boolean shallow
    ) throws Exception {
        CloneCommand clone = Git.cloneRepository()
                .setURI(resolvedUrl)
                .setDirectory(subDir.toFile())
                .setCloneSubmodules(false)
                .setCloneAllBranches(false)
                .setTimeout(TIMEOUT_SECONDS);
        if (shallow) {
            clone.setDepth(1).setNoTags();
        }
        if (subBranch != null && !subBranch.isBlank()) {
            String branch = subBranch.trim();
            clone.setBranch(branch);
            clone.setBranchesToClone(List.of("refs/heads/" + branch));
        }
        if (creds != null) {
            clone.setCredentialsProvider(creds);
        }
        try (Git ignored = clone.call()) {
            // Checked out shallow HEAD
        }
    }

    private static void checkoutTargetOrFetchDeeper(
            Git subGit,
            ObjectId targetOid,
            CredentialsProvider creds
    ) throws Exception {
        if (targetOid == null) {
            return;
        }
        Repository subRepo = subGit.getRepository();
        if (!subRepo.getObjectDatabase().has(targetOid)) {
            try {
                var exactFetch = subGit.fetch()
                        .setRemote("origin")
                        .setRefSpecs(new RefSpec(targetOid.name()))
                        .setDepth(1)
                        .setTimeout(TIMEOUT_SECONDS);
                if (creds != null) {
                    exactFetch.setCredentialsProvider(creds);
                }
                exactFetch.call();
            } catch (Exception ignored) {
            }
        }
        if (!subRepo.getObjectDatabase().has(targetOid)) {
            try {
                var deeperFetch = subGit.fetch()
                        .setRemote("origin")
                        .setDepth(50)
                        .setTimeout(TIMEOUT_SECONDS);
                if (creds != null) {
                    deeperFetch.setCredentialsProvider(creds);
                }
                deeperFetch.call();
            } catch (Exception ignored) {
            }
        }
        if (subRepo.getObjectDatabase().has(targetOid)) {
            subGit.checkout().setName(targetOid.name()).call();
        }
    }

    private static ObjectId resolveGitlinkOid(Path repoDir, String subPath) {
        try (Git parentGit = Git.open(repoDir.toFile())) {
            Repository parentRepo = parentGit.getRepository();
            ObjectId headId = parentRepo.resolve(Constants.HEAD);
            if (headId == null) {
                return null;
            }
            try (RevWalk revWalk = new RevWalk(parentRepo)) {
                RevCommit commit = revWalk.parseCommit(headId);
                try (TreeWalk treeWalk = TreeWalk.forPath(parentRepo, subPath, commit.getTree())) {
                    if (treeWalk != null) {
                        return treeWalk.getObjectId(0);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String readSubmoduleBranch(Path repoDir, String subName) {
        Path gmPath = repoDir.resolve(".gitmodules");
        if (!Files.isRegularFile(gmPath)) {
            return null;
        }
        try {
            FileBasedConfig cfg = new FileBasedConfig(gmPath.toFile(), FS.DETECTED);
            cfg.load();
            return cfg.getString("submodule", subName, "branch");
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean isPopulatedGitRepo(Path subDir) {
        if (!Files.exists(subDir.resolve(".git"))) {
            return false;
        }
        try (Git git = Git.open(subDir.toFile())) {
            return git.getRepository().resolve(Constants.HEAD) != null;
        } catch (Exception ex) {
            return false;
        }
    }

    private static void deleteSubtreeQuietly(Path target) {
        if (!Files.exists(target)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(target)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private String extractReason(Throwable ex) {
        Throwable cur = ex;
        String msg = ex.getMessage();
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                msg = cur.getMessage();
            }
        }
        return msg != null && !msg.isBlank() ? msg : ex.getClass().getSimpleName();
    }
}
