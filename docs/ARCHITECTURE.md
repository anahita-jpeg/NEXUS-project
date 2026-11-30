# Nexus architecture

> Status: Phase 1 design, Phase 2 foundation implemented. Sections marked **(planned)** describe
> design that is not built yet; `docs/PROJECT_STATUS.md` tracks what is actually verified.

## 1. System overview

```mermaid
flowchart LR
    B[Browser] -->|HTTP :3000| FE[Next.js frontend]
    FE -->|/api/* proxied, same origin| BE[Spring Boot backend :8080<br/>modular monolith]
    BE -->|JDBC| PG[(PostgreSQL 18<br/>native, :5432<br/>source of truth)]
    BE -->|files| FS[(Local storage<br/>./storage)]
    BE -->|HTTP + service token<br/>127.0.0.1:8000| AI[FastAPI AI service]
    AI -->|vectors| QD[(Qdrant :6333<br/>planned, Phase 9)]
    AI -->|HTTPS| LLM[Hosted embedding / LLM API<br/>planned, Phase 9-10]
```

| Component | Owns | Never does |
|---|---|---|
| **Next.js frontend** | UI, client-side state, calling `/api/v1/*` | Talk to PostgreSQL, Qdrant or the AI service directly |
| **Spring Boot backend** | Users, auth, permissions, all relational data, file storage, job queue, conversations | Run ML models |
| **FastAPI AI service** | Text extraction, chunking, embeddings, vector search, LLM calls | Access PostgreSQL; accept user JWTs; make authorization decisions |
| **PostgreSQL** | Source of truth for everything, including chunk text and job state | - |
| **Qdrant** (planned) | Vectors + filter metadata (workspace/project/document ids) | Act as the authority on ownership: every hit is re-checked in PostgreSQL |

## 2. Backend module boundaries (modular monolith, ADR-0001)

One deployable Spring Boot app, split into packages under `dev.nexus` with controlled dependencies:

| Module | Responsibility | May depend on |
|---|---|---|
| `platform` | Config, error handling, logging, health, shared types | - |
| `identity` | Registration, login, tokens, password hashing | platform |
| `workspace` | Workspaces, memberships, **workspace access checks** | identity, platform |
| `project` | Projects inside workspaces | workspace, platform |
| `document` | Upload validation, storage abstraction, document metadata | project, workspace, platform |
| `processing` | Durable job queue, state machine, retries, workers | document, platform |
| `knowledge` | Chunks, AI-service client, semantic search | document, workspace, platform |
| `conversation` | Conversations, messages, citations, RAG orchestration | knowledge, workspace, platform |

Each module uses the internal layout `api` (controllers, DTOs) → `application` (services, transactions)
→ `domain` (entities, rules) → `persistence` (repositories). Controllers never return JPA entities.
A later phase can add an ArchUnit test to enforce the arrows in this table.

## 3. Key flows (planned; built in the phase noted)

**Upload and processing (Phases 6-8).** `POST /api/v1/projects/{id}/documents` → authorize → validate
(size, extension, magic bytes) → write file under a generated name → **one transaction** inserts the
`documents` row and a `processing_jobs` row (`QUEUED`) → 202 Accepted. A small in-process worker pool
(concurrency 1-2) claims jobs with `SELECT ... FOR UPDATE SKIP LOCKED`, advances
`EXTRACTING → CHUNKING → EMBEDDING → INDEXING → COMPLETED`, and retries with backoff up to `max_attempts`.
On start-up, jobs stuck in a running state past a lease timeout are re-queued (restart recovery). See ADR-0002.

**Question answering (Phase 10).** User question → Spring Boot authenticates and checks workspace access
→ sends the question plus the *allowed* workspace/project ids to the AI service → AI service embeds the query
and searches Qdrant with a mandatory filter → Spring Boot re-loads the returned chunk ids from PostgreSQL and
drops any that are deleted or not accessible → AI service generates an answer from numbered context only →
citations are kept only if they point to chunks that were actually supplied → the answer and citations are saved.
If no chunk passes the relevance threshold, the system answers "not enough evidence" and makes no LLM call.

## 4. Python service contract (ADR-0003)

* Binds to `127.0.0.1` only; one Uvicorn worker.
* Every `/v1/*` call requires header `X-Nexus-Service-Token` (shared secret, ≥32 chars, constant-time compare).
* `GET /health`: unauthenticated liveness, no internal details.
* Implemented: `GET /v1/info`. Planned: `/v1/extract`, `/v1/embed`, `/v1/index`, `/v1/search`, `/v1/answer`,
  each specified in `docs/API.md` when it is built.

## 5. Ports

| Port | Service | Bound to |
|---|---|---|
| 3000 | Next.js dev server (`next dev -H 127.0.0.1`) | 127.0.0.1 |
| 5432 | PostgreSQL 18 (native Windows service, already running) | all interfaces (existing install) |
| 8000 | FastAPI AI service | 127.0.0.1 |
| 8080 | Spring Boot backend | 127.0.0.1 |
| 6333/6334 | Qdrant HTTP/gRPC (Phase 9, Docker) | 127.0.0.1 |

`scripts/check-ports.ps1` reports which of these are in use.

## 6. Memory budget (7.24 GB visible RAM, often ~1 GB free with a browser open)

| Process | Budget | How it is capped | Measured |
|---|---|---|---|
| Spring Boot | ≤ 450 MB RSS | `-Xmx384m`, SerialGC, virtual threads | 207 MB (Phase 2, idle, no DB) |
| Uvicorn (1 worker) | ≤ 120 MB | single worker, no ML frameworks | 55 MB (Phase 2, idle) |
| Next.js dev | ≤ 800 MB | run only while working on the UI | 474 MB (all node processes, after first page compile) |
| PostgreSQL | existing service | unchanged | - |
| Docker Desktop + Qdrant | ~1.5 GB incl. WSL2 VM | only started in Phase 9+, closed otherwise | - |

Rule: run only the components the current task needs (`scripts/start-nexus.ps1 -Only backend,ai`).

## 7. Version lock (verified 2026-11-30)

| Component | Version | Evidence |
|---|---|---|
| Java | Temurin 21.0.12.1 LTS | `java -version` |
| Spring Boot | 4.2.0 | Maven Central latest stable; `mvn verify` passes |
| springdoc-openapi | 3.2.1 | Maven Central; test asserts `/v3/api-docs` contains our endpoint on Boot 4.2.0 |
| Maven | 3.9.11 | `mvn -v` |
| Next.js / React / Tailwind | 16.4.6 / 19.x / 4.x | npm registry; `npm run build` passes |
| Node / npm | 22.20.0 / 11.6.1 | Next 16 needs Node ≥ 20.9 |
| Python (AI service) | 3.14.0 (venv from explicit path) | `.venv\Scripts\python --version` |
| FastAPI / Pydantic / pydantic-core | 0.165.0 / 2.14.4 / 2.50.5 | cp314 win_amd64 wheel exists; tests pass |
| PostgreSQL | 18 (native) | `pg_isready` |
| Flyway / Testcontainers / JJWT | 13.x / 2.0.x / 0.13.0 | Maven Central; **chosen in Phases 3-4, unverified** |
| Qdrant, embedding model, LLM provider | **unresolved** | decided in Phase 9 (provider needs your approval: cost/privacy) |
