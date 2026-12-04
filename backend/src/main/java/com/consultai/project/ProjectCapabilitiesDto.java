package com.consultai.project;

public record ProjectCapabilitiesDto(
        boolean hostDirEnabled,
        int maxUploadSizeMb,
        int defaultAgentMaxIterations
) {
}
