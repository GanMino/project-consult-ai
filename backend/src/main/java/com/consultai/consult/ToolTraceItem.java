package com.consultai.consult;

/**
 * Tool execution step summary streamed via SSE and stored in {@code message.tool_trace}.
 */
public record ToolTraceItem(
        int step,
        String tool,
        String argsSummary,
        String status,
        String resultSummary
) {
}
