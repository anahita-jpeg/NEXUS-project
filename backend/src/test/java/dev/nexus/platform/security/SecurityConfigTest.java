/*
 * Unit test (no Spring context): the app must refuse to start with a placeholder or too-short JWT secret.
 * These checks guard against shipping with the .env.example value, which is public on GitHub.
 */
package dev.nexus.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class SecurityConfigTest {

    private static SecurityProperties props(String secret) {
        return new SecurityProperties(secret, "nexus", Duration.ofMinutes(15), Duration.ofDays(14), Duration.ofSeconds(30),
                true, 5, Duration.ofMinutes(5));
    }

    @Test
    void rejectsThePlaceholderFromEnvExample() {
        assertThatThrownBy(() -> new SecurityConfig().jwtSigningKey(props("change-me-base64-of-32-or-more-random-bytes")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("placeholder");
    }

    @Test
    void rejectsKeysShorterThan256Bits() {
        assertThatThrownBy(() -> new SecurityConfig().jwtSigningKey(props("c2hvcnQ=")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 bytes");
    }

    @Test
    void acceptsA48ByteBase64Key() {
        String key = java.util.Base64.getEncoder().encodeToString(new byte[48]);
        assertThat(new SecurityConfig().jwtSigningKey(props(key)).getEncoded()).hasSize(48);
    }
}
