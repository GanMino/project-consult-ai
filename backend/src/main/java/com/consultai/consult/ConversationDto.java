package com.consultai.consult;

import java.time.OffsetDateTime;
import java.util.UUID;

public record ConversationDto(
        UUID id,
        UUID projectId,
        String projectName,
        boolean projectDeleted,
        boolean canViewCode,
        String title,
        OffsetDateTime createdAt
) {
}
