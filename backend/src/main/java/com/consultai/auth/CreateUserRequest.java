package com.consultai.auth;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/admin/users}.
 */
public record CreateUserRequest(
        @NotBlank(message = "用户名不能为空")
        @Size(min = 2, max = 64, message = "用户名长度需在 2 到 64 位之间")
        String username,
        @NotBlank(message = "初始密码不能为空")
        @Size(min = 6, max = 128, message = "初始密码长度需在 6 到 128 位之间")
        String password,
        @NotBlank(message = "角色不能为空")
        @Pattern(regexp = "ADMIN|USER", message = "角色仅支持 ADMIN 或 USER")
        String role,
        @Min(value = 1, message = "每日提问上限须为 1 至 100000 之间的正整数")
        @Max(value = 100000, message = "每日提问上限须为 1 至 100000 之间的正整数")
        Integer dailyAskLimit
) {
    public CreateUserRequest(String username, String password, String role) {
        this(username, password, role, null);
    }
}
