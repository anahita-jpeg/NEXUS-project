/*
 * Connection and tuning settings for the internal AI service (`nexus.ai.*`).
 *
 *   searchMinScore : hits below this cosine similarity are not shown in search results
 *   ragMinScore    : passages below this are not given to the answer model. It is stricter than search, because a
 *                    weak passage in the prompt invites the model to stretch it into an answer.
 * Both are calibrated by ai-service/scripts/calibrate_thresholds.py: with bge-small, relevant passages scored
 * 0.577-0.875 and unrelated ones had p90 0.488 (max 0.663 for topically close pairs), so 0.52 / 0.55 were chosen.
 */
package dev.nexus.knowledge.application;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "nexus.ai")
public record AiServiceProperties(
        @NotNull URI url,
        @NotBlank String serviceToken,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @Min(200) @Max(4000) int chunkSize,
        @Min(0) @Max(1000) int chunkOverlap,
        @Min(1) @Max(256) int embedBatchSize,
        double searchMinScore,
        double ragMinScore,
        @Min(1) @Max(20) int ragTopK
) {
}
