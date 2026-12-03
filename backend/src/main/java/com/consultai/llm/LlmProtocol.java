package com.consultai.llm;

import java.util.Locale;
import java.util.Optional;

public enum LlmProtocol {
    OPENAI("openai"),
    ANTHROPIC("anthropic"),
    GEMINI("gemini");

    private final String value;

    LlmProtocol(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Optional<LlmProtocol> fromValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (LlmProtocol p : values()) {
            if (p.value.equals(normalized)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }
}
