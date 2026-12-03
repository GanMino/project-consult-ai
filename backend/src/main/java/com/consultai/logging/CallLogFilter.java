package com.consultai.logging;

import java.time.OffsetDateTime;
import java.util.UUID;

public record CallLogFilter(
        UUID userId,
        UUID projectId,
        UUID configId,
        String modelName,
        String callType,
        String status,
        OffsetDateTime from,
        OffsetDateTime to,
        int page,
        int size
) {
}
