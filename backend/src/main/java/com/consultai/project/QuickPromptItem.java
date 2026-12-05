package com.consultai.project;

/**
 * Starter prompt preset configured per project by an administrator.
 */
public record QuickPromptItem(
        String title,
        String prompt
) {
}
