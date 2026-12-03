package com.consultai.llm;

import jakarta.validation.constraints.NotNull;

public record ToggleLlmConfigRequest(
        @NotNull(message = "enabled 不能为空") Boolean enabled
) {
}
