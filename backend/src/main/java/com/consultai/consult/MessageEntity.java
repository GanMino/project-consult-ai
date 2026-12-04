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
        String finishReason,
        String sourceRevision,
        OffsetDateTime createdAt,
        List<ChatAttachment.Info> attachments,
        List<UUID> relatedProjectIds
) {
    public MessageEntity(UUID id, UUID conversationId, String role, String content,
            List<ToolTraceItem> toolTrace, List<FileCitation> citations, String finishReason,
            String sourceRevision, OffsetDateTime createdAt, List<ChatAttachment.Info> attachments) {
        this(id, conversationId, role, content, toolTrace, citations, finishReason, sourceRevision, createdAt,
            attachments, List.of());
    }

    public MessageEntity(UUID id, UUID conversationId, String role, String content, List<ToolTraceItem> toolTrace,
                         List<FileCitation> citations, OffsetDateTime createdAt) {
        this(id, conversationId, role, content, toolTrace, citations, null, null, createdAt, List.of());
    }

    public MessageDto toDto() {
        return new MessageDto(id, conversationId, role, content, toolTrace, citations, finishReason, sourceRevision, createdAt, attachments, relatedProjectIds);
    }
}
