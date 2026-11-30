-- V4: durable job queue for document processing (ADR-0002).
--
-- Job state (QUEUED/RUNNING/SUCCEEDED/FAILED) describes the queue mechanics; the document's status
-- (EXTRACTING, CHUNKING, ...) describes progress for the user. Keeping them separate keeps both simple.

CREATE TABLE processing_jobs (
    id            uuid          PRIMARY KEY,
    document_id   uuid          NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    kind          varchar(16)   NOT NULL CHECK (kind IN ('PROCESS', 'REINDEX')),
    state         varchar(16)   NOT NULL CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    attempts      integer       NOT NULL DEFAULT 0,
    max_attempts  integer       NOT NULL CHECK (max_attempts > 0),
    run_after     timestamptz   NOT NULL DEFAULT now(),   -- not claimable before this (retry backoff)
    locked_by     varchar(100),                           -- which worker holds the lease
    locked_until  timestamptz,                            -- lease expiry; renewed while the job makes progress
    last_error    varchar(1000),
    created_at    timestamptz   NOT NULL DEFAULT now(),
    started_at    timestamptz,                            -- first time a worker picked it up
    finished_at   timestamptz,
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CHECK (attempts <= max_attempts)
);

-- At most ONE active job per document: prevents duplicate processing even if two retry requests race.
CREATE UNIQUE INDEX ux_jobs_one_active_per_document ON processing_jobs (document_id) WHERE state IN ('QUEUED', 'RUNNING');
-- The worker's claim query scans only claimable rows; a partial index keeps it tiny regardless of history size.
CREATE INDEX ix_jobs_claimable ON processing_jobs (run_after) WHERE state = 'QUEUED';
-- The recovery sweep looks for RUNNING jobs whose lease expired.
CREATE INDEX ix_jobs_running_lease ON processing_jobs (locked_until) WHERE state = 'RUNNING';
CREATE INDEX ix_jobs_document ON processing_jobs (document_id, created_at DESC);
