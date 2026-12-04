package com.consultai.project;

import com.consultai.common.AppException;
import com.consultai.crypto.SecretSanitizer;
import org.eclipse.jgit.api.CloneCommand;
import org.eclipse.jgit.api.CreateBranchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.PullCommand;
import org.eclipse.jgit.api.PullResult;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.SubmoduleConfig.FetchRecurseSubmodulesMode;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Executes secure JGit clone and pull operations with {@code setCloneSubmodules(false)}
 * followed by explicit {@link GitSubmoduleInitializer} validation, including automatic
 * Gogs/GitLab/GitHub HTTP PAT Basic Auth fallback.
 */
@Service
public class GitRepositoryService {

    private static final int TIMEOUT_SECONDS = 120;

    private final GitSubmoduleInitializer submoduleInitializer;
    private final ProjectPathSandbox sandbox;

    public GitRepositoryService(GitSubmoduleInitializer submoduleInitializer, ProjectPathSandbox sandbox) {
        this.submoduleInitializer = submoduleInitializer;
        this.sandbox = sandbox;
    }

    public SubmoduleSyncReport cloneRepository(
            String gitUrl,
            String gitBranch,
            boolean initSubmodules,
            GitCredential credential,
            Path managedProjectRoot,
            Path repoDir,
            Map<String, String> submoduleBranches
    ) {
        URI parentUri = GitUrlValidator.validateHttpGitUrl(gitUrl);
        List<CredentialsProvider> candidates = credential != null ? credential.toCandidateProviders() : List.of();
        String[] secrets = credential != null ? credential.secrets() : new String[0];

        try {
            CredentialsProvider winningCreds = executeCloneWithAuthFallback(
                    gitUrl.trim(), gitBranch, candidates, managedProjectRoot, repoDir
            );

            if (initSubmodules) {
                return submoduleInitializer.syncAndUpdateSubmodules(repoDir, parentUri, winningCreds, submoduleBranches, secrets);
            }
            return SubmoduleSyncReport.empty();
        } catch (SubmoduleSecurityException secEx) {
            cleanupQuietly(managedProjectRoot, repoDir);
            throw secEx;
        } catch (AppException ex) {
            cleanupQuietly(managedProjectRoot, repoDir);
            throw ex;
        } catch (Exception ex) {
            cleanupQuietly(managedProjectRoot, repoDir);
            String msg = SecretSanitizer.sanitize(extractReason(ex), secrets);
            throw new IllegalStateException("Git 克隆失败：" + msg, ex);
        }
    }

    public SubmoduleSyncReport pullRepository(
            String gitUrl,
            String gitBranch,
            boolean initSubmodules,
            GitCredential credential,
            Path managedProjectRoot,
            Path repoDir,
            Map<String, String> submoduleBranches
    ) {
        if (!Files.isDirectory(repoDir.resolve(".git"))) {
            return cloneRepository(gitUrl, gitBranch, initSubmodules, credential, managedProjectRoot, repoDir, submoduleBranches);
        }

        URI parentUri = GitUrlValidator.validateHttpGitUrl(gitUrl);
        List<CredentialsProvider> candidates = credential != null ? credential.toCandidateProviders() : List.of();
        String[] secrets = credential != null ? credential.secrets() : new String[0];

        try {
            CredentialsProvider winningCreds = executePullWithAuthFallback(gitBranch, candidates, repoDir);

            if (initSubmodules) {
                return submoduleInitializer.syncAndUpdateSubmodules(repoDir, parentUri, winningCreds, submoduleBranches, secrets);
            }
            return SubmoduleSyncReport.empty();
        } catch (SubmoduleSecurityException secEx) {
            throw secEx;
        } catch (Exception ex) {
            String msg = SecretSanitizer.sanitize(extractReason(ex), secrets);
            throw new IllegalStateException("Git 拉取失败：" + msg, ex);
        }
    }

    private CredentialsProvider executeCloneWithAuthFallback(
            String gitUrl,
            String gitBranch,
            List<CredentialsProvider> candidates,
            Path managedProjectRoot,
            Path repoDir
    ) throws Exception {
        if (candidates.isEmpty()) {
            cloneOnce(gitUrl, gitBranch, null, managedProjectRoot, repoDir);
            return null;
        }

        Exception lastAuthError = null;
        for (int i = 0; i < candidates.size(); i++) {
            CredentialsProvider provider = candidates.get(i);
            try {
                cloneOnce(gitUrl, gitBranch, provider, managedProjectRoot, repoDir);
                return provider;
            } catch (Exception ex) {
                if (isAuthFailure(ex) && i < candidates.size() - 1) {
                    lastAuthError = ex;
                    continue;
                }
                throw ex;
            }
        }
        throw lastAuthError != null ? lastAuthError : new IllegalStateException("Git 认证失败");
    }

