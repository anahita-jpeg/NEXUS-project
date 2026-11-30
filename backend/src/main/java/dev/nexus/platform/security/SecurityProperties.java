/*
 * Security settings (`nexus.security.*`), validated at start-up.
 *
 * jwtSecret is the HMAC key that signs access tokens. It must be at least 32 bytes (256 bits) for HS256.
 * The application refuses to start with a missing or short key rather than running with a guessable one.
 * The real value lives only in the git-ignored .env (NEXUS_JWT_SECRET).
 */
package dev.nexus.platform.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "nexus.security")
public record SecurityProperties(
        @NotBlank String jwtSecret,
        @NotBlank String jwtIssuer,
        @NotNull Duration accessTokenTtl,
        @NotNull Duration refreshTokenTtl,
        @NotNull Duration refreshReuseGrace,
        boolean refreshCookieSecure,
        int maxLoginFailures,
        @NotNull Duration loginLockout
) {
}
