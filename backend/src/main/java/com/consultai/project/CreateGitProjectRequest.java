package com.consultai.project;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CreateGitProjectRequest(
        @NotBlank(message = "工程名称不能为空") @Size(max = 128, message = "工程名称不能超过 128 个字符") String name,
        String description,
        @NotBlank(message = "Git 地址不能为空") @Size(max = 1024, message = "Git 地址过长") String gitUrl,
        @Size(max = 128, message = "分支名称过长") String gitBranch,
        Boolean initSubmodules,
        String gitUsername,
        String gitToken,
        UUID llmConfigId,
        @Size(max = 8000, message = "工程全局 Prompt 不能超过 8000 个字符") String systemPrompt,
        String citationVisibility,
        @jakarta.validation.constraints.Positive(message = "检索轮数必须为正整数") Integer agentMaxIterations,
        Map<String, String> submoduleBranches,
        @Size(max = 16000, message = "工程补充知识不能超过 16000 个字符") String knowledgeNotes,
        List<QuickPromptItem> quickPrompts,
        String accessScope,
        List<UUID> memberUserIds
) {
    public CreateGitProjectRequest(
            String name,
            String description,
            String gitUrl,
            String gitBranch,
            Boolean initSubmodules,
            String gitUsername,
            String gitToken,
            UUID llmConfigId,
            String systemPrompt,
            String citationVisibility,
            Integer agentMaxIterations,
            Map<String, String> submoduleBranches,
            String knowledgeNotes,
            List<QuickPromptItem> quickPrompts
    ) {
        this(name, description, gitUrl, gitBranch, initSubmodules, gitUsername, gitToken, llmConfigId, systemPrompt,
                citationVisibility, agentMaxIterations, submoduleBranches, knowledgeNotes, quickPrompts, null, null);
    }
}