    private void cloneOnce(
            String gitUrl,
            String gitBranch,
            CredentialsProvider creds,
            Path managedProjectRoot,
            Path repoDir
    ) throws Exception {
        try {
            runCloneCommand(gitUrl, gitBranch, creds, managedProjectRoot, repoDir, true);
        } catch (Exception ex) {
            if (!isAuthFailure(ex) && isShallowUnsupported(ex)) {
                runCloneCommand(gitUrl, gitBranch, creds, managedProjectRoot, repoDir, false);
            } else {
                throw ex;
            }
        }
    }

    private void runCloneCommand(
            String gitUrl,
            String gitBranch,
            CredentialsProvider creds,
            Path managedProjectRoot,
            Path repoDir,
            boolean shallow
    ) throws Exception {
        sandbox.deleteDirectorySafely(managedProjectRoot, repoDir);
        Files.createDirectories(repoDir);

        CloneCommand clone = Git.cloneRepository()
                .setURI(gitUrl)
                .setDirectory(repoDir.toFile())
                .setCloneSubmodules(false)
                .setCloneAllBranches(false)
                .setTimeout(TIMEOUT_SECONDS);
        if (shallow) {
            clone.setDepth(1).setNoTags();
        }
        if (gitBranch != null && !gitBranch.isBlank()) {
            String branch = gitBranch.trim();
            clone.setBranch(branch);
            clone.setBranchesToClone(List.of("refs/heads/" + branch));
        }
        if (creds != null) {
            clone.setCredentialsProvider(creds);
        }
        try (Git ignored = clone.call()) {
            // Main repo cloned without unvalidated submodule recursion
        }
    }

    static boolean isShallowUnsupported(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("shallow") || lower.contains("not supported") || lower.contains("does not support")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    private CredentialsProvider executePullWithAuthFallback(
            String gitBranch,
            List<CredentialsProvider> candidates,
            Path repoDir
    ) throws Exception {
        if (candidates.isEmpty()) {
            pullOnce(gitBranch, null, repoDir);
            return null;
        }

        Exception lastAuthError = null;
        for (int i = 0; i < candidates.size(); i++) {
            CredentialsProvider provider = candidates.get(i);
            try {
                pullOnce(gitBranch, provider, repoDir);
                return provider;
            } catch (Exception ex) {
                if (isAuthFailure(ex) && i < candidates.size() - 1) {
                    lastAuthError = ex;
                    continue;
                }
                throw ex;
            }
        }
        throw lastAuthError != null ? lastAuthError : new IllegalStateException("Git 认证失败");
    }

    private void pullOnce(String gitBranch, CredentialsProvider creds, Path repoDir) throws Exception {
        try (Git git = Git.open(repoDir.toFile())) {
            if (gitBranch != null && !gitBranch.isBlank()) {
                String desiredBranch = gitBranch.trim();
                var fetchCmd = git.fetch().setTimeout(TIMEOUT_SECONDS).setRecurseSubmodules(FetchRecurseSubmodulesMode.NO);
                if (creds != null) {
                    fetchCmd.setCredentialsProvider(creds);
                }
                fetchCmd.call();

                String currentBranch = git.getRepository().getBranch();
                if (!desiredBranch.equals(currentBranch)) {
                    Ref localRef = git.getRepository().findRef("refs/heads/" + desiredBranch);
                    if (localRef != null) {
                        git.checkout().setName(desiredBranch).call();
                    } else {
                        git.checkout()
                                .setCreateBranch(true)
                                .setName(desiredBranch)
                                .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                                .setStartPoint("origin/" + desiredBranch)
                                .call();
                    }
                }
            }

            PullCommand pull = git.pull().setTimeout(TIMEOUT_SECONDS).setRecurseSubmodules(FetchRecurseSubmodulesMode.NO);
            if (creds != null) {
                pull.setCredentialsProvider(creds);
            }
            PullResult result = pull.call();
            if (result != null && !result.isSuccessful()) {
                throw new IllegalStateException("Git pull 未能完成合并");
            }
        }
    }

    static boolean isAuthFailure(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("not authorized")
                        || lower.contains("authentication is required")
                        || lower.contains("authentication not supported")
                        || lower.contains("401")
                        || lower.contains("invalid username or password")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    private void cleanupQuietly(Path managedProjectRoot, Path repoDir) {
        try {
            sandbox.deleteDirectorySafely(managedProjectRoot, repoDir);
        } catch (Exception ignored) {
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
