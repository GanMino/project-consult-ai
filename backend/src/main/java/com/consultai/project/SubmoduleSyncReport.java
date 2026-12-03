package com.consultai.project;

import java.util.List;

/**
 * Aggregated result from processing a repository's {@code .gitmodules} hierarchy.
 */
public record SubmoduleSyncReport(
        List<SubmoduleStatusItem> items,
        List<String> warnings
) {
    public static SubmoduleSyncReport empty() {
        return new SubmoduleSyncReport(List.of(), List.of());
    }

    public String formatWarningsSummary() {
        if (warnings == null || warnings.isEmpty()) {
            return null;
        }
        return "子模块存在告警：" + String.join("；", warnings);
    }
}
