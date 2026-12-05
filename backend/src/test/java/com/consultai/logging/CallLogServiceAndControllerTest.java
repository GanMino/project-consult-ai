package com.consultai.logging;

import com.consultai.auth.JwtService;
import com.consultai.auth.SysUser;
import com.consultai.auth.UserRepository;
import com.consultai.common.AppException;
import com.consultai.common.GlobalExceptionHandler;
import com.consultai.config.AppProperties;
import com.consultai.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminCallLogController.class)
@EnableConfigurationProperties(AppProperties.class)
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class
})
@TestPropertySource(properties = {
        "app.jwt-secret=0123456789abcdef0123456789abcdef0123456789abcdef",
        "app.jwt-ttl=1h"
})
class CallLogServiceAndControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private CallLogService callLogService;

    @Test
    void serviceNormalizesFiltersValidatesTimeRangeAndThrows404WhenMissing() {
        CallLogRepository repo = mock(CallLogRepository.class);
        CallLogService service = new CallLogService(repo);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        assertThatThrownBy(() -> service.search(new CallLogFilter(
                null, null, null, null, null, null, now.plusHours(1), now, 0, 20
        ))).isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_TIME_RANGE");

        when(repo.search(any())).thenReturn(new PageResponse<>(List.of(), 0, 0, 100));
        service.search(new CallLogFilter(
                null, null, null, " gpt-4o ", " ask ", " failed ",
                now.minusDays(1), now, -3, 500
        ));

        ArgumentCaptor<CallLogFilter> captor = ArgumentCaptor.forClass(CallLogFilter.class);
        verify(repo).search(captor.capture());
        CallLogFilter normalized = captor.getValue();
        assertThat(normalized.page()).isZero();
        assertThat(normalized.size()).isEqualTo(100);
        assertThat(normalized.modelName()).isEqualTo("gpt-4o");
        assertThat(normalized.callType()).isEqualTo("ASK");
        assertThat(normalized.status()).isEqualTo("FAILED");

        UUID missingId = UUID.randomUUID();
        when(repo.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(missingId))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("CALL_LOG_NOT_FOUND");
    }

    @Test
    void enforcesAdminOnlyAccessAndSupportsCombinedFiltersAndDetailEndpoint() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser normalUser = new SysUser(userId, "dev", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(userId)).thenReturn(Optional.of(normalUser));
        String userToken = jwtService.issueToken(normalUser);

        mockMvc.perform(get("/api/admin/call-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());

        UUID adminId = UUID.randomUUID();
        SysUser admin = new SysUser(adminId, "admin", "hash", "ADMIN", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        String adminToken = jwtService.issueToken(admin);

        UUID logId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        CallLogDto item = new CallLogDto(
                logId, "ASK", adminId, "admin", projectId, "DemoProject", UUID.randomUUID(),
                UUID.randomUUID(), "DeepSeek", "deepseek-chat", "openai",
                null, null, 350L, "FAILED", "Timeout calling upstream", OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(callLogService.search(any())).thenReturn(new PageResponse<>(List.of(item), 1L, 0, 20));
        when(callLogService.getById(logId)).thenReturn(item);

        mockMvc.perform(get("/api/admin/call-logs")
                        .param("projectId", projectId.toString())
                        .param("callType", "ASK")
                        .param("status", "FAILED")
                        .param("modelName", "deepseek")
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-02T23:59:59Z")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(logId.toString()))
                .andExpect(jsonPath("$.items[0].projectName").value("DemoProject"))
                .andExpect(jsonPath("$.items[0].promptTokens").doesNotExist());

        mockMvc.perform(get("/api/admin/call-logs/" + logId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value("Timeout calling upstream"));

        when(callLogService.stats(any())).thenReturn(new CallLogStatsDto(10L, 8L, 1L, 1L, 80.0, 1200L, 450L, 320L));
        mockMvc.perform(get("/api/admin/call-logs/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/call-logs/stats")
                        .param("callType", "ASK")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCalls").value(10))
                .andExpect(jsonPath("$.successRate").value(80.0))
                .andExpect(jsonPath("$.totalPromptTokens").value(1200));
    }
}
