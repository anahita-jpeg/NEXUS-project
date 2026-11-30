/*
 * Short, separate transactions that move a document through its status lifecycle while a job runs.
 *
 * Each method commits immediately. The user can therefore watch "EXTRACTING → CHUNKING → ..." live, and a crash
 * leaves the last real progress visible. A single long transaction would hide all progress until the very end,
 * and would hold a database connection for the whole (minutes-long) job.
 *
 * Returns false when the document no longer exists (deleted by the user mid-processing).
 */
package dev.nexus.processing.application;

import dev.nexus.document.domain.Document;
import dev.nexus.document.domain.DocumentStatus;
import dev.nexus.document.persistence.DocumentRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DocumentProgress {

    private final DocumentRepository documents;

    public DocumentProgress(DocumentRepository documents) {
        this.documents = documents;
    }

    @Transactional
    public boolean moveTo(UUID documentId, DocumentStatus next) {
        return documents.findById(documentId).map(doc -> {
            if (doc.getStatus() != next) {
                doc.transitionTo(next);
            }
            return true;
        }).orElse(false);
    }

    @Transactional
    public void fail(UUID documentId, String reason) {
        documents.findById(documentId).ifPresent(doc -> {
            if (doc.getStatus() != DocumentStatus.FAILED) {
                doc.markFailed(reason);
            }
        });
    }

    @Transactional
    public void requeue(UUID documentId) {
        documents.findById(documentId).filter(d -> d.getStatus() != DocumentStatus.QUEUED)
                .ifPresent(doc -> doc.transitionTo(DocumentStatus.QUEUED));
    }

    @Transactional(readOnly = true)
    public boolean exists(UUID documentId) {
        return documents.existsById(documentId);
    }

    @Transactional(readOnly = true)
    public Document load(UUID documentId) {
        return documents.findById(documentId).orElse(null);
    }
}
