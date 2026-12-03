package com.consultai.llm;

import com.consultai.auth.JwtService;
import com.consultai.auth.SysUser;
import com.consultai.auth.UserRepository;
import com.consultai.common.AppException;
import com.consultai.common.GlobalExceptionHandler;
import com.consultai.config.AppProperties;
import com.consultai.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminLlmConfigController.class)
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
class AdminLlmConfigControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private LlmConfigService llmConfigService;

    @MockitoBean
    private LlmConnectivityService llmConnectivityService;

    @Test
    void regularUserReceives403OnAdminLlmEndpoints() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser normalUser = new SysUser(userId, "dev", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(userId)).thenReturn(Optional.of(normalUser));
        String token = jwtService.issueToken(normalUser);

        mockMvc.perform(get("/api/admin/llm-configs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanListCreateAndTestWithFieldValidationErrors() throws Exception {
        UUID adminId = UUID.randomUUID();
        SysUser admin = new SysUser(adminId, "admin", "hash", "ADMIN", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        String token = jwtService.issueToken(admin);

        UUID cfgId = UUID.randomUUID();
        LlmConfigDto dto = new LlmConfigDto(
                cfgId, "OpenAI", "openai", "https://api.openai.com/v1", "sk-****1234",
                "gpt-4o", 0.2, 2048, true, true, OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(llmConfigService.listAll()).thenReturn(List.of(dto));
        when(llmConfigService.create(any())).thenThrow(
                AppException.validation("模型配置参数校验失败", Map.of("baseUrl", "OpenAI 兼容协议必须填写 Base URL"))
        );
        when(llmConnectivityService.testConnectivity(eq(cfgId), eq(adminId)))
                .thenReturn(new ConnectivityTestResult(true, 42, "连接成功"));

        mockMvc.perform(get("/api/admin/llm-configs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].apiKeyMasked").value("sk-****1234"));

        mockMvc.perform(post("/api/admin/llm-configs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"OpenAI\",\"protocol\":\"openai\",\"apiKey\":\"sk-12345678\",\"modelName\":\"gpt-4o\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fields.baseUrl").exists());

        mockMvc.perform(post("/api/admin/llm-configs/" + cfgId + "/test")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.latencyMs").value(42));
    }
}
