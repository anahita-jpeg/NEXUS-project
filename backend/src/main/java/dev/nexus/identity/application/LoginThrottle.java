/*
 * Brute-force protection for login: after N failed attempts for the same email, further attempts are refused
 * for a lockout period. Successful login clears the counter.
 *
 * Trade-off: the state is in memory in this single backend instance. A restart forgets it, and several backend
 * replicas would each count separately. That is acceptable for a single-instance deployment. A shared store such
 * as Redis is the standard fix if Nexus ever runs several instances (evaluated in docs/adr/0010).
 *
 * Keying by email (rather than IP) protects a targeted account even when the attacker rotates IPs. The cost is
 * that an attacker can temporarily lock a victim out, which is why the lockout is short.
 */
package dev.nexus.identity.application;

import dev.nexus.platform.security.SecurityProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class LoginThrottle {

    private record Attempts(int failures, Instant lockedUntil) {
    }

    private final ConcurrentHashMap<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final SecurityProperties props;
    private final Clock clock;

    public LoginThrottle(SecurityProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
    }

    public boolean isLocked(String email) {
        Attempts a = attempts.get(key(email));
        return a != null && a.lockedUntil() != null && a.lockedUntil().isAfter(clock.instant());
    }

    public void recordFailure(String email) {
        Instant now = clock.instant();
        // compute() is atomic per key, so concurrent failures are counted correctly.
        attempts.compute(key(email), (k, a) -> {
            int failures = (a == null || (a.lockedUntil() != null && !a.lockedUntil().isAfter(now))) ? 1 : a.failures() + 1;
            Instant lockedUntil = failures >= props.maxLoginFailures() ? now.plus(props.loginLockout()) : null;
            return new Attempts(failures, lockedUntil);
        });
    }

    public void recordSuccess(String email) {
        attempts.remove(key(email));
    }

    private static String key(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
