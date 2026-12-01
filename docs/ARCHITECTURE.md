# Nexus architecture

> Status: **as built** (Phases 2–13, verified 2026-11-30). The Phase 1 design is in Git history; where the build
> differs from it, the reason is in an ADR (`docs/adr/`).

## 1. System overview

```mermaid
flowchart LR
    B[Browser] -->|HTTP :3000| FE[Next.js 16 frontend]
    FE -->|/api/* proxied, same origin| BE[Spring Boot 4.2 backend :8080<br/>modular monolith]
    BE -->|JDBC, Flyway| PG[(PostgreSQL 18 :5432<br/>source of truth)]
    BE -->|files| FS[(Local storage<br/>./storage)]
    BE -->|HTTP + service token<br/>127.0.0.1:8000| AI[FastAPI AI service]
    AI -->|REST| QD[(Qdrant 1.20 :6333<br/>native binary)]
    AI -.->|HTTPS, optional, paid| LLM[Claude API]
```

| Component | Owns | Never does |
|---|---|---|
| **Next.js frontend** | UI, client-side state, calling `/api/v1/*` through its own origin | Talk to PostgreSQL, Qdrant or the AI service directly |
| **Spring Boot backend** | Users, auth, permissions, all relational data, file storage, the job queue, conversations | Run ML models |
| **FastAPI AI service** | Text extraction, chunking, local embeddings, vector writes and search, answer generation | Access PostgreSQL; accept user JWTs; make authorization decisions |
| **PostgreSQL** | Everything, including chunk text, job state and citation snapshots | - |
| **Qdrant** | Vectors + filter ids (workspace, project, document) | Act as the authority on ownership: every hit is re-checked in PostgreSQL |

Everything binds to `127.0.0.1`. Qdrant can be wiped and rebuilt from PostgreSQL by re-indexing.

## 2. Backend modules (modular monolith, ADR-0001)

One deployable Spring Boot app, split into packages under `dev.nexus`. The arrows are **enforced** by ArchUnit
(`ModuleBoundariesTest`, 8 rules); a test planted with a forbidden import fails the build.

| Module | Responsibility | May depend on |
|---|---|---|
| `platform` | Config, security, RFC 9457 errors, request-id logging, rate limiting | - |
| `identity` | Registration, login, JWT access tokens, rotating refresh tokens, lockout | platform |
| `workspace` | Workspaces, memberships, **the single access check `WorkspaceAccess`** | identity, platform |
| `project` | Projects inside workspaces | workspace, platform |
| `document` | Upload validation, storage, metadata, downloads | project, workspace, platform |
| `processing` | Durable job queue, worker, retries, recovery, job API | document, platform |
| `knowledge` | Chunks, AI-service client, semantic search, vector cleanup | document, workspace, platform |
| `conversation` | Conversations, messages, citations, RAG orchestration | knowledge, workspace, platform |

Each module is laid out `api` (controllers, DTOs) → `application` (services, transactions) → `domain` (entities,
rules) → `persistence` (repositories). Controllers never return JPA entities.

## 3. Key flows

**Upload and processing (Phases 6–8, ADR-0002).** `POST /projects/{id}/documents` → authorize → stream to disk →
validate size (20 MB), extension and content (magic bytes, OOXML structure, strict UTF-8) → SHA-256 duplicate check
→ **one transaction** inserts the `documents` row and a `processing_jobs` row (`QUEUED`) → 201. The file is removed
again if that transaction rolls back.

The `ProcessingWorker` polls every 2 s and claims due jobs with `SELECT … FOR UPDATE SKIP LOCKED` (plain SQL in
`JobQueue`), holding a 5-minute lease that it renews while it makes progress. Each job runs
`EXTRACTING → CHUNKING → EMBEDDING → INDEXING → COMPLETED` by calling the AI service. Transient failures (AI service
or Qdrant down) retry with exponential backoff and jitter (15 s base, 10 min cap, 3 attempts); permanent failures
(corrupt file) fail at once. A recovery sweep re-queues jobs whose lease expired, so a crash mid-job loses nothing.
Chunk ids are deterministic (name-based UUIDs of document id + index), so re-processing overwrites rather than
duplicates, in PostgreSQL and Qdrant alike.

**Deleting documents.** The document row and a `pending_vector_deletions` row are written in the same transaction;
a janitor deletes the vectors every 30 s and removes the row once Qdrant confirms. If Qdrant is down, the deletion
waits instead of being forgotten.

**Search (Phase 9).** `POST /workspaces/{id}/search` → authorize → AI service embeds the query and searches Qdrant
with a **mandatory** workspace filter (it refuses an empty list) → Spring Boot re-loads every returned chunk id from
PostgreSQL and drops anything deleted, stale or outside the caller's workspace → results carry text from PostgreSQL,
never from the vector store. Minimum score 0.52, calibrated (ADR-0008).

