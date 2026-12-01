# Project status

> Read this first when resuming work (human or Claude session). Update it at every checkpoint.

**Current phase: complete. Version 1.0.0** (2026-12-01). All 14 phases are implemented and verified; Phase 14
proved a fresh clone sets up and passes every suite (`docs/SETUP.md`). What remains is listed under
"Open decisions / actions" and "Possible next steps"; none of it blocks using the system.

**In progress (2026-12-01): Phase 15, observability + CI/CD** (ADR-0012, `docs/OBSERVABILITY.md`, `docs/CI_CD.md`).
Implemented and verified offline (all suites green, every monitoring config checked by its own binary). Not yet
committed. **Live verification pending**: it needs the running backend and AI service restarted (new jar, new Python
dependencies, Actuator on 8081), which waits for the user's go-ahead.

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
| 15 (in progress) | Observability: Actuator on loopback port 8081, Prometheus metrics (job queue, RAG), W3C trace propagation backend → AI service, ECS JSON logs → Alloy → Loki, Tempo, 4 Grafana dashboards, 10 tested alert rules + runbooks; native install/start/stop scripts; Dockerfiles; GitHub Actions CI + GHCR publish | `FoundationSmokeIT` (17), `ObservabilityIT` (4), `ProcessingIT` (14), `LoggingConfigurationTest` (4), pytest `test_telemetry.py` (13), `promtool test rules`, ADR-0012 |
| 14 | Release 1.0.0: fresh-clone walkthrough with timings, as-built architecture and database docs, ADR-0011 (answer providers), `infra/docker-compose.yml`, portfolio notes, changelog; fixed stale-jar selection in `start-nexus.ps1` | `docs/SETUP.md`, `docs/test-report.md` (fresh clone: all suites + live 24/24) |

## Verification (2026-12-01, latest run, main repository after the 1.0.0 changes)
Phase 15 (offline, before commit): backend `mvn verify` 16 unit + 81 integration ✅; pytest 55 ✅; frontend lint,
typecheck, 13 Vitest ✅ (production build left to CI while the dev server runs); `promtool check config/rules` + rule
unit tests ✅; Loki/Tempo/Alloy config verify ✅; 48 dashboard queries parse ✅; `docker compose config` ✅.
Not yet: live stack with monitoring, Grafana provisioning, RAM measurements, CI on GitHub (incl. actionlint, image builds).

| Suite | Result |
|---|---|
| Fresh clone (Phase 14) | ✅ setup + all offline suites in ~6 min; stack from the clone UP in 18 s; live check 24/24 |
| Backend `mvn clean verify` | ✅ 12 unit + 61 integration tests (embedded PostgreSQL 18.7); app reports 1.0.0 |
| Frontend unit (`npm test`) | ✅ 13 Vitest tests |
| Browser e2e (`frontend`, `npm run test:e2e`) | ✅ 5/5 in Edge (re-run 2026-12-01): full journey with backend-state assertions, validation errors, cross-user isolation, >10 MB upload via proxy, phone-width layout |
| Frontend static checks | ✅ lint, typecheck, production build (all dynamic routes partially prerendered) |
| AI service `pytest` | ✅ 42 tests (Python 3.14.0 venv) |
| Live RAG | ✅ real retrieval + extractive provider: "sales increase" → grounded answer citing annual-report.pdf p.1; off-topic question → "could not find", no citations |
| Native DB | ✅ `nexus_app` (non-superuser) on database `nexus`; Flyway applied V1–V5 |
| Live stack `scripts/e2e_live.py` | ✅ 16/16: PDF/DOCX/MD processed (4.2 s warm), semantic search without keyword overlap, page/section metadata, isolation, deletion |
| Threshold calibration | relevant 0.577–0.875; unrelated p90 0.488 (max 0.663); correct passage first 12/12 |
| Memory (running, idle) | Qdrant 48 MB, AI service 306 MB (model loaded), backend 330 MB; ~1 GB RAM left free with Brave open |
| **Not yet verified** | Real Claude answers: code path unit-tested with a stubbed SDK only; live use needs the user's key and approval (paid). Firefox/Safari (tests run in Edge/Chromium only). Dark mode visually (tokens exist, not screenshotted). `infra/docker-compose.yml` actually started (only `docker compose config` validated). Non-Windows hosts. |

## Decisions made
All recorded as ADRs 0001–0012 in `docs/adr/` (latest: 0008 local embeddings, 0009 native Qdrant, 0010 no Redis/Kafka
yet, 0011 extractive answers by default with Claude optional, 0012 observability stack and CI/CD).

## Open decisions / actions for the user
0. **Phase 15 live verification:** approve restarting the backend and AI service (and starting the monitoring
   stack), and set `NEXUS_GRAFANA_ADMIN_PASSWORD` in `.env` (template in `.env.example`).
1. **GitHub sign-in** (push is blocked): run `! git -C "C:\Users\bhalm\OneDrive\Desktop\PERSONAL\NEXUS-project" push -u origin main` once to sign in as anahita-jpeg. Push only after the user says OK.
2. ~~Database setup~~: done 2026-11-30.
3. **Answer model:** keep the free extractive mode, or enable Claude (`NEXUS_LLM_PROVIDER=anthropic`, `ANTHROPIC_API_KEY` in `.env`; paid; model `claude-opus-5-5` by default, cheaper models selectable).
4. Register the SSH signing key on GitHub (Settings → SSH and GPG keys → Signing key) so commits show *Verified*.
5. Optionally tag the release after pushing: `git tag -s v1.0.0 -m "Nexus 1.0.0"` (tags are signed by the global config).

## Possible next steps (not planned work)
- Dependency and container scanning in CI (see SECURITY.md limits); image signing (cosign).
- Upgrade eslint 9 → 10 once `eslint-config-next` supports it (npm warns 9.39 is out of support).
- Start `infra/docker-compose.yml` on a machine with RAM to spare and record the result.
- Workspace sharing UI (roles already exist in the schema and the access check).

## Git
All commits are SSH-signed, authored by the noreply address, dated when the work happened (COMMIT_WORKFLOW.md).
A local-only branch `backup/pre-author-fix` holds the pre-rewrite history; delete it after confirming GitHub.

## Known issues / notes
- `C:\Users\bhalm` is itself a Git repository (no commits). Nexus has its own nested repository and is unaffected.
- The project lives in OneDrive; pause sync while developing (node_modules/.venv/target/.models are large).
- Spring Security returns 401 (not 404) for unknown routes to anonymous callers: deny-by-default, by design.
