package com.consultai.project;

import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Request payload for AI-assisted generation or refinement of project prompts, knowledge notes, and quick prompts.
 */
public record GenerateProjectPromptsRequest(
        UUID llmConfigId,
        List<String> targets,
        String preset,
        @Size(max = 2000, message = "补充要求不能超过 2000 个字符") String instruction,
        Boolean refineExisting,
        String currentSystemPrompt,
        String currentKnowledgeNotes,
        List<QuickPromptItem> currentQuickPrompts,
        @Size(max = 128, message = "工程名称不能超过 128 个字符") String draftName,
        @Size(max = 2000, message = "工程描述不能超过 2000 个字符") String draftDescription
) {
}
