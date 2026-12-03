package com.consultai.project;

/**
 * Outcome recorded for a single Git submodule entry during sync/init/update or overview scan.
 */
public record SubmoduleStatusItem(
        String path,
        String rawUrl,
        String resolvedUrl,
        String status,
        String message
) {
}
