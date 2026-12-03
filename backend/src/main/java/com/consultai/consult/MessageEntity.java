package com.consultai.consult;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Persistent record mapped from {@code message}.
 */
public record MessageEntity(
        UUID id,
        UUID conversationId,
        String role,
        String content,
        List<ToolTraceItem> toolTrace,
        List<FileCitation> citations,
        OffsetDateTime createdAt
) {
    public MessageDto toDto() {
        return new MessageDto(id, conversationId, role, content, toolTrace, citations, createdAt);
    }
}
