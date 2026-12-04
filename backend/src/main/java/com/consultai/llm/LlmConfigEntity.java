package com.consultai.llm;

import java.time.OffsetDateTime;
import java.util.UUID;

public record LlmConfigEntity(
        UUID id,
        String name,
        String protocol,
        String baseUrl,
        byte[] apiKeyEnc,
        String modelName,
        Double temperature,
        Integer maxTokens,
        boolean isDefault,
        boolean enabled,
        OffsetDateTime createdAt,
        String visionStatus
) {
    public LlmConfigEntity(UUID id,
            String name,
            String protocol,
            String baseUrl,
            byte[] apiKeyEnc,
            String modelName,
            Double temperature,
            Integer maxTokens,
            boolean isDefault,
            boolean enabled,
            OffsetDateTime createdAt) {
        this(id, name, protocol, baseUrl, apiKeyEnc, modelName,
                temperature, maxTokens, isDefault, enabled, createdAt, "UNKNOWN");
    }
}
