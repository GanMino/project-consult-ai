package com.consultai.project;

import com.consultai.crypto.SecretSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/**
 * Asynchronous task runner for Git clone/pull and project overview generation.
 */
@Component
public class ProjectAsyncWorker {

    private static final Logger log = LoggerFactory.getLogger(ProjectAsyncWorker.class);
    private static final int MAX_MSG_LEN = 1000;

    private final ProjectRepository projectRepository;
    private final GitRepositoryService gitRepositoryService;
    private final ProjectOverviewGenerator overviewGenerator;

    public ProjectAsyncWorker(
            ProjectRepository projectRepository,
            GitRepositoryService gitRepositoryService,
            ProjectOverviewGenerator overviewGenerator
    ) {
        this.projectRepository = projectRepository;
        this.gitRepositoryService = gitRepositoryService;
        this.overviewGenerator = overviewGenerator;
    }

    @Async("projectTaskExecutor")
    public void runOverviewAsync(UUID projectId, Path rootDir, SubmoduleSyncReport submoduleReport) {
        generateAndSaveOverview(projectId, rootDir, submoduleReport);
    }

    @Async("projectTaskExecutor")
    public void runGitCloneAsync(
            UUID projectId,
            String gitUrl,
            String gitBranch,
            boolean initSubmodules,
            GitCredential credential,
            Path managedProjectRoot,
            Path repoDir,
            Map<String, String> submoduleBranches
    ) {
        String[] secrets = credential != null ? credential.secrets() : new String[0];
        try {
            SubmoduleSyncReport report = gitRepositoryService.cloneRepository(
                    gitUrl, gitBranch, initSubmodules, credential, managedProjectRoot, repoDir, submoduleBranches
            );
            String warningSummary = report != null ? report.formatWarningsSummary() : null;
            projectRepository.updateStatusAndOverviewStatus(projectId, "READY", warningSummary, "ANALYZING");
            generateAndSaveOverview(projectId, repoDir, report);
        } catch (Exception ex) {
            log.warn("Git clone failed for project {}: {}", projectId, ex.getMessage());
            String safeMsg = truncate(SecretSanitizer.sanitize(extractReason(ex), secrets));
            projectRepository.updateStatusAndOverviewStatus(projectId, "FAILED", safeMsg, "PENDING");
        }
    }

    @Async("projectTaskExecutor")
    public void runGitPullAsync(
            UUID projectId,
            String gitUrl,
            String gitBranch,
            boolean initSubmodules,
            GitCredential credential,
            Path managedProjectRoot,
            Path repoDir,
            Map<String, String> submoduleBranches
    ) {
        String[] secrets = credential != null ? credential.secrets() : new String[0];
        try {
            SubmoduleSyncReport report = gitRepositoryService.pullRepository(
                    gitUrl, gitBranch, initSubmodules, credential, managedProjectRoot, repoDir, submoduleBranches
            );
            String warningSummary = report != null ? report.formatWarningsSummary() : null;
            projectRepository.updateStatusAndOverviewStatus(projectId, "READY", warningSummary, "ANALYZING");
            generateAndSaveOverview(projectId, repoDir, report);
        } catch (Exception ex) {
            log.warn("Git pull failed for project {}: {}", projectId, ex.getMessage());
            String safeMsg = truncate(SecretSanitizer.sanitize(extractReason(ex), secrets));
            projectRepository.updateStatus(projectId, "FAILED", safeMsg);
        }
    }

    void generateAndSaveOverview(UUID projectId, Path rootDir, SubmoduleSyncReport submoduleReport) {
        try {
            projectRepository.updateOverview(projectId, "ANALYZING", null, null);
            String overview = overviewGenerator.generate(rootDir, submoduleReport);
            projectRepository.updateOverview(projectId, "READY", overview, null);
        } catch (Exception ex) {
            log.warn("Overview generation failed for project {}: {}", projectId, ex.getMessage());
            String safeErr = truncate(extractReason(ex));
            projectRepository.updateOverview(projectId, "FAILED", null, safeErr);
        }
    }

    private String extractReason(Throwable ex) {
        if (ex.getMessage() != null && !ex.getMessage().isBlank()) {
            return ex.getMessage();
        }
        return ex.getClass().getSimpleName();
    }

    private String truncate(String msg) {
        if (msg == null || msg.length() <= MAX_MSG_LEN) {
            return msg;
        }
        return msg.substring(0, MAX_MSG_LEN);
    }
}
