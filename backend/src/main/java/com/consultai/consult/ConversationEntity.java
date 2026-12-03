package com.consultai.consult;

import com.consultai.project.ProjectEntity;

import java.time.OffsetDateTime;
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
        OffsetDateTime createdAt
) {
    public ConversationDto toDto(String userRole) {
        boolean canViewCode = ProjectEntity.allowsCodeLocations(projectCitationVisibility, userRole);
        return new ConversationDto(id, projectId, projectName, projectDeleted, canViewCode, title, createdAt);
    }
}
