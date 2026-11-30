/*
 * Exponential backoff with jitter for retries: delay = base * 2^(attempt-1), capped, then randomized by ±20%.
 *
 * Exponential: a struggling dependency gets progressively more breathing room.
 * Jitter: if many jobs failed together (e.g. the AI service restarted), they do not all retry at the same instant
 *         and knock it over again (the "thundering herd" problem).
 */
package dev.nexus.processing.application;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

final class Backoff {

    private Backoff() {
    }

    static Duration delay(int attempt, Duration base, Duration max) {
        long exp = base.toMillis() * (1L << Math.min(Math.max(attempt - 1, 0), 20));
        long capped = Math.min(exp, max.toMillis());
        double jitter = 0.8 + ThreadLocalRandom.current().nextDouble() * 0.4;
        return Duration.ofMillis((long) (capped * jitter));
    }
}
