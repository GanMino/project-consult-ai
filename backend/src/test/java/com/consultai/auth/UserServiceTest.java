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
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    private PasswordEncoder passwordEncoder;
    private UserService userService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        userService = new UserService(userRepository, passwordEncoder);
    }

    @Test
    void rejectsDuplicateUsernameWith409() {
        SysUser existing = new SysUser(
                UUID.randomUUID(),
                "dev1",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findByUsername("dev1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> userService.createUser(new CreateUserRequest("dev1", "pass123", "USER")))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.CONFLICT, "USERNAME_EXISTS");
    }

    @Test
    void preventsAdminDisablingSelf() {
        UUID adminId = UUID.randomUUID();
        SysUser self = new SysUser(
                adminId,
                "admin",
                "hash",
                "ADMIN",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findById(adminId)).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> userService.updateStatus(adminId, "DISABLED", adminId))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.BAD_REQUEST, "CANNOT_DISABLE_SELF");
    }

    @Test
    void preventsDisablingLastActiveAdmin() {
        UUID operatorId = UUID.randomUUID();
        UUID targetAdminId = UUID.randomUUID();
        SysUser targetAdmin = new SysUser(
                targetAdminId,
                "admin2",
                "hash",
                "ADMIN",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findById(targetAdminId)).thenReturn(Optional.of(targetAdmin));
        when(userRepository.countActiveAdmins()).thenReturn(1L);

        assertThatThrownBy(() -> userService.updateStatus(targetAdminId, "DISABLED", operatorId))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.BAD_REQUEST, "LAST_ADMIN_PROTECTED");
    }

    @Test
    void disablingUserBumpsTokenVersion() {
        UUID operatorId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        SysUser activeUser = new SysUser(
                userId,
                "dev1",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        SysUser disabledUser = new SysUser(
                userId,
                "dev1",
                "hash",
                "USER",
                "DISABLED",
                2,
                activeUser.createdAt()
        );
        when(userRepository.findById(userId))
                .thenReturn(Optional.of(activeUser))
                .thenReturn(Optional.of(disabledUser));

        UserProfile updated = userService.updateStatus(userId, "DISABLED", operatorId);

        assertThat(updated.status()).isEqualTo("DISABLED");
        verify(userRepository).updateStatus(userId, "DISABLED", true);
    }

    @Test
    void resetPasswordEncodesNewPasswordAndBumpsTokenVersion() {
        UUID userId = UUID.randomUUID();
        SysUser user = new SysUser(
                userId,
                "dev1",
                "oldhash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        userService.resetPassword(userId, "newPass999");

        verify(userRepository).updatePasswordAndBumpTokenVersion(
                eq(userId),
                argThat(hash -> passwordEncoder.matches("newPass999", hash))
        );
    }

    @Test
    void updatesAndValidatesDailyAskQuota() {
        UUID userId = UUID.randomUUID();
        SysUser user = new SysUser(
                userId, "dev1", "hash", "USER", "ACTIVE", 1, OffsetDateTime.now(ZoneOffset.UTC)
        );
        SysUser withLimit = new SysUser(
                userId, "dev1", "hash", "USER", "ACTIVE", 1, user.createdAt(), 25
        );
        when(userRepository.findById(userId))
                .thenReturn(Optional.of(user))
                .thenReturn(Optional.of(withLimit))
                .thenReturn(Optional.of(withLimit))
                .thenReturn(Optional.of(user));

        UserProfile updated = userService.updateQuota(userId, 25);
        assertThat(updated.dailyAskLimit()).isEqualTo(25);
        verify(userRepository).updateDailyAskLimit(userId, 25);

        UserProfile cleared = userService.updateQuota(userId, null);
        assertThat(cleared.dailyAskLimit()).isNull();
        verify(userRepository).updateDailyAskLimit(userId, null);

        assertThatThrownBy(() -> userService.updateQuota(userId, 0))
                .isInstanceOf(AppException.class)
                .extracting("code")
                .isEqualTo("INVALID_DAILY_LIMIT");
    }
}
