package com.consultai.consult;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for renaming an existing conversation.
 */
public record RenameConversationRequest(
        @NotBlank(message = "会话标题不能为空")
        @Size(max = 128, message = "会话标题不能超过 128 个字符")
        String title
) {
}
