/*
 * Per-user rate limits for expensive endpoints (semantic search, question answering), so one account cannot
 * monopolise the CPU-bound embedding model or, with Claude enabled, run up API costs.
 *
 * Algorithm: sliding window log. Each (user, action) key keeps the timestamps of its recent calls; a call is allowed
 * if fewer than `limit` happened in the last `window`. That is exact (no burst at window boundaries, unlike fixed
 * windows), and cheap at these limits (tens of timestamps per active user).
 *
 * Exceeding the limit → 429 Too Many Requests with Retry-After (seconds until the oldest call leaves the window).
 * Like LoginThrottle, the state is in memory and per process; several backend instances would need a shared store
 * (ADR-0010).
 */
package dev.nexus.platform.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class RateLimiter {

    public enum Action { SEARCH, ASK }

    private final Map<String, Deque<Instant>> calls = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Map<Action, Integer> limits;
    private final Duration window = Duration.ofMinutes(1);

    public RateLimiter(Clock clock,
            @Value("${nexus.ratelimit.search-per-minute:60}") int searchPerMinute,
            @Value("${nexus.ratelimit.ask-per-minute:20}") int askPerMinute) {
        this.clock = clock;
        this.limits = Map.of(Action.SEARCH, searchPerMinute, Action.ASK, askPerMinute);
    }

    /** Records the call or throws 429. */
    public void check(UUID userId, Action action) {
        Instant now = clock.instant();
        Instant windowStart = now.minus(window);
        int limit = limits.get(action);
        Deque<Instant> log = calls.computeIfAbsent(userId + ":" + action, k -> new ArrayDeque<>());
        synchronized (log) {   // one user's calls are serialized here; different users never contend
            while (!log.isEmpty() && !log.peekFirst().isAfter(windowStart)) {
                log.pollFirst();
            }
            if (log.size() >= limit) {
                long retryAfter = Math.max(1, Duration.between(windowStart, log.peekFirst()).toSeconds() + 1);
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests",
                        "Too many requests. Please wait a moment and try again.").with("retryAfterSeconds", retryAfter);
            }
            log.addLast(now);
        }
    }
}
