package com.consultai.project;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Transitions interrupted {@code PREPARING} and {@code ANALYZING} projects to {@code FAILED} on startup.
 */
@Component
public class ProjectStartupRecovery {

    private static final Logger log = LoggerFactory.getLogger(ProjectStartupRecovery.class);

    static final String INTERRUPTED_PREPARING_MSG = "服务重启中断，请重新刷新或重传";
    static final String INTERRUPTED_ANALYZING_MSG = "服务重启中断，请手动刷新概览";

    private final ProjectRepository projectRepository;

    public ProjectStartupRecovery(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedProjects() {
        int recoveredPreparing = projectRepository.failInterruptedPreparing(INTERRUPTED_PREPARING_MSG);
        int recoveredAnalyzing = projectRepository.failInterruptedAnalyzing(INTERRUPTED_ANALYZING_MSG);
        if (recoveredPreparing > 0 || recoveredAnalyzing > 0) {
            log.warn(
                    "Recovered interrupted project tasks on startup: preparing={}, analyzing={}",
                    recoveredPreparing,
                    recoveredAnalyzing
            );
        }
    }
}
