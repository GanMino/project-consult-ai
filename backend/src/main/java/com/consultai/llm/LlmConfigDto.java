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
        OffsetDateTime createdAt,
        String visionStatus
) {
    public LlmConfigDto(UUID id,
            String name,
            String protocol,
            String baseUrl,
            String apiKeyMasked,
            String modelName,
            Double temperature,
            Integer maxTokens,
            boolean isDefault,
            boolean enabled,
            OffsetDateTime createdAt) {
        this(id, name, protocol, baseUrl, apiKeyMasked, modelName,
                temperature, maxTokens, isDefault, enabled, createdAt, "UNKNOWN");
    }
}
