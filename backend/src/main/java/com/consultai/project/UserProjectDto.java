package com.consultai.project;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * End-user-facing ready project item (strictly excludes server paths, source URLs, credentials, systemPrompt, and knowledgeNotes).
 */
public record UserProjectDto(
        UUID id,
        String name,
        String description,
        String overviewStatus,
        boolean canViewCode,
        OffsetDateTime updatedAt,
        List<QuickPromptItem> quickPrompts
) {
    public UserProjectDto(
            UUID id,
            String name,
            String description,
            String overviewStatus,
            boolean canViewCode,
            OffsetDateTime updatedAt
    ) {
        this(id, name, description, overviewStatus, canViewCode, updatedAt, List.of());
    }
}
