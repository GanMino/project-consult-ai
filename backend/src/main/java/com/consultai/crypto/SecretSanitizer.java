package com.consultai.crypto;

import java.util.regex.Pattern;

/**
 * Strips plaintext API keys and common credential query/header patterns from error strings and logs.
 */
public final class SecretSanitizer {

    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern QUERY_KEY_PATTERN = Pattern.compile("(?i)([?&](?:key|api_key|token|secret)=)[^&\\s]+");

    private SecretSanitizer() {
    }

    public static String sanitize(String raw, String... secrets) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String sanitized = raw;
        if (secrets != null) {
            for (String secret : secrets) {
                if (secret != null && !secret.isBlank()) {
                    sanitized = sanitized.replace(secret, "[REDACTED]");
                }
            }
        }
        sanitized = BEARER_PATTERN.matcher(sanitized).replaceAll("Bearer [REDACTED]");
        sanitized = QUERY_KEY_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]");
        return sanitized;
    }
}
