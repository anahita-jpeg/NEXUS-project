/*
 * Typed application settings bound from the `nexus.*` keys in application.yml
 * (which in turn read environment variables such as NEXUS_APP_VERSION).
 *
 * Part of the `platform` module: cross-cutting infrastructure that every other module may use,
 * but which contains no business rules of its own.
 *
 * Why a record instead of @Value("${...}") everywhere: settings are validated once at startup,
 * are immutable, and all of them can be found in one place. New settings (storage root, AI-service
 * URL, JWT lifetimes...) are added here as the phases that need them are implemented.
 */
package dev.nexus.platform.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "nexus")
public record NexusProperties(
        @NotBlank String appName,
        @NotBlank String appVersion
) {
}
