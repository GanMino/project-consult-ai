package com.consultai.project;

import com.consultai.crypto.SecretSanitizer;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.lib.SubmoduleConfig.FetchRecurseSubmodulesMode;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.FetchResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.TagOpt;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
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
import java.util.Map;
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
                String subPath,
                String branchOverride,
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
        return syncAndUpdateSubmodules(repoDir, parentRepoUri, parentCreds, Map.of(), secretsToSanitize);
    }

    public SubmoduleSyncReport syncAndUpdateSubmodules(
            Path repoDir,
            URI parentRepoUri,
            CredentialsProvider parentCreds,
            Map<String, String> submoduleBranches,
            String... secretsToSanitize
    ) {
        List<SubmoduleStatusItem> items = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        AtomicInteger totalCounter = new AtomicInteger(0);

        Path projectRoot = resolveRealRoot(repoDir);
        syncRecursive(projectRoot, projectRoot, parentRepoUri, parentCreds, submoduleBranches,
                1, totalCounter, items, warnings, secretsToSanitize);
        for (var entry : submoduleBranches.entrySet()) {
            var status = items.stream().filter(item -> item.path().equals(entry.getKey())).findFirst();
            if (status.isEmpty() || !"OK".equals(status.get().status())) {
                String reason = status.map(SubmoduleStatusItem::message).orElse("在当前检出的 .gitmodules 中未找到此路径");
                throw new IllegalStateException("无法同步子模块 " + entry.getKey() + " 的分支 " + entry.getValue() + "：" + reason);
            }
        }
        return new SubmoduleSyncReport(List.copyOf(items), List.copyOf(warnings));
    }

    private void syncRecursive(
            Path projectRoot,
            Path repoDir,
            URI parentRepoUri,
            CredentialsProvider parentCreds,
            Map<String, String> submoduleBranches,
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
            String subPath = realRepoRoot.relativize(subDir).toString().replace('\\', '/');
            String projectPath = projectRoot.relativize(subDir).toString().replace('\\', '/');
            String branch = submoduleBranches.get(projectPath);

            String resolvedUrl = GitUrlValidator.resolveSubmoduleUrl(parentRepoUri, rawUrl);
            if (isDangerousLocalUrl(resolvedUrl)) {
                throw new SubmoduleSecurityException(
                        "检测到非法本地子模块协议或路径（" + rawPath + " -> " + resolvedUrl + "），已拦截"
                );
            }

            if (!GitUrlValidator.isHttpOrHttps(resolvedUrl)) {
                String msg = "子模块 " + projectPath + " 使用非 HTTP(S) 协议（" + resolvedUrl + "），已跳过";
                items.add(new SubmoduleStatusItem(projectPath, rawUrl, resolvedUrl, "SKIPPED", msg));
                warnings.add(msg);
                continue;
            }

            URI childUri = URI.create(resolvedUrl);
            CredentialsProvider effectiveCreds = GitUrlValidator.isSameOrigin(parentRepoUri, childUri)
                    ? parentCreds
                    : null;

            try {
                syncExecutor.syncAndUpdate(realRepoRoot, subPath, branch, resolvedUrl, effectiveCreds);
                String message = branch == null ? "已同步" : "已同步分支 " + branch;
                items.add(new SubmoduleStatusItem(projectPath, rawUrl, resolvedUrl, "OK", message));

                if (Files.isRegularFile(subDir.resolve(".gitmodules"))) {
                    syncRecursive(
                            projectRoot,
                            subDir,
                            childUri,
                            effectiveCreds,
                            submoduleBranches,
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
                String msg = "子模块 " + projectPath + " 拉取失败：" + safeReason;
                items.add(new SubmoduleStatusItem(projectPath, rawUrl, resolvedUrl, "FAILED", safeReason));
                warnings.add(msg);
            }
        }
    }

    public List<SubmoduleStatusItem> inspectDeclaredSubmodules(Path repoDir, SubmoduleSyncReport syncReport) {
        if (syncReport != null && !syncReport.items().isEmpty()) {
            return syncReport.items();
        }
        Path gitmodulesPath = repoDir.resolve(".gitmodules");
        if (!Files.isRegularFile(gitmodulesPath)) {
            return List.of();
        }
        FileBasedConfig cfg = readGitmodules(gitmodulesPath);
        List<SubmoduleStatusItem> result = new ArrayList<>();
        for (String subName : cfg.getSubsections("submodule")) {
            String rawPath = cfg.getString("submodule", subName, "path");
            String rawUrl = cfg.getString("submodule", subName, "url");
            String status = isSubmodulePopulated(repoDir, rawPath) ? "OK" : "UNINITIALIZED";
            String msg = "OK".equals(status) ? "目录非空" : "未初始化或目录为空";
            result.add(new SubmoduleStatusItem(rawPath, rawUrl, rawUrl, status, msg));
        }
        return result;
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

    private static Path validateSubmodulePath(Path realRepoRoot, String rawPath) {
        if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
            throw new SubmoduleSecurityException("子模块 path 为空或包含非法字符");
        }
        String unified = rawPath.trim().replace('\\', '/');
        if (unified.startsWith("/") || (unified.length() >= 2 && unified.charAt(1) == ':')) {
            throw new SubmoduleSecurityException("子模块禁止使用绝对路径: " + rawPath);
        }
        for (String seg : unified.split("/")) {
            if ("..".equals(seg) || ".".equals(seg) || ".git".equalsIgnoreCase(seg)) {
                throw new SubmoduleSecurityException("子模块路径包含越界片段: " + rawPath);
            }
        }
        Path candidate = realRepoRoot.resolve(unified).normalize();
        if (!candidate.startsWith(realRepoRoot) || candidate.equals(realRepoRoot)) {
            throw new SubmoduleSecurityException("子模块路径越出仓库根目录: " + rawPath);
        }
        for (Path current = candidate; !current.equals(realRepoRoot); current = current.getParent()) {
            if (Files.isSymbolicLink(current)) {
                throw new SubmoduleSecurityException("子模块路径不允许包含符号链接: " + rawPath);
            }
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

    static void defaultSyncAndUpdate(
            Path repoDir,
            String subPath,
            String branchOverride,
            String resolvedUrl,
            CredentialsProvider creds
    ) throws Exception {
        ObjectId gitlink = resolveGitlinkOid(repoDir, subPath);
        Path subDir = repoDir.resolve(subPath);
        if (!isPopulatedGitRepo(subDir)) {
            deleteSubtree(subDir);
            try (Git ignored = Git.init().setDirectory(subDir.toFile()).call()) {
                // Each submodule is managed as an independent checkout.
            }
        }
        try (Git subGit = Git.open(subDir.toFile())) {
            StoredConfig config = subGit.getRepository().getConfig();
            config.setString("remote", "origin", "url", resolvedUrl);
            config.setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*");
            config.save();

            ObjectId target = gitlink;
            if (branchOverride != null) {
                String source = Constants.R_HEADS + branchOverride;
                String destination = Constants.R_REMOTES + "origin/" + branchOverride;
                FetchResult fetched = fetch(subGit, new RefSpec("+" + source + ":" + destination), creds, true);
                var remoteHead = fetched.getAdvertisedRef(source);
                if (remoteHead == null || remoteHead.getObjectId() == null) {
                    throw new IOException("远端分支不存在：" + branchOverride);
                }
                target = remoteHead.getObjectId();
            } else if (!subGit.getRepository().getObjectDatabase().has(gitlink)) {
                // Servers that disallow requests by object ID require a fetch of the advertised branches.
                try {
                    fetch(subGit, new RefSpec(gitlink.name()), creds, true);
                } catch (Exception ex) {
                    if (GitRepositoryService.isAuthFailure(ex)) {
                        throw ex;
                    }
                    fetch(subGit, new RefSpec("+refs/heads/*:refs/remotes/origin/*"), creds, false);
                }
            }
            prepareNestedModulePaths(subGit.getRepository(), target);
            subGit.checkout().setName(target.name()).call();
        }
    }

    private static void prepareNestedModulePaths(Repository repo, ObjectId target) throws IOException {
        ObjectId current = repo.resolve(Constants.HEAD);
        if (current == null || current.equals(target)) {
            return;
        }
        Path worktree = repo.getWorkTree().toPath().toRealPath();
        // JGit leaves independent worktrees behind and cannot create a module directory over a tracked file.
        try (RevWalk walk = new RevWalk(repo); TreeWalk diff = new TreeWalk(repo)) {
            diff.addTree(walk.parseCommit(current).getTree());
            diff.addTree(walk.parseCommit(target).getTree());
            diff.setFilter(TreeFilter.ANY_DIFF);
            diff.setRecursive(true);
            while (diff.next()) {
                FileMode before = diff.getFileMode(0);
                FileMode after = diff.getFileMode(1);
                if (FileMode.GITLINK.equals(before) && !FileMode.GITLINK.equals(after)) {
                    Path obsolete = validateSubmodulePath(worktree, diff.getPathString());
                    if (isPopulatedGitRepo(obsolete)) {
                        deleteSubtree(obsolete);
                    }
                } else if (before.getObjectType() == Constants.OBJ_BLOB && FileMode.GITLINK.equals(after)) {
                    Path file = validateSubmodulePath(worktree, diff.getPathString());
                    if (Files.isRegularFile(file)) {
                        Files.delete(file);
                    }
                }
            }
        }
    }

    private static FetchResult fetch(Git git, RefSpec refSpec, CredentialsProvider creds, boolean shallow)
            throws Exception {
        FetchCommand command = git.fetch().setRemote("origin").setRefSpecs(refSpec)
                .setRecurseSubmodules(FetchRecurseSubmodulesMode.NO)
                .setTagOpt(TagOpt.NO_TAGS).setTimeout(TIMEOUT_SECONDS);
        if (creds != null) {
            command.setCredentialsProvider(creds);
        }
        if (shallow) {
            command.setDepth(1);
        } else if (!git.getRepository().getObjectDatabase().getShallowCommits().isEmpty()) {
            command.setUnshallow(true);
        }
        try {
            return command.call();
        } catch (Exception ex) {
            if (shallow && !GitRepositoryService.isAuthFailure(ex) && GitRepositoryService.isShallowUnsupported(ex)) {
                return fetch(git, refSpec, creds, false);
            }
            throw ex;
        }
    }

    private static ObjectId resolveGitlinkOid(Path repoDir, String subPath) throws IOException {
        try (Git parentGit = Git.open(repoDir.toFile())) {
            Repository parentRepo = parentGit.getRepository();
            try (RevWalk walk = new RevWalk(parentRepo)) {
                RevCommit commit = walk.parseCommit(parentRepo.resolve(Constants.HEAD));
                try (TreeWalk tree = TreeWalk.forPath(parentRepo, subPath, commit.getTree())) {
                    if (tree != null && FileMode.GITLINK.equals(tree.getFileMode(0))) {
                        return tree.getObjectId(0);
                    }
                }
            }
        }
        throw new IOException("父仓库未记录子模块提交：" + subPath);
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

    private static void deleteSubtree(Path target) throws IOException {
        if (Files.exists(target)) {
            try (Stream<Path> walk = Files.walk(target)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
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
