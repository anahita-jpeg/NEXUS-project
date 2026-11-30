/*
 * One unit of background work: "process (or re-index) document X". Rows are inserted by JobScheduler, claimed and
 * updated by the worker via JobQueue (plain SQL, for SKIP LOCKED), and read through JPA for the status API.
 *
 * The entity is mostly read-only in Java. State changes happen in JobQueue's SQL, because each one must be a
 * single atomic UPDATE with a WHERE clause that checks the current state (optimistic, race-free transitions).
 */
package dev.nexus.processing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "processing_jobs")
public class ProcessingJob {

    public enum State { QUEUED, RUNNING, SUCCEEDED, FAILED }

    public enum Kind { PROCESS, REINDEX }

    @Id
    private UUID id;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "run_after", nullable = false)
    private Instant runAfter;

    @Column(name = "locked_by", length = 100)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProcessingJob() {
    }

    public ProcessingJob(UUID id, UUID documentId, Kind kind, int maxAttempts, Instant now) {
        this.id = id;
        this.documentId = documentId;
        this.kind = kind;
        this.state = State.QUEUED;
        this.maxAttempts = maxAttempts;
        this.runAfter = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Wall-clock processing time, if the job has started and finished. */
    public Duration duration() {
        return startedAt != null && finishedAt != null ? Duration.between(startedAt, finishedAt) : null;
    }

    public boolean retryable() {
        return state == State.FAILED;
    }

    public UUID getId() { return id; }
    public UUID getDocumentId() { return documentId; }
    public Kind getKind() { return kind; }
    public State getState() { return state; }
    public int getAttempts() { return attempts; }
    public int getMaxAttempts() { return maxAttempts; }
    public Instant getRunAfter() { return runAfter; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Instant getLockedUntil() { return lockedUntil; }
}
