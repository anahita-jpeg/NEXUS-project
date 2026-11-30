/*
 * Lifecycle of a document, as shown to the user:
 *
 *   UPLOADED → QUEUED → PROCESSING → EXTRACTING → CHUNKING → EMBEDDING → INDEXING → COMPLETED
 *                 ↑          └──────────────── any step fails ───────────────┘
 *                 │                                   ↓
 *                 └─────── retry (automatic or user) ── FAILED
 *
 * canTransitionTo() encodes these arrows. The processing engine calls it before every change, so an illegal jump
 * (e.g. COMPLETED → EXTRACTING) is a programming error that fails loudly instead of silently corrupting state.
 */
package dev.nexus.document.domain;

import java.util.EnumSet;
import java.util.Set;

public enum DocumentStatus {
    UPLOADED, QUEUED, PROCESSING, EXTRACTING, CHUNKING, EMBEDDING, INDEXING, COMPLETED, FAILED;

    /** States in which a worker is actively processing the document. */
    public static final Set<DocumentStatus> ACTIVE = EnumSet.of(PROCESSING, EXTRACTING, CHUNKING, EMBEDDING, INDEXING);

    public boolean canTransitionTo(DocumentStatus next) {
        return switch (this) {
            case UPLOADED -> next == QUEUED;
            // QUEUED -> FAILED: a job that exhausted its attempts in a crash before reaching PROCESSING.
            case QUEUED -> next == PROCESSING || next == FAILED;
            case PROCESSING -> next == EXTRACTING || next == FAILED || next == QUEUED;
            case EXTRACTING -> next == CHUNKING || next == FAILED || next == QUEUED;
            case CHUNKING -> next == EMBEDDING || next == FAILED || next == QUEUED;
            case EMBEDDING -> next == INDEXING || next == FAILED || next == QUEUED;
            case INDEXING -> next == COMPLETED || next == FAILED || next == QUEUED;
            // Re-indexing (e.g. after an embedding-model change) re-queues completed documents.
            case COMPLETED -> next == QUEUED;
            case FAILED -> next == QUEUED;
        };
    }
}
