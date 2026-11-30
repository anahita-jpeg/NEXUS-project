/*
 * Unit test of the sliding-window rate limiter with a controllable clock: the limit is per user and per action,
 * calls leave the window after a minute, and the 429 carries a sensible Retry-After.
 */
package dev.nexus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    /** A clock the test can move forward. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-30T10:00:00Z");

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void limitsPerUserAndPerActionWithASlidingWindow() {
        MutableClock clock = new MutableClock();
        RateLimiter limiter = new RateLimiter(clock, 3, 2);
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        for (int i = 0; i < 2; i++) {
            limiter.check(alice, RateLimiter.Action.ASK);
            clock.now = clock.now.plusSeconds(10);
        }
        assertThatThrownBy(() -> limiter.check(alice, RateLimiter.Action.ASK))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(429);
                    // first call was at t=0, now is t=20 s: it leaves the 60 s window in ~40 s
                    assertThat((Long) e.properties().get("retryAfterSeconds")).isBetween(40L, 41L);
                });
        // other user and other action are unaffected
        assertThatCode(() -> limiter.check(bob, RateLimiter.Action.ASK)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.check(alice, RateLimiter.Action.SEARCH)).doesNotThrowAnyException();

        clock.now = clock.now.plus(Duration.ofSeconds(41));   // the first call has left the window
        assertThatCode(() -> limiter.check(alice, RateLimiter.Action.ASK)).doesNotThrowAnyException();
    }
}
