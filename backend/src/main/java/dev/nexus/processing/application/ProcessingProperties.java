/*
 * Tuning knobs of the processing engine (`nexus.processing.*`).
 *
 *   concurrency   : jobs processed at the same time. 1 by default: embedding is CPU-heavy, and the laptop has 4 cores
 *                   shared with everything else.
 *   pollInterval  : how often an idle worker checks for due jobs (the cost of the polling design, ADR-0002).
 *   lease         : how long a claimed job stays owned without a heartbeat before recovery takes it back.
 *   maxAttempts   : total tries per job, including the first.
 *   backoffBase/Max : retry delay = base * 2^(attempt-1), capped at max, with ±20% jitter.
 */
package dev.nexus.processing.application;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "nexus.processing")
public record ProcessingProperties(
        boolean enabled,
        @Min(1) @Max(4) int concurrency,
        @NotNull Duration pollInterval,
        @NotNull Duration lease,
        @Min(1) @Max(10) int maxAttempts,
        @NotNull Duration backoffBase,
        @NotNull Duration backoffMax
) {
}
