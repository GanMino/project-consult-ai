package com.consultai.consult;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateConversationRequest(
        @NotNull(message = "工程 ID 不能为空") UUID projectId,
        @Size(max = 255, message = "会话标题不能超过 255 个字符") String title
) {
}
