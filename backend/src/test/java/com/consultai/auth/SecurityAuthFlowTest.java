package com.consultai.auth;

import com.consultai.common.GlobalExceptionHandler;
import com.consultai.config.AppProperties;
import com.consultai.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, AdminUserController.class})
@EnableConfigurationProperties(AppProperties.class)
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class,
        LoginRateLimiter.class,
        AuthService.class
})
@TestPropertySource(properties = {
        "app.jwt-secret=0123456789abcdef0123456789abcdef0123456789abcdef",
        "app.jwt-ttl=1h"
})
class SecurityAuthFlowTest {

    private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private UserService userService;

    @Test
    void rejectsMissingOrTamperedTokenWith401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void rejectsExpiredTokenWith401() throws Exception {
        JwtService pastIssuer = new JwtService(
                TEST_SECRET,
                Duration.ofMinutes(5),
                Clock.fixed(Instant.now().minus(Duration.ofMinutes(10)), ZoneOffset.UTC)
        );
        SysUser user = new SysUser(
                UUID.randomUUID(),
                "alice",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        String expiredToken = pastIssuer.issueToken(user);

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsOldTokenImmediatelyWhenDisabledOrTokenVersionBumped() throws Exception {
        UUID userId = UUID.randomUUID();
        SysUser issuedFor = new SysUser(
                userId,
                "alice",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        String token = jwtService.issueToken(issuedFor);

        SysUser disabledUser = new SysUser(
                userId,
                "alice",
                "hash",
                "USER",
                "DISABLED",
                2,
                issuedFor.createdAt()
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(disabledUser));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());

        SysUser passwordChangedUser = new SysUser(
                userId,
                "alice",
                "newhash",
                "USER",
                "ACTIVE",
                2,
                issuedFor.createdAt()
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(passwordChangedUser));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forbidsUserRoleFromAdminEndpointsAndAllowsAdminRole() throws Exception {
        UUID normalId = UUID.randomUUID();
        SysUser normalUser = new SysUser(
                normalId,
                "dev",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        String userToken = jwtService.issueToken(normalUser);
        when(userRepository.findById(normalId)).thenReturn(Optional.of(normalUser));

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        UUID adminId = UUID.randomUUID();
        SysUser adminUser = new SysUser(
                adminId,
                "root",
                "hash",
                "ADMIN",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        String adminToken = jwtService.issueToken(adminUser);
        when(userRepository.findById(adminId)).thenReturn(Optional.of(adminUser));
        when(userService.listUsers()).thenReturn(List.of(adminUser.toProfile()));

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].username").value("root"));
    }
}
