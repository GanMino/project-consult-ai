package com.consultai.consult;

import com.consultai.project.ProjectEntity;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Persistent record mapped from {@code conversation}.
 */
public record ConversationEntity(
        UUID id,
        UUID userId,
        UUID projectId,
        String projectName,
        boolean projectDeleted,
        String projectCitationVisibility,
        String title,
        OffsetDateTime createdAt,
        List<UUID> relatedProjectIds
) {
    public ConversationEntity(UUID id, UUID userId, UUID projectId, String projectName, boolean projectDeleted,
            String projectCitationVisibility, String title, OffsetDateTime createdAt) {
        this(id, userId, projectId, projectName, projectDeleted, projectCitationVisibility, title, createdAt,
            List.of());
    }

    public ConversationDto toDto(String userRole) {
        boolean canViewCode = ProjectEntity.allowsCodeLocations(projectCitationVisibility, userRole);
        return new ConversationDto(id, projectId, projectName, projectDeleted, canViewCode, title, createdAt, relatedProjectIds);
    }
}
