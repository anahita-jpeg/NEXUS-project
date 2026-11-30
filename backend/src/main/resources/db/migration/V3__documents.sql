-- V3: uploaded documents (metadata only; the bytes live in file storage under storage_key).

CREATE TABLE documents (
    id                uuid          PRIMARY KEY,
    -- Denormalized from projects: authorization filters and vector payloads need it on every query, and a document
    -- never moves between workspaces. ON DELETE CASCADE from both parents keeps it consistent.
    workspace_id      uuid          NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id        uuid          NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    uploaded_by       uuid          REFERENCES users (id) ON DELETE SET NULL,
    original_filename varchar(255)  NOT NULL,   -- sanitized display name, never used as a path
    storage_key       varchar(200)  NOT NULL UNIQUE,
    file_type         varchar(8)    NOT NULL CHECK (file_type IN ('PDF', 'DOCX', 'TXT', 'MD')),
    content_type      varchar(100)  NOT NULL,   -- derived from detected file_type, not from the browser
    size_bytes        bigint        NOT NULL CHECK (size_bytes > 0),
    sha256            varchar(64)   NOT NULL,
    status            varchar(16)   NOT NULL,
    page_count        integer,
    chunk_count       integer       NOT NULL DEFAULT 0,
    error_message     varchar(500),
    created_at        timestamptz   NOT NULL DEFAULT now(),
    updated_at        timestamptz   NOT NULL DEFAULT now()
);
-- Duplicate detection: the same bytes cannot be uploaded twice into one project.
CREATE UNIQUE INDEX ux_documents_project_sha ON documents (project_id, sha256);
CREATE INDEX ix_documents_project_created ON documents (project_id, created_at DESC);
CREATE INDEX ix_documents_workspace ON documents (workspace_id);
