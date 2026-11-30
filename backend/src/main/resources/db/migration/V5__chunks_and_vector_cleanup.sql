-- V5: text chunks (the authoritative copy of everything that is searchable) and durable vector cleanup.

CREATE TABLE document_chunks (
    -- Deterministic id = name-based UUID of (document_id, chunk_index). Re-processing therefore produces the
    -- same ids, and the same ids are used as Qdrant point ids, so a re-run overwrites instead of duplicating.
    id            uuid          PRIMARY KEY,
    document_id   uuid          NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    workspace_id  uuid          NOT NULL,   -- denormalized for the authorization re-check of search hits
    project_id    uuid          NOT NULL,
    chunk_index   integer       NOT NULL,
    text          text          NOT NULL,
    page_number   integer,
    section       varchar(200),
    start_offset  integer       NOT NULL,
    end_offset    integer       NOT NULL,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (document_id, chunk_index)
);

-- Vectors live in Qdrant, outside any PostgreSQL transaction. When documents are deleted, their ids are recorded
-- here IN THE SAME transaction; a background janitor then deletes the vectors and removes the row once Qdrant
-- confirms. If Qdrant is down, the rows wait and are retried, so no orphaned vectors are silently forgotten.
-- No FK to documents on purpose: the document row is already gone.
CREATE TABLE pending_vector_deletions (
    document_id   uuid          PRIMARY KEY,
    attempts      integer       NOT NULL DEFAULT 0,
    last_error    varchar(500),
    created_at    timestamptz   NOT NULL DEFAULT now()
);
