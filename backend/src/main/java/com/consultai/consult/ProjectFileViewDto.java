package com.consultai.consult;

/**
 * Response DTO for read-only code file preview in the frontend citation drawer.
 */
public record ProjectFileViewDto(
        String path,
        int startLine,
        int endLine,
        int totalLines,
        boolean truncated,
        boolean binary,
        String content
) {
}
