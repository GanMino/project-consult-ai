package com.consultai.logging;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Administrator call log audit endpoints protected by {@code ROLE_ADMIN}.
 */
@RestController
@RequestMapping("/api/admin/call-logs")
public class AdminCallLogController {

    private final CallLogService callLogService;

    public AdminCallLogController(CallLogService callLogService) {
        this.callLogService = callLogService;
    }

    @GetMapping
    public PageResponse<CallLogDto> search(
            @RequestParam(value = "userId", required = false) UUID userId,
            @RequestParam(value = "projectId", required = false) UUID projectId,
            @RequestParam(value = "configId", required = false) UUID configId,
            @RequestParam(value = "modelName", required = false) String modelName,
            @RequestParam(value = "callType", required = false) String callType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return callLogService.search(new CallLogFilter(
                userId, projectId, configId, modelName, callType, status, from, to, page, size
        ));
    }

    @GetMapping("/stats")
    public CallLogStatsDto stats(
            @RequestParam(value = "userId", required = false) UUID userId,
            @RequestParam(value = "projectId", required = false) UUID projectId,
            @RequestParam(value = "configId", required = false) UUID configId,
            @RequestParam(value = "modelName", required = false) String modelName,
            @RequestParam(value = "callType", required = false) String callType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to
    ) {
        return callLogService.stats(new CallLogFilter(
                userId, projectId, configId, modelName, callType, status, from, to, 0, 20
        ));
    }

    @GetMapping("/{id}")
    public CallLogDto getById(@PathVariable UUID id) {
        return callLogService.getById(id);
    }
}
