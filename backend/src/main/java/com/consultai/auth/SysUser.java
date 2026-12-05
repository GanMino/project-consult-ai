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
        OffsetDateTime createdAt,
        Integer dailyAskLimit
) {

    public SysUser(
            UUID id,
            String username,
            String passwordHash,
            String role,
            String status,
            int tokenVersion,
            OffsetDateTime createdAt
    ) {
        this(id, username, passwordHash, role, status, tokenVersion, createdAt, null);
    }

    public UserProfile toProfile() {
        return new UserProfile(id, username, role, status, createdAt, dailyAskLimit);
    }

    public AuthenticatedUser toAuthenticated() {
        return new AuthenticatedUser(id, username, role, status, tokenVersion);
    }
}
