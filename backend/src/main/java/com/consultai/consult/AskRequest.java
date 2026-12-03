package com.consultai.consult;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskRequest(
        @NotBlank(message = "问题内容不能为空")
        @Size(max = 16000, message = "单次提问不能超过 16000 个字符")
        String question,
        boolean deepThinking
) {
}
