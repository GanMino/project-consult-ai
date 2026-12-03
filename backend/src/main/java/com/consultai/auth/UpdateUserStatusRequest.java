package com.consultai.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Request body for {@code PATCH /api/admin/users/{id}/status}.
 */
public record UpdateUserStatusRequest(
        @NotBlank(message = "状态不能为空")
        @Pattern(regexp = "ACTIVE|DISABLED", message = "状态仅支持 ACTIVE 或 DISABLED")
        String status
) {
}
