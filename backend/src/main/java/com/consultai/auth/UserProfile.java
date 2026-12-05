package com.consultai.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Public user representation returned to clients without credential hashes.
 */
public record UserProfile(
        UUID id,
        String username,
        String role,
        String status,
        OffsetDateTime createdAt,
        Integer dailyAskLimit
) {
    public UserProfile(UUID id, String username, String role, String status, OffsetDateTime createdAt) {
        this(id, username, role, status, createdAt, null);
    }
}
