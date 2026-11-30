/*
 * Upload settings (`nexus.documents.*`): where files are stored and the maximum accepted size.
 * The servlet multipart limit in application.yml is set slightly higher, so oversized uploads reach our own check
 * and get a clear 413 problem response instead of a generic container error.
 */
package dev.nexus.document.application;

import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "nexus.documents")
public record DocumentProperties(@NotNull Path storageRoot, @NotNull DataSize maxFileSize) {
}
