package com.consultai.project;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * End-user-facing ready project item (strictly excludes server paths, source URLs, and credentials).
 */
public record UserProjectDto(
        UUID id,
        String name,
        String description,
        String overviewStatus,
        boolean canViewCode,
        OffsetDateTime updatedAt
) {
}
