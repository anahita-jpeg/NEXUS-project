# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow [SemVer](https://semver.org/).

## [1.0.0] - 2026-12-01

First complete release: the whole journey from sign-up to cited answers works on a fresh clone, on one 8 GB
Windows laptop, without Docker or a paid account. Evidence for every item is in `docs/test-report.md`.

### Added
- **Accounts** (Phase 4): registration, BCrypt, 15-minute HS256 access JWT, rotating HttpOnly refresh cookie with
  reuse detection, per-email login lockout.
- **Workspaces and projects** (Phase 5) with roles; one authorization choke point; non-members get 404.
- **Uploads** (Phase 6): PDF, DOCX, TXT, Markdown up to 20 MB; content sniffing, duplicate detection, safe downloads.
- **Background processing** (Phase 7): PostgreSQL job queue with `SKIP LOCKED` claims, leases, crash recovery,
  backoff with jitter, attempt limits, retry/re-index API and a job monitor.
- **AI service** (Phase 8): extraction with page/section metadata, sentence-packed chunking, local ONNX embeddings
  (bge-small, 384-d), Qdrant over REST, durable vector cleanup.
- **Semantic search** (Phase 9) with every hit re-authorized in PostgreSQL; calibrated thresholds; native Qdrant.
- **Conversations** (Phase 10): grounded answers with citations validated twice and stored as snapshots; honest
  "not found"; extractive answers by default, Claude optional (ADR-0011).
- **Web UI** (Phase 11, Next.js 16): auth, dashboard, workspace tabs, project page with live status, chat with
  citations, phone-width layout.
- **Hardening** (Phase 13): per-user rate limits (429 + `Retry-After`), ArchUnit module boundaries, frontend
  security headers, Vitest unit tests.
- **Phase 14**: `infra/docker-compose.yml` for containerized PostgreSQL and Qdrant; fresh-clone setup walkthrough
  (`docs/SETUP.md`); portfolio notes (`docs/PORTFOLIO.md`); ADR-0011; as-built architecture and database docs.

### Fixed
- Reloading during a token refresh logged the user out (30 s grace period for rotated tokens, V7).
- Uploads between 10 and 20 MB failed through the UI (Next.js proxy body limit raised to 22 MB).
- Qdrant payload indexes were never created on Windows (MAX_PATH); storage moved out of the repo, indexes repaired.
- A fresh clone could not typecheck before its first build.
- `start-nexus.ps1` started a stale backend jar after a version bump; it now takes the newest jar.

### Decided against (for now)
- Redis and Kafka: measured and not adopted (ADR-0010).

## [0.1.0] - 2026-11-30 (foundation, never tagged)
- Phase 1 design: architecture, module boundaries, ER diagram, security model, port plan, memory budget, version
  lock and ADRs 0001–0006.
- Spring Boot 4.2 backend skeleton, FastAPI AI service with service-token auth, Next.js 16 frontend with a
  same-origin `/api` proxy, PowerShell start/stop/check scripts.
