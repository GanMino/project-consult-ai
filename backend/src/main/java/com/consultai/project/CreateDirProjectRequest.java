package com.consultai.project;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record CreateDirProjectRequest(
        @NotBlank(message = "工程名称不能为空") @Size(max = 128, message = "工程名称不能超过 128 个字符") String name,
        String description,
        @NotBlank(message = "子目录路径不能为空") String subPath,
        UUID llmConfigId,
        @Size(max = 8000, message = "工程全局 Prompt 不能超过 8000 个字符") String systemPrompt,
        String citationVisibility,
        @jakarta.validation.constraints.Positive(message = "检索轮数必须为正整数") Integer agentMaxIterations,
        @Size(max = 16000, message = "工程补充知识不能超过 16000 个字符") String knowledgeNotes,
        List<QuickPromptItem> quickPrompts,
        String accessScope,
        List<UUID> memberUserIds
) {
    public CreateDirProjectRequest(
            String name,
            String description,
            String subPath,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations,
            String knowledgeNotes,
            List<QuickPromptItem> quickPrompts
    ) {
        this(name, description, subPath, llmConfigId, systemPrompt, citationVisibility, agentMaxIterations,
                knowledgeNotes, quickPrompts, null, null);
    }

    public CreateDirProjectRequest(
            String name,
            String description,
            String subPath,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations
    ) {
        this(name, description, subPath, llmConfigId, systemPrompt, citationVisibility, agentMaxIterations, null, null);
    }
}
