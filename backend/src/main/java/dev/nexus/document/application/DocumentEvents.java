/*
 * Events the document module publishes, so other modules can react without the document module depending on them.
 *
 *  DocumentUploaded: published INSIDE the upload transaction. The processing module listens synchronously and
 *                    inserts the processing job in the same transaction, so a document is never committed without
 *                    its job (no "lost upload").
 *  DocumentsPurged:  published AFTER COMMIT once documents are gone. The knowledge module removes their vectors.
 */
package dev.nexus.document.application;

import java.util.List;
import java.util.UUID;

public final class DocumentEvents {

    private DocumentEvents() {
    }

    public record DocumentUploaded(UUID documentId) {
    }

    public record DocumentsPurged(List<UUID> documentIds) {
    }
}
