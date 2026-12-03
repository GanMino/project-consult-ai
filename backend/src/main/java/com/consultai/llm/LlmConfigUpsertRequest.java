package com.consultai.llm;

public record LlmConfigUpsertRequest(
        String name,
        String protocol,
        String baseUrl,
        String apiKey,
        String modelName,
        Double temperature,
        Integer maxTokens,
        Boolean enabled,
        Boolean isDefault
) {
}
