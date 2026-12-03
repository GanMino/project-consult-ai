package com.consultai.auth;

/**
 * Response body for {@code POST /api/auth/login}.
 */
public record LoginResponse(String token, UserProfile user) {
}
