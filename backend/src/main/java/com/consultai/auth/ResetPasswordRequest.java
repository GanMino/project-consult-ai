package com.consultai.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/admin/users/{id}/reset-password}.
 */
public record ResetPasswordRequest(
        @NotBlank(message = "新密码不能为空")
        @Size(min = 6, max = 128, message = "新密码长度需在 6 到 128 位之间")
        String newPassword
) {
}
