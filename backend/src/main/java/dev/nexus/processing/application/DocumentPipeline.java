/*
 * The work done for one document, as seen by the processing engine. The engine (ProcessingWorker) handles queueing,
 * leases, retries and final state; the pipeline (AiDocumentPipeline in the knowledge module) does the actual stages.
 * Separating them lets the engine's crash/retry behaviour be tested with a scripted pipeline, and the stages be
 * tested without the queue.
 *
 * Contract:
 *  - Call reporter.enter(stage) before each stage. That persists the status the user sees, renews the job lease, and
 *    throws if the document was deleted or the lease was lost, which stops the pipeline promptly.
 *  - The pipeline must be IDEMPOTENT. A retry, or a crash-recovery re-run, may execute it again from the start, so
 *    every stage overwrites its previous output (delete-then-insert chunks, deterministic vector ids).
 *  - Throw ProcessingFailure.permanent(...) for hopeless inputs; anything else is retried.
 */
package dev.nexus.processing.application;

import dev.nexus.document.domain.DocumentStatus;
import java.util.UUID;

public interface DocumentPipeline {

    void run(UUID documentId, StageReporter reporter);

    @FunctionalInterface
    interface StageReporter {
        void enter(DocumentStatus stage);
    }
}
