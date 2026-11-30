/*
 * Provides the application's Clock. Code that needs "now" asks for an injected Clock rather than calling
 * Instant.now() directly, so tests can substitute a fixed or advancing clock to check expiry, backoff and lockouts.
 */
package dev.nexus.platform.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
