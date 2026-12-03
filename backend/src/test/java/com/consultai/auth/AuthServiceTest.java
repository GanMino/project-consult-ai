package com.consultai.auth;

import com.consultai.common.AppException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    private PasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        JwtService jwtService = new JwtService(
                "0123456789abcdef0123456789abcdef0123456789abcdef",
                Duration.ofHours(1),
                Clock.systemUTC()
        );
        authService = new AuthService(userRepository, passwordEncoder, jwtService);
    }

    @Test
    void returnsIdentical401ForMissingUserAndWrongPassword() {
        UUID userId = UUID.randomUUID();
        SysUser existing = new SysUser(
                userId,
                "alice",
                passwordEncoder.encode("correct-pass"),
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findByUsername("unknown")).thenReturn(Optional.empty());
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(existing));

        AppException missingEx = null;
        try {
            authService.login(new LoginRequest("unknown", "any"));
        } catch (AppException ex) {
            missingEx = ex;
        }

        AppException wrongPassEx = null;
        try {
            authService.login(new LoginRequest("alice", "wrong-pass"));
        } catch (AppException ex) {
            wrongPassEx = ex;
        }

        assertThat(missingEx).isNotNull();
        assertThat(wrongPassEx).isNotNull();
        assertThat(missingEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPassEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(missingEx.getCode()).isEqualTo(wrongPassEx.getCode());
        assertThat(missingEx.getMessage()).isEqualTo(wrongPassEx.getMessage());
    }

    @Test
    void rejectsDisabledAccountLogin() {
        SysUser disabled = new SysUser(
                UUID.randomUUID(),
                "bob",
                passwordEncoder.encode("pass1234"),
                "USER",
                "DISABLED",
                2,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> authService.login(new LoginRequest("bob", "pass1234")))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.UNAUTHORIZED, "USER_DISABLED");
    }

    @Test
    void loginSuccessReturnsTokenAndProfileWithoutHash() {
        SysUser active = new SysUser(
                UUID.randomUUID(),
                "alice",
                passwordEncoder.encode("pass1234"),
                "ADMIN",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(active));

        LoginResponse resp = authService.login(new LoginRequest("alice", "pass1234"));
        assertThat(resp.token()).isNotBlank();
        assertThat(resp.user().username()).isEqualTo("alice");
        assertThat(resp.user().role()).isEqualTo("ADMIN");
    }

    @Test
    void changePasswordRejectsWrongOldPassword() {
        UUID userId = UUID.randomUUID();
        SysUser active = new SysUser(
                userId,
                "alice",
                passwordEncoder.encode("oldpass"),
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> authService.changePassword(userId, new ChangePasswordRequest("wrongold", "newpass123")))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.BAD_REQUEST, "INVALID_OLD_PASSWORD");
    }

    @Test
    void changePasswordUpdatesEncodedHashAndBumpsTokenVersion() {
        UUID userId = UUID.randomUUID();
        SysUser active = new SysUser(
                userId,
                "alice",
                passwordEncoder.encode("oldpass"),
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(active));

        authService.changePassword(userId, new ChangePasswordRequest("oldpass", "newpass123"));

        verify(userRepository).updatePasswordAndBumpTokenVersion(
                eq(userId),
                argThat(hash -> passwordEncoder.matches("newpass123", hash))
        );
    }
}
