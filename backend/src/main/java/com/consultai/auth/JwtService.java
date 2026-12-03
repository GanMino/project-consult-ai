package com.consultai.auth;

import com.consultai.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and parses HMAC-SHA256 JWT tokens carrying user identity, role, and token version.
 */
@Service
public class JwtService {

    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey signingKey;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public JwtService(AppProperties properties) {
        this(properties.getJwtSecret(), properties.getJwtTtl(), Clock.systemUTC());
    }

    JwtService(String jwtSecret, Duration ttl, Clock clock) {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET must be configured and at least 32 bytes long");
        }
        this.signingKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        this.ttl = ttl != null ? ttl : Duration.ofHours(24);
        this.clock = clock;
    }

    public String issueToken(SysUser user) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);
        return Jwts.builder()
                .subject(user.id().toString())
                .claim("username", user.username())
                .claim("role", user.role())
                .claim("tv", user.tokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    public JwtClaims parseToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token)
                .getPayload();

        UUID userId = UUID.fromString(claims.getSubject());
        String username = claims.get("username", String.class);
        String role = claims.get("role", String.class);
        Number tv = claims.get("tv", Number.class);
        if (username == null || role == null || tv == null) {
            throw new IllegalArgumentException("Missing required JWT claims");
        }
        return new JwtClaims(userId, username, role, tv.intValue());
    }

    public record JwtClaims(UUID userId, String username, String role, int tokenVersion) {
    }
}
