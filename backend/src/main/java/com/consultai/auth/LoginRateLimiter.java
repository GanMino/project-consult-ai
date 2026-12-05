package com.consultai.auth;

import com.consultai.common.AppException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory sliding-window login brute-force rate limiter keyed by normalized username + client IP.
 */
@Component
public class LoginRateLimiter {

    private static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final Duration DEFAULT_WINDOW = Duration.ofMinutes(15);
    private static final int PRUNE_THRESHOLD = 2000;

    private final int maxAttempts;
    private final Duration window;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public LoginRateLimiter() {
        this(DEFAULT_MAX_ATTEMPTS, DEFAULT_WINDOW, Clock.systemUTC());
    }

    LoginRateLimiter(int maxAttempts, Duration window, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.clock = clock;
    }

    public void checkAllowed(String username, String clientIp) {
        String key = buildKey(username, clientIp);
        Deque<Instant> queue = attempts.get(key);
        if (queue == null) {
            return;
        }
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        synchronized (queue) {
            pruneExpired(queue, cutoff);
            if (queue.size() >= maxAttempts) {
                Instant oldest = queue.peekFirst();
                long remainingSeconds = oldest != null
                        ? Math.max(1L, Duration.between(now, oldest.plus(window)).getSeconds())
                        : window.toSeconds();
                long waitMinutes = Math.max(1L, (remainingSeconds + 59L) / 60L);
                throw new AppException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "TOO_MANY_LOGIN_ATTEMPTS",
                        "登录失败次数过多，请在 " + waitMinutes + " 分钟后重试"
                );
            }
            if (queue.isEmpty()) {
                attempts.remove(key, queue);
            }
        }
    }

    public void recordFailure(String username, String clientIp) {
        if (attempts.size() > PRUNE_THRESHOLD) {
            evictAllExpired(clock.instant().minus(window));
        }
        String key = buildKey(username, clientIp);
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        Deque<Instant> queue = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (queue) {
            pruneExpired(queue, cutoff);
            queue.addLast(now);
        }
    }

    public void recordSuccess(String username, String clientIp) {
        attempts.remove(buildKey(username, clientIp));
    }

    private void evictAllExpired(Instant cutoff) {
        attempts.entrySet().removeIf(entry -> {
            Deque<Instant> q = entry.getValue();
            synchronized (q) {
                pruneExpired(q, cutoff);
                return q.isEmpty();
            }
        });
    }

    private static void pruneExpired(Deque<Instant> queue, Instant cutoff) {
        while (!queue.isEmpty() && !queue.peekFirst().isAfter(cutoff)) {
            queue.pollFirst();
        }
    }

    private static String buildKey(String username, String clientIp) {
        String normUser = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String normIp = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        return normUser + "|" + normIp;
    }
}
