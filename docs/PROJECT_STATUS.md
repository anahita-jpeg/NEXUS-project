# Project status

> Read this first when resuming work (human or Claude session). Update it at every checkpoint.

**Current phase:** Phases 3–13 implemented and verified (9–13 also live, on the real stack; Phase 12 was an
evaluation, ADR-0010). **Next: Phase 14 (final documentation, fresh-setup walkthrough, portfolio material).**

## Completed milestones
| Phase | Result | Main evidence |
|---|---|---|
| 0–2 | Environment audit, architecture, foundation of all three services | ADR 0001–0006 |
| 3 | PostgreSQL via JPA + Flyway (V1–V5), RFC 9457 errors, request-id logging, embedded PG 18 test setup | `DatabaseFoundationIT`, ADR-0007 |
| 4 | Registration, BCrypt, HS256 access JWT (15 min), rotating hashed refresh cookie with reuse detection, lockout | `AuthIT` (10 tests) |
| 5 | Workspaces (roles) and projects CRUD; single access choke point `WorkspaceAccess` (404 for non-members) | `WorkspaceProjectIT` (7) |
| 6 | Streaming uploads, content sniffing, size/type/empty checks, duplicates, safe download, after-commit file cleanup | `DocumentUploadIT` (11) |
| 7 | PostgreSQL job queue: SKIP LOCKED claims, leases, crash recovery, backoff+jitter, attempt limits, retry/reindex API, job monitor | `ProcessingIT` (12) |
| 8 | AI service extraction (pypdf, python-docx, Markdown), sentence-packed chunking, local embeddings (fastembed bge-small, 384-d), Qdrant REST store, grounded answers; Java pipeline + durable vector cleanup | 34 pytest tests, `ProcessingIT` |
| 9 | Native Qdrant (pinned + checksum-verified), semantic search API with PostgreSQL re-check, calibrated thresholds | `SearchIT` (4), `scripts/e2e_live.py`, ADR-0008/0009 |
| 10 | Conversations (private), RAG answers with numbered passages, citations validated twice and stored as snapshots, insufficient-evidence handling, nothing persisted on AI failure | `ConversationIT` (7), 8 Claude-provider unit tests, live e2e (24 checks) |
| 11 | Full web UI (Next.js 16): auth, dashboard, workspace tabs (projects, search, conversations, jobs), project page (upload, live status, retry/re-index/delete/download), chat with citations; theme tokens; shared UI kit | 4 Playwright journeys in Edge against the real stack; independent checklist review (calibrated) |
| 12 | Redis and Kafka evaluated with measurements; neither adopted | ADR-0010 |
| 13 | Hardening: per-user rate limits (429 + Retry-After), ArchUnit module-boundary rules, frontend security headers, 22 MB proxy body limit fix, frontend unit tests | `RateLimiterTest`, `ModuleBoundariesTest` (8), Vitest (13), Playwright 5/5; each new guard proven to fail on a planted defect |

## Verification (2026-11-30, latest run)
| Suite | Result |
|---|---|
| Backend `mvn verify` | ✅ 12 unit + 61 integration tests (embedded PostgreSQL 18.7) |
| Frontend unit (`npm test`) | ✅ 13 Vitest tests |
| Browser e2e (`frontend`, `npm run test:e2e`) | ✅ 5/5 in Edge: full journey with backend-state assertions, validation errors, cross-user isolation, >10 MB upload via proxy, phone-width layout |
| Frontend static checks | ✅ lint, typecheck, production build (all dynamic routes partially prerendered) |
| AI service `pytest` | ✅ 42 tests (Python 3.14.0 venv) |
| Live RAG | ✅ real retrieval + extractive provider: "sales increase" → grounded answer citing annual-report.pdf p.1; off-topic question → "could not find", no citations |
| Native DB | ✅ `nexus_app` (non-superuser) on database `nexus`; Flyway applied V1–V5 |
| Live stack `scripts/e2e_live.py` | ✅ 16/16: PDF/DOCX/MD processed (4.2 s warm), semantic search without keyword overlap, page/section metadata, isolation, deletion |
| Threshold calibration | relevant 0.577–0.875; unrelated p90 0.488 (max 0.663); correct passage first 12/12 |
| Memory (running, idle) | Qdrant 48 MB, AI service 306 MB (model loaded), backend 330 MB; ~1 GB RAM left free with Brave open |
| **Not yet verified** | Real Claude answers: code path unit-tested with a stubbed SDK only; live use needs the user's key and approval (paid). Firefox/Safari (tests run in Edge/Chromium only). Dark mode visually (tokens exist, not screenshotted). |

## Decisions made
ADRs 0001–0007. Additional decisions recorded in code comments, to be written up as ADRs in Phase 9/14:
local ONNX embeddings (no data leaves the machine); native Qdrant Windows binary instead of Docker (saves ~1.5 GB);
Claude via the official SDK behind an `AnswerProvider` interface, with an offline extractive fallback.

## Open decisions / actions for the user
1. **GitHub sign-in** (push is blocked): run `! git -C "C:\Users\bhalm\OneDrive\Desktop\PERSONAL\NEXUS-project" push -u origin main` once to sign in as anahita-jpeg. Push only after the user says OK.
2. ~~Database setup~~: done 2026-11-30.
3. **Answer model:** keep the free extractive mode, or enable Claude (`NEXUS_LLM_PROVIDER=anthropic`, `ANTHROPIC_API_KEY` in `.env`; paid; model `claude-opus-5-5` by default, cheaper models selectable).
4. Register the SSH signing key on GitHub (Settings → SSH and GPG keys → Signing key) so commits show *Verified*.

## Git
All 16 commits are SSH-signed, authored by the noreply address, dated when the work happened (COMMIT_WORKFLOW.md).
A local-only branch `backup/pre-author-fix` holds the pre-rewrite history; delete it after confirming GitHub.

## Known issues / notes
- `C:\Users\bhalm` is itself a Git repository (no commits). Nexus has its own nested repository and is unaffected.
- The project lives in OneDrive; pause sync while developing (node_modules/.venv/target/.models are large).
- Spring Security returns 401 (not 404) for unknown routes to anonymous callers: deny-by-default, by design.
