package com.consultai.logging;

import com.consultai.common.AppException;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.UUID;

/**
 * Normalizes call log filter parameters and serves paginated audit logs to administrators.
 */
@Service
public class CallLogService {

    private final CallLogRepository repository;

    public CallLogService(CallLogRepository repository) {
        this.repository = repository;
    }

    public PageResponse<CallLogDto> search(CallLogFilter raw) {
        return repository.search(normalizeFilter(raw));
    }

    public CallLogStatsDto stats(CallLogFilter raw) {
        return repository.stats(normalizeFilter(raw));
    }

    private CallLogFilter normalizeFilter(CallLogFilter raw) {
        if (raw.from() != null && raw.to() != null && raw.from().isAfter(raw.to())) {
            throw AppException.badRequest("INVALID_TIME_RANGE", "开始时间不能晚于结束时间");
        }
        int page = Math.max(0, raw.page());
        int size = Math.min(100, Math.max(1, raw.size()));
        String normalizedCallType = normalizeEnum(raw.callType());
        String normalizedStatus = normalizeEnum(raw.status());
        String normalizedModel = raw.modelName() != null && !raw.modelName().isBlank()
                ? raw.modelName().trim()
                : null;

        return new CallLogFilter(
                raw.userId(),
                raw.projectId(),
                raw.configId(),
                normalizedModel,
                normalizedCallType,
                normalizedStatus,
                raw.from(),
                raw.to(),
                page,
                size
        );
    }

    public CallLogDto getById(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> AppException.notFound("CALL_LOG_NOT_FOUND", "调用日志不存在"));
    }

    private String normalizeEnum(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
