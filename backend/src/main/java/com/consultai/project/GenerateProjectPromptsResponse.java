package com.consultai.project;

import java.util.List;

/**
 * Structured AI-generated project prompt drafts returned for admin review before saving.
 */
public record GenerateProjectPromptsResponse(
        String systemPrompt,
        String knowledgeNotes,
        List<QuickPromptItem> quickPrompts,
        String modelName,
        long latencyMs
) {
}
