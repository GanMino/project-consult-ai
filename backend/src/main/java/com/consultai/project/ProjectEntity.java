package com.consultai.project;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent record mapped from {@code project}.
 */
public record ProjectEntity(
        UUID id,
        String name,
        String description,
        String sourceType,
        String sourceRef,
        String gitBranch,
        boolean initSubmodules,
        String rootPath,
        byte[] gitCredentialEnc,
        String status,
        String errorMessage,
        String overviewStatus,
        String overviewText,
        String overviewError,
        UUID llmConfigId,
        String systemPrompt,
        String citationVisibility,
        OffsetDateTime deletedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Integer agentMaxIterations,
        Map<String, String> submoduleBranches,
        String knowledgeNotes,
        List<QuickPromptItem> quickPrompts,
        String accessScope,
        byte[] webhookSecretEnc
) {
    public ProjectEntity(
            UUID id,
            String name,
            String description,
            String sourceType,
            String sourceRef,
            String gitBranch,
            boolean initSubmodules,
            String rootPath,
            byte[] gitCredentialEnc,
            String status,
            String errorMessage,
            String overviewStatus,
            String overviewText,
            String overviewError,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            OffsetDateTime deletedAt,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            Integer agentMaxIterations,
            Map<String, String> submoduleBranches,
            String knowledgeNotes,
            List<QuickPromptItem> quickPrompts
    ) {
        this(id, name, description, sourceType, sourceRef, gitBranch, initSubmodules, rootPath, gitCredentialEnc,
                status, errorMessage, overviewStatus, overviewText, overviewError, llmConfigId, systemPrompt,
                citationVisibility, deletedAt, createdAt, updatedAt, agentMaxIterations, submoduleBranches,
                knowledgeNotes, quickPrompts, ACCESS_ALL, null);
    }

    public ProjectEntity(
            UUID id,
            String name,
            String description,
            String sourceType,
            String sourceRef,
            String gitBranch,
            boolean initSubmodules,
            String rootPath,
            byte[] gitCredentialEnc,
            String status,
            String errorMessage,
            String overviewStatus,
            String overviewText,
            String overviewError,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            OffsetDateTime deletedAt,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            Integer agentMaxIterations,
            Map<String, String> submoduleBranches
    ) {
        this(id, name, description, sourceType, sourceRef, gitBranch, initSubmodules, rootPath, gitCredentialEnc,
                status, errorMessage, overviewStatus, overviewText, overviewError, llmConfigId, systemPrompt,
                citationVisibility, deletedAt, createdAt, updatedAt, agentMaxIterations, submoduleBranches,
                null, List.of());
    }
    public static final String CITATION_ADMIN_ONLY = "ADMIN_ONLY";
    public static final String CITATION_ALL = "ALL";
    public static final String ACCESS_ALL = "ALL";
    public static final String ACCESS_MEMBERS = "MEMBERS";

    public static boolean allowsCodeLocations(String citationVisibility, String userRole) {
        return "ADMIN".equalsIgnoreCase(userRole) || CITATION_ALL.equalsIgnoreCase(citationVisibility);
    }

    public boolean allowsCodeLocationsFor(String userRole) {
        return allowsCodeLocations(citationVisibility, userRole);
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public boolean isReady() {
        return deletedAt == null && "READY".equals(status);
    }

    public AdminProjectDto toAdminDto() {
        return toAdminDto(List.of());
    }

    public AdminProjectDto toAdminDto(List<UUID> memberUserIds) {
        return new AdminProjectDto(
                id,
                name,
                description,
                sourceType,
                sourceRef,
                gitBranch,
                initSubmodules,
                gitCredentialEnc != null && gitCredentialEnc.length > 0,
                status,
                errorMessage,
                overviewStatus,
                overviewText,
                overviewError,
                llmConfigId,
                systemPrompt,
                citationVisibility != null ? citationVisibility : CITATION_ADMIN_ONLY,
                createdAt,
                updatedAt,
                agentMaxIterations,
                submoduleBranches,
                knowledgeNotes,
                quickPrompts != null ? quickPrompts : List.of(),
                accessScope != null ? accessScope : ACCESS_ALL,
                memberUserIds != null ? List.copyOf(memberUserIds) : List.of(),
                webhookSecretEnc != null && webhookSecretEnc.length > 0
        );
    }

    public UserProjectDto toUserDto(String userRole) {
        return new UserProjectDto(
                id,
                name,
                description,
                overviewStatus,
                allowsCodeLocationsFor(userRole),
                updatedAt,
                quickPrompts != null ? quickPrompts : List.of()
        );
    }
}
