package com.consultai.logging;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Administrator-facing call log view enriched with joined display names when available.
 */
public record CallLogDto(
        UUID id,
        String callType,
        UUID userId,
        String username,
        UUID projectId,
        String projectName,
        UUID conversationId,
        UUID configId,
        String configName,
        String modelName,
        String protocol,
        Integer promptTokens,
        Integer completionTokens,
        long latencyMs,
        String status,
        String error,
        OffsetDateTime createdAt
) {
}
