/*
 * Events the document module publishes, so other modules can react without the document module depending on them.
 *
 *  DocumentUploaded: published INSIDE the upload transaction. The processing module listens synchronously and
 *                    inserts the processing job in the same transaction, so a document is never committed without
 *                    its job (no "lost upload").
 *  DocumentsDeleting: published INSIDE the deleting transaction with the ids of every document about to be removed
 *                    (direct delete, or via project/workspace deletion). The knowledge module records durable vector
 *                    cleanup in the same transaction, so a crash right after commit cannot lose it.
 */
package dev.nexus.document.application;

import java.util.List;
import java.util.UUID;

public final class DocumentEvents {

    private DocumentEvents() {
    }

    public record DocumentUploaded(UUID documentId) {
    }

    public record DocumentsDeleting(List<UUID> documentIds) {
    }
}