**Question answering (Phase 10, ADR-0011).** `POST /conversations/{id}/messages` → authorize (conversations are
private to their creator) → retrieve as above with threshold 0.55, top 6 → if nothing passes, answer "not enough
evidence" without calling any model → otherwise send numbered passages to `/v1/answer` → citations validated in the
AI service and again in Spring Boot (only supplied refs survive) → the question, answer and citation **snapshots**
are saved in one transaction. If answering fails, nothing is saved and the error says whether to retry.

## 4. AI service (ADR-0003)

* Python 3.14, FastAPI, one Uvicorn worker, bound to `127.0.0.1:8000`.
* Every `/v1/*` call requires `X-Nexus-Service-Token` (≥32 chars, constant-time compare); `GET /health` is public.
* Extraction: pypdf (page numbers), python-docx (headings as sections, zip-bomb check), Markdown (headings).
* Chunking: sentence-packed, 1200 characters with 200 overlap.
* Embeddings: fastembed + BAAI/bge-small-en-v1.5 on ONNX Runtime, 384 dimensions, on the CPU (ADR-0008).
* Vectors: Qdrant over REST with httpx; collection name encodes model and dimension; payload indexes verified and
  repaired on first use (ADR-0009).
* Answers: `extractive` (default, free, offline) or `anthropic` (Claude, optional), see ADR-0011.
* Endpoints are listed in `docs/API.md`.

## 5. Frontend

Next.js 16 (App Router), React 19, TypeScript, Tailwind 4. Routes: `/`, `/login`, `/register`, `/app` (dashboard),
`/app/w/[workspaceId]` (projects, search, conversations, jobs tabs), `/app/w/[workspaceId]/p/[projectId]` (documents,
upload, live status), `/app/w/[workspaceId]/c/[conversationId]` (chat with citations).

* `next.config.ts` proxies `/api/*` to the backend, so the browser sees one origin: no CORS, and the refresh cookie
  can be `SameSite=Strict` (ADR-0005). The proxy body limit is raised to 22 MB for uploads.
* `src/lib/api.ts`: the access token lives in memory only; a 401 triggers **one** shared refresh for all parallel
  requests (unit-tested), then the original request is retried once.
* Shared UI kit in `src/components/ui`, theme tokens in CSS variables (light and dark).

## 6. Ports

| Port | Service | Bound to |
|---|---|---|
| 3000 | Next.js (`next dev` or `next start`) | 127.0.0.1 |
| 5432 | PostgreSQL 18 (native Windows service, or the container in `infra/docker-compose.yml`) | native: existing install; container: 127.0.0.1 |
| 6333 / 6334 | Qdrant HTTP / gRPC (gRPC unused) | 127.0.0.1 |
| 8000 | FastAPI AI service | 127.0.0.1 |
| 8080 | Spring Boot backend (API, `/livez`, `/readyz`) | 127.0.0.1 |
| 8081 | Spring Boot management: Actuator `health`, `info`, `prometheus` | 127.0.0.1 |
| 3001, 3100, 3200, 4317/4318, 9090, 9187, 12345 | Optional monitoring stack: Grafana, Loki, Tempo, Tempo OTLP, Prometheus, postgres_exporter, Alloy (`docs/OBSERVABILITY.md`) | 127.0.0.1 |

`scripts/check-ports.ps1` reports which of these are in use and by which process.

## 7. Memory (8 GB laptop, often ~1–2 GB free with a browser open)

| Process | Cap | Measured (running, idle) |
|---|---|---|
| Spring Boot | `-Xmx384m`, SerialGC, virtual threads, Hikari pool 6 | 330 MB |
| AI service | 1 worker, ONNX with 2 threads, no PyTorch | 306 MB with the model loaded |
| Qdrant (native) | - | 48 MB |
| Next.js | `next start` in tests; `next dev` only while working on the UI | ~470 MB dev |

Rule: start only what the task needs (`scripts/start-nexus.ps1 -Only qdrant,ai,backend`). Redis and Kafka were
measured and rejected for now (ADR-0010).

## 8. Version lock (verified 2026-11-30)

| Component | Version |
|---|---|
| Java / Maven | Temurin 21.0.12.1 LTS / 3.9.11 |
| Spring Boot / springdoc-openapi / JJWT | 4.2.0 / 3.2.1 / 0.13.0 (Flyway managed by Spring Boot) |
| Embedded PostgreSQL for tests | zonky, PostgreSQL 18.7 binaries (ADR-0007) |
| Node / npm | 22.20.0 / 11.6.1 |
| Next.js / React / Tailwind / Playwright / Vitest | 16.4.6 / 19.3.0 / 4.3.3 / 1.65.1 / 5.1.2 |
| Python | 3.14.0 (official CPython, venv) |
| FastAPI / Pydantic / pypdf / fastembed | see `ai-service/requirements.txt` (pinned) |
| PostgreSQL | 18 (native) |
| Qdrant | 1.20.2 (pinned + SHA-256 checked in `scripts/install-qdrant.ps1`; same tag in `infra/docker-compose.yml`) |
| Embedding model | BAAI/bge-small-en-v1.5 (384-d) |
| Answer model (optional) | `claude-opus-5-5` by default; `claude-sonnet-5-5` / `claude-haiku-5-5` selectable |
