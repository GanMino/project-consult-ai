package com.consultai.consult;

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
        OffsetDateTime createdAt
) {
}
