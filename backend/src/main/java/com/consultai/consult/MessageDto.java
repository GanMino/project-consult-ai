package com.consultai.consult;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record MessageDto(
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
    // Existing clients display the first file through the single-attachment endpoint.
    @JsonProperty("attachment")
    public ChatAttachment.Info firstAttachment() {
        return attachments == null || attachments.isEmpty() ? null : attachments.getFirst();
    }
}
