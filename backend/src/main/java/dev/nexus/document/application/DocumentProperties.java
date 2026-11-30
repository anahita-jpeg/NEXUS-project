/*
 * Upload settings (`nexus.documents.*`): where files are stored and the maximum accepted size.
 * The servlet multipart limit in application.yml is set slightly higher, so oversized uploads reach our own check
 * and get a clear 413 problem response instead of a generic container error.
 */
package dev.nexus.document.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * storageRoot is bound as a String on purpose: Spring's String→Path conversion goes through its resource loader,
 * which rejects relative paths containing "..", such as the default "../storage". Path.of() resolves it normally,
 * against the working directory.
 */
@Validated
@ConfigurationProperties(prefix = "nexus.documents")
public record DocumentProperties(@NotBlank String storageRoot, @NotNull DataSize maxFileSize) {

    public Path storageRootPath() {
        return Path.of(storageRoot);
    }
}
