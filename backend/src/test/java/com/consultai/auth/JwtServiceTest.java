package com.consultai.auth;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void rejectsShortSecret() {
        assertThatThrownBy(() -> new JwtService("too-short", Duration.ofHours(1), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void issuesAndParsesClaimsWithTokenVersion() {
        Instant fixed = Instant.parse("2026-12-01T10:00:00Z");
        JwtService jwtService = new JwtService(SECRET, Duration.ofHours(2), Clock.fixed(fixed, ZoneOffset.UTC));
        SysUser user = new SysUser(
                UUID.randomUUID(),
                "alice",
                "hash",
                "ADMIN",
                "ACTIVE",
                3,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        String token = jwtService.issueToken(user);
        JwtService.JwtClaims claims = jwtService.parseToken(token);

        assertThat(claims.userId()).isEqualTo(user.id());
        assertThat(claims.username()).isEqualTo("alice");
        assertThat(claims.role()).isEqualTo("ADMIN");
        assertThat(claims.tokenVersion()).isEqualTo(3);
    }

    @Test
    void rejectsExpiredToken() {
        Instant issuedAt = Instant.parse("2026-12-01T10:00:00Z");
        JwtService issuer = new JwtService(SECRET, Duration.ofMinutes(10), Clock.fixed(issuedAt, ZoneOffset.UTC));
        JwtService verifier = new JwtService(
                SECRET,
                Duration.ofMinutes(10),
                Clock.fixed(issuedAt.plus(Duration.ofMinutes(11)), ZoneOffset.UTC)
        );

        SysUser user = new SysUser(
                UUID.randomUUID(),
                "bob",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        String token = issuer.issueToken(user);
        assertThatThrownBy(() -> verifier.parseToken(token))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void rejectsTamperedSignature() {
        JwtService signerA = new JwtService(SECRET, Duration.ofHours(1), Clock.systemUTC());
        JwtService signerB = new JwtService(
                "abcdef0123456789abcdef0123456789abcdef0123456789",
                Duration.ofHours(1),
                Clock.systemUTC()
        );
        SysUser user = new SysUser(
                UUID.randomUUID(),
                "bob",
                "hash",
                "USER",
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        String token = signerA.issueToken(user);
        assertThatThrownBy(() -> signerB.parseToken(token))
                .isInstanceOf(SignatureException.class);
    }
}
