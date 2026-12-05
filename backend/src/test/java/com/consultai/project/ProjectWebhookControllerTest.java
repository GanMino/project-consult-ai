package com.consultai.project;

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

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ProjectWebhookController.class, AdminProjectController.class})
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
class ProjectWebhookControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private ProjectService projectService;

    @MockitoBean
    private ProjectPromptGeneratorService promptGeneratorService;

    @Test
    void allowsPublicWebhookEndpointWithoutJwtAndRejectsInvalidSignature() throws Exception {
        UUID projectId = UUID.randomUUID();
        byte[] payload = "{\"ref\":\"refs/heads/main\"}".getBytes(StandardCharsets.UTF_8);

        when(projectService.triggerWebhookRefresh(eq(projectId), any(), eq("good-token"), eq(null), eq(null)))
                .thenReturn(Map.of("status", "accepted", "projectId", projectId.toString()));
        when(projectService.triggerWebhookRefresh(eq(projectId), any(), eq("bad-token"), eq(null), eq(null)))
                .thenThrow(AppException.unauthorized("INVALID_WEBHOOK_SIGNATURE", "Webhook 签名或令牌校验失败"));

        mockMvc.perform(post("/api/webhooks/projects/" + projectId + "/refresh")
                        .header("X-Webhook-Token", "good-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("accepted"));

        mockMvc.perform(post("/api/webhooks/projects/" + projectId + "/refresh")
                        .header("X-Webhook-Token", "bad-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SIGNATURE"));
    }

    @Test
    void adminOnlyCanRotateWebhookSecret() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser user = new SysUser(userId, "dev", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        String userToken = jwtService.issueToken(user);

        UUID projectId = UUID.randomUUID();
        mockMvc.perform(post("/api/admin/projects/" + projectId + "/webhook-secret")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden());

        UUID adminId = UUID.randomUUID();
        SysUser admin = new SysUser(adminId, "admin", "hash", "ADMIN", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC));
        when(userRepository.findById(adminId)).thenReturn(Optional.of(admin));
        String adminToken = jwtService.issueToken(admin);

        when(projectService.rotateOrClearWebhookSecret(projectId, false))
                .thenReturn(new WebhookSecretResponse(projectId, true, "secret-hex", "/api/webhooks/projects/" + projectId + "/refresh"));

        mockMvc.perform(post("/api/admin/projects/" + projectId + "/webhook-secret")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasWebhookSecret").value(true))
                .andExpect(jsonPath("$.secret").value("secret-hex"));
    }
}
