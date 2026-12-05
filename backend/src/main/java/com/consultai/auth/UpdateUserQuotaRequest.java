package com.consultai.auth;

/**
 * Request body for {@code PATCH /api/admin/users/{id}/quota}.
 */
public record UpdateUserQuotaRequest(
        Integer dailyAskLimit
) {
}
