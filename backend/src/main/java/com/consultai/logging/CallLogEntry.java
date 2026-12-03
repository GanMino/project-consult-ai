package com.consultai.logging;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Persistent record mapped from {@code llm_call_log}.
 */
public record CallLogEntry(
        UUID id,
        String callType,
        UUID userId,
        UUID projectId,
        UUID conversationId,
        UUID configId,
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
