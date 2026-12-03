package com.consultai.llm;

import java.time.OffsetDateTime;
import java.util.UUID;

public record LlmConfigDto(
        UUID id,
        String name,
        String protocol,
        String baseUrl,
        String apiKeyMasked,
        String modelName,
        Double temperature,
        Integer maxTokens,
        boolean isDefault,
        boolean enabled,
        OffsetDateTime createdAt
) {
}
