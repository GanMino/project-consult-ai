package com.consultai.auth;

import com.consultai.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Seeds the initial ADMIN user on first startup without overwriting existing accounts.
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties properties;

    public AdminInitializer(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AppProperties properties
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        initializeIfNeeded();
    }

    public boolean initializeIfNeeded() {
        String username = properties.getAdminUsername();
        String password = properties.getAdminPassword();
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            log.warn("ADMIN_USERNAME or ADMIN_PASSWORD not configured; skipping initial admin creation");
            return false;
        }
        String normalized = username.trim();
        if (userRepository.findByUsername(normalized).isPresent()) {
            return false;
        }
        SysUser admin = new SysUser(
                UUID.randomUUID(),
                normalized,
                passwordEncoder.encode(password),
                "ADMIN",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        userRepository.insert(admin);
        log.info("Initialized default ADMIN account '{}'", normalized);
        return true;
    }
}
