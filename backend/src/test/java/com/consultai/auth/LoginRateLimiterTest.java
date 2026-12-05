package com.consultai.auth;

import com.consultai.common.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginRateLimiterTest {

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(t -> t.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    @Test
    void blocksAfterFiveFailuresWithinWindowAndResetsOnSuccessOrExpiry() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-05T10:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(5, Duration.ofMinutes(15), clock);

        for (int i = 0; i < 5; i++) {
            limiter.checkAllowed("Alice", "10.0.0.1");
            limiter.recordFailure("alice", "10.0.0.1");
        }

        assertThatThrownBy(() -> limiter.checkAllowed("alice", "10.0.0.1"))
                .isInstanceOf(AppException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_LOGIN_ATTEMPTS");

        // Different IP or user is unaffected
        assertThatCode(() -> limiter.checkAllowed("alice", "10.0.0.2")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAllowed("bob", "10.0.0.1")).doesNotThrowAnyException();

        // Advancing past window unblocks
        clock.advance(Duration.ofMinutes(16));
        assertThatCode(() -> limiter.checkAllowed("alice", "10.0.0.1")).doesNotThrowAnyException();

        // Recording success clears recent failures
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("alice", "10.0.0.1");
        }
        limiter.recordSuccess("alice", "10.0.0.1");
        limiter.recordFailure("alice", "10.0.0.1");
        assertThatCode(() -> limiter.checkAllowed("alice", "10.0.0.1")).doesNotThrowAnyException();
    }
}
