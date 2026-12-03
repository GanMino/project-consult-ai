package com.consultai.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Persistent user record mapped from {@code sys_user}.
 */
public record SysUser(
        UUID id,
        String username,
        String passwordHash,
        String role,
        String status,
        int tokenVersion,
        OffsetDateTime createdAt
) {

    public UserProfile toProfile() {
        return new UserProfile(id, username, role, status, createdAt);
    }

    public AuthenticatedUser toAuthenticated() {
        return new AuthenticatedUser(id, username, role, status, tokenVersion);
    }
}
