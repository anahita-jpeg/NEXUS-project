# Database design

> Status: **design (Phase 1)**. Nothing below exists in PostgreSQL yet; it is created by Flyway
> migrations from Phase 3 onward, and each table will be updated here when its migration lands.

## Principles
* PostgreSQL is the source of truth; Qdrant only stores vectors and filter ids that can be rebuilt.
* Schema is managed only by Flyway (`backend/src/main/resources/db/migration`). Hibernate `ddl-auto=validate`.
* Primary keys are UUIDs, generated in the application, so ids can be created before insert and are not guessable.
* Every table has `created_at timestamptz`; mutable tables also have `updated_at`.
* The runtime user `nexus_app` owns no schema-changing rights beyond what Flyway needs (detailed in Phase 3).

## ER diagram (planned)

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
    document_chunks ||--o{ citations : "cited by"
```

## Tables (planned)

| Table | Key columns | Constraints / indexes | On delete |
|---|---|---|---|
| `users` | id, email, password_hash, display_name | `UNIQUE(lower(email))` | - |
| `refresh_tokens` | id, user_id, token_hash, expires_at, revoked_at | index (user_id); only the **hash** is stored | cascade with user |
| `workspaces` | id, name, owner_id | index (owner_id) | cascade to members/projects |
| `workspace_members` | workspace_id, user_id, role (OWNER/EDITOR/VIEWER) | PK (workspace_id, user_id); index (user_id) | cascade |
| `projects` | id, workspace_id, name, description | `UNIQUE(workspace_id, name)` | cascade to documents |
| `documents` | id, project_id, workspace_id*, original_filename, storage_key, content_type, size_bytes, sha256, status | `UNIQUE(project_id, sha256)` for duplicate detection; index (project_id, created_at) | cascade to chunks/jobs; vectors deleted asynchronously |
| `document_chunks` | id, document_id, chunk_index, text, page_number, section, start_offset, end_offset | `UNIQUE(document_id, chunk_index)` | cascade |
| `processing_jobs` | id, document_id, state, attempts, max_attempts, run_after, locked_until, last_error, started_at, finished_at | partial index on (run_after) `WHERE state IN ('QUEUED','RETRY')` for the job claim query; one active job per document | cascade |
| `conversations` | id, workspace_id, user_id, title | index (user_id, updated_at) | cascade |
| `messages` | id, conversation_id, role (USER/ASSISTANT), content, grounded | index (conversation_id, created_at) | cascade |
| `citations` | id, message_id, chunk_id, document_id, rank, score | index (message_id) | chunk deletion → `SET NULL` so history keeps the reference text snapshot |

\* `workspace_id` on `documents` is deliberately denormalized: authorization filters and Qdrant payloads need it
on every query, and a document never moves between workspaces.
