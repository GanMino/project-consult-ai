package com.consultai.consult;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ConversationDto(
        UUID id,
        UUID projectId,
        String projectName,
        boolean projectDeleted,
        boolean canViewCode,
        String title,
        OffsetDateTime createdAt,
        List<UUID> relatedProjectIds
) {
    public ConversationDto(UUID id, UUID projectId, String projectName, boolean projectDeleted,
            boolean canViewCode, String title, OffsetDateTime createdAt) {
        this(id, projectId, projectName, projectDeleted, canViewCode, title, createdAt, List.of());
    }

}
