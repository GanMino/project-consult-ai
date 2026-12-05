package com.consultai.project;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Administrator-facing project view (omits raw internal disk paths and encrypted credentials).
 */
public record AdminProjectDto(
        UUID id,
        String name,
        String description,
        String sourceType,
        String sourceRef,
        String gitBranch,
        boolean initSubmodules,
        boolean hasGitCredential,
        String status,
        String errorMessage,
        String overviewStatus,
        String overviewText,
        String overviewError,
        UUID llmConfigId,
        String systemPrompt,
        String citationVisibility,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Integer agentMaxIterations,
        Map<String, String> submoduleBranches,
        String knowledgeNotes,
        List<QuickPromptItem> quickPrompts,
        String accessScope,
        List<UUID> memberUserIds,
        boolean hasWebhookSecret
) {
    public AdminProjectDto(
            UUID id,
            String name,
            String description,
            String sourceType,
            String sourceRef,
            String gitBranch,
            boolean initSubmodules,
            boolean hasGitCredential,
            String status,
            String errorMessage,
            String overviewStatus,
            String overviewText,
            String overviewError,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            Integer agentMaxIterations,
            Map<String, String> submoduleBranches,
            String knowledgeNotes,
            List<QuickPromptItem> quickPrompts
    ) {
        this(id, name, description, sourceType, sourceRef, gitBranch, initSubmodules, hasGitCredential,
                status, errorMessage, overviewStatus, overviewText, overviewError, llmConfigId, systemPrompt,
                citationVisibility, createdAt, updatedAt, agentMaxIterations, submoduleBranches, knowledgeNotes,
                quickPrompts, ProjectEntity.ACCESS_ALL, List.of(), false);
    }
}
