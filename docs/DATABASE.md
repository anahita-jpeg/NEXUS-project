# Database design

> Status: **as built**, migrations V1–V7 (`backend/src/main/resources/db/migration`). Each migration explains its
> own choices in SQL comments; this page is the overview.

## Principles
* PostgreSQL is the source of truth; Qdrant only stores vectors and filter ids, and can be rebuilt by re-indexing.
* Schema is managed only by Flyway. Hibernate runs with `ddl-auto=validate`. An applied migration is never edited.
* Primary keys are UUIDs generated in the application: they exist before insert and cannot be guessed.
* Every table has `created_at timestamptz`; mutable tables also have `updated_at`. Times are stored in UTC.
* Runtime role `nexus_app` is not a superuser, cannot create databases or roles, and owns only schema `nexus`
  (`scripts/setup-database.ps1`, or `infra/postgres-init/01-nexus.sh` for the container).
* Integration tests run against an embedded PostgreSQL 18.7 with the same migrations (ADR-0007).

## ER diagram

```mermaid
erDiagram
    users ||--o{ refresh_tokens : has
    users ||--o{ workspace_members : "belongs via"
    workspaces ||--o{ workspace_members : has
    workspaces ||--o{ projects : contains
    projects ||--o{ documents : contains
    documents ||--o{ document_chunks : "split into"
    documents ||--o{ processing_jobs : "processed by"
    workspaces ||--o{ conversations : scopes
    users ||--o{ conversations : owns
    conversations ||--o{ messages : contains
    messages ||--o{ citations : cites
```

`pending_vector_deletions` stands alone on purpose (its document is already gone). `citations.chunk_id` has no
foreign key on purpose (see below).

## Tables

| Table | Migration | Key columns | Constraints / indexes | On delete |
|---|---|---|---|---|
| `users` | V1 | email, password_hash (BCrypt), display_name | `UNIQUE(lower(email))` | cascades to tokens, memberships, conversations |
| `refresh_tokens` | V1, V7 | user_id, token_hash (SHA-256 only), expires_at, revoked_at, revoked_reason | `UNIQUE(token_hash)`, index (user_id); reason ∈ ROTATED/LOGOUT/REVOKED_ALL | cascade with user |
| `workspaces` | V2 | name, description, created_by | - | cascades to members, projects, documents, conversations |
| `workspace_members` | V2 | workspace_id, user_id, role (OWNER/EDITOR/VIEWER) | PK (workspace_id, user_id); index (user_id) for "my workspaces" | cascade |
| `projects` | V2 | workspace_id, name, description | `UNIQUE(workspace_id, lower(name))`; index (workspace_id, created_at desc) | cascades to documents |
| `documents` | V3 | workspace_id\*, project_id, uploaded_by, original_filename, storage_key, file_type, content_type, size_bytes, sha256, status, page_count, chunk_count, error_message | `UNIQUE(project_id, sha256)` (duplicates), `UNIQUE(storage_key)`; file_type ∈ PDF/DOCX/TXT/MD; size > 0 | cascades to chunks and jobs; vectors via `pending_vector_deletions` |
| `processing_jobs` | V4 | document_id, kind (PROCESS/REINDEX), state (QUEUED/RUNNING/SUCCEEDED/FAILED), attempts, max_attempts, run_after, locked_by, locked_until, last_error | **one active job per document** (partial unique index); partial index on run_after `WHERE state='QUEUED'` for the claim; partial index on locked_until `WHERE state='RUNNING'` for recovery | cascade |
| `document_chunks` | V5 | document_id, workspace_id, project_id, chunk_index, text, page_number, section, start/end offsets | `UNIQUE(document_id, chunk_index)`; id = name-based UUID of (document, index), reused as the Qdrant point id | cascade |
| `pending_vector_deletions` | V5 | document_id, attempts, last_error | PK (document_id) | removed by the janitor once Qdrant confirms |
| `conversations` | V6 | workspace_id, user_id (owner, private), project_id (optional scope), title | index (user_id, workspace_id, updated_at desc) | cascade; project deletion → `SET NULL` |
| `messages` | V6 | conversation_id, role (USER/ASSISTANT), content, grounded, provider, model | index (conversation_id, created_at) | cascade |
| `citations` | V6 | message_id, ref (the `[n]`), chunk_id, document_id, document_name, page_number, section, snippet, score | `UNIQUE(message_id, ref)`; index (message_id) | cascade with message; document deletion → `SET NULL` |

\* `workspace_id` on `documents` and `document_chunks` is deliberately denormalized: authorization filters, the
search re-check and Qdrant payloads need it on every query, and a document never moves between workspaces.

## Decisions worth knowing
* **Job state vs document status.** `processing_jobs.state` describes queue mechanics; `documents.status`
  (UPLOADED, QUEUED, PROCESSING, EXTRACTING, CHUNKING, EMBEDDING, INDEXING, COMPLETED, FAILED) describes progress for the user.
* **Citations are snapshots.** The document name, page, section and snippet are copied at answer time, so a
  conversation stays readable after its sources are deleted. `chunk_id` has no FK because chunk ids are
  deterministic and survive re-indexing (delete + re-insert); a missing chunk just means "source no longer available".
* **Durable vector cleanup.** Qdrant is outside the PostgreSQL transaction, so deletions are recorded in
  `pending_vector_deletions` in the same transaction as the delete and retried until they succeed.
* **Refresh-token revoke reason (V7).** Lets a token rotated seconds ago (a reload that aborted a refresh) be told
  apart from real reuse of a stolen or logged-out token. Found by the browser tests; see `docs/SECURITY.md`.
