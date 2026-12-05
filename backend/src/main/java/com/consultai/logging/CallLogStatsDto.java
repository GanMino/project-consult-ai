package com.consultai.logging;

/**
 * Aggregated call log metrics matching an admin filter query.
 */
public record CallLogStatsDto(
        long totalCalls,
        long successCalls,
        long truncatedCalls,
        long failedCalls,
        double successRate,
        long totalPromptTokens,
        long totalCompletionTokens,
        long avgLatencyMs
) {
}
