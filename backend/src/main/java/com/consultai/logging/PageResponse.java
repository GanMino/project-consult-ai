package com.consultai.logging;

import java.util.List;

/**
 * Generic paginated response payload for admin list endpoints.
 */
public record PageResponse<T>(
        List<T> items,
        long total,
        int page,
        int size
) {
}
