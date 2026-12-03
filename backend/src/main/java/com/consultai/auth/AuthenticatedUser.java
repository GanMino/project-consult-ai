package com.consultai.auth;

import java.util.UUID;

/**
 * Authenticated principal placed in {@link org.springframework.security.core.context.SecurityContext}.
 */
public record AuthenticatedUser(
        UUID id,
        String username,
        String role,
        String status,
        int tokenVersion
) {
}
