package com.consultai.auth;

import com.consultai.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminInitializerTest {

    @Mock
    private UserRepository userRepository;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Test
    void createsInitialAdminWhenAbsent() {
        AppProperties props = new AppProperties();
        props.setAdminUsername("admin");
        props.setAdminPassword("InitSecret123!");
        when(userRepository.findByUsername("admin")).thenReturn(Optional.empty());

        AdminInitializer initializer = new AdminInitializer(userRepository, passwordEncoder, props);
        boolean created = initializer.initializeIfNeeded();

        assertThat(created).isTrue();
        verify(userRepository).insert(argThat(u ->
                u.username().equals("admin")
                        && u.role().equals("ADMIN")
                        && u.status().equals("ACTIVE")
                        && u.tokenVersion() == 1
                        && passwordEncoder.matches("InitSecret123!", u.passwordHash())
        ));
    }

    @Test
    void neverOverwritesExistingAdminPasswordOnRestart() {
        AppProperties props = new AppProperties();
        props.setAdminUsername("admin");
        props.setAdminPassword("InitSecret123!");
        SysUser existing = new SysUser(
                UUID.randomUUID(),
                "admin",
                passwordEncoder.encode("UserChangedPass!"),
                "ADMIN",
                "ACTIVE",
                2,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(existing));

        AdminInitializer initializer = new AdminInitializer(userRepository, passwordEncoder, props);
        boolean created = initializer.initializeIfNeeded();

        assertThat(created).isFalse();
        verify(userRepository, never()).insert(any());
        verify(userRepository, never()).updatePasswordAndBumpTokenVersion(any(), any());
    }
}
