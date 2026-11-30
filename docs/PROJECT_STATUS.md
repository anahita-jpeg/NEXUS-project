# Project status

> Read this first when resuming work (human or Claude session). Update it at every checkpoint.

**Current phase:** Phase 2 (foundation) complete. **Next: Phase 3 (PostgreSQL and backend foundation).**

## Completed milestones
| Phase | Result | Evidence |
|---|---|---|
| 0: Environment inspection | Tools verified; RAM 7.24 GB total, ~1-1.7 GB free with Brave open; Docker closed; PostgreSQL 18 accepting on 5432 | see `docs/troubleshooting.md` §Environment facts |
| 1: Architecture & version lock | ARCHITECTURE, DATABASE (design), SECURITY, API, ADR 0001-0006 | `docs/` |
| 2: Foundation | backend, ai-service, frontend build and run independently and together | below |

## Verification (2026-11-30)
| Check | Result |
|---|---|
| `mvn verify` (backend) | ✅ 3 tests: system info, actuator UP, OpenAPI contains `/api/v1/system/info` and excludes `/actuator` |
| `pytest` (ai-service, Python 3.14.0 venv) | ✅ 5 tests: public health; 401 without/with wrong token; 200 with token; short token refused at start-up |
| `npm run lint / typecheck / build` (frontend) | ✅ |
| Live integration via `scripts/start-nexus.ps1` | ✅ `GET 127.0.0.1:3000/api/v1/system/info` → Spring Boot JSON (browser path through proxy); AI `/v1/info` 401/401/200; all three listen on 127.0.0.1 only |
| Measured memory (idle) | backend 207 MB, AI 55 MB, frontend node processes 474 MB |
| Not yet verified | Rendering of the status component in a real browser (HTTP path verified, not the client render); Java→Python call (backend has no AI client until Phase 8) |

## Decisions made
See `docs/adr/`. Summary: modular monolith; PostgreSQL job queue; internal FastAPI with service token;
Spring Boot 4.2 / Next 16 / Python 3.14; same-origin `/api` proxy; fresh start (earlier drafts untouched).

## Open decisions (need the user)
1. **Embedding + LLM provider** (Phase 9-10): cost, data-retention terms, API key. Not needed before Phase 9.

## Known issues / notes
- Starlette warns that `TestClient` with `httpx` is deprecated in favour of `httpx2`; harmless now; revisit when bumping deps.
- `C:\Users\bhalm` is itself a Git repository (no commits) covering the whole home folder. Nexus has its own nested repo,
  so this does not affect Nexus, but running git commands *outside* project folders operates on that home repo.
- The project lives in OneDrive. The OneDrive client was not running during setup. If it syncs this folder, `node_modules`,
  `.venv` and `target` (tens of thousands of files) will be uploaded. Pause sync while developing, or approve a move.
- A `package-lock.json` in `C:\Users\bhalm` confused Turbopack's root detection; fixed by setting `turbopack.root`.

## Latest Git commit
See `git log -1` (recorded in each GitHub checkpoint report).

## Next tasks (Phase 3)
1. Create database `nexus`, test database `nexus_test` and least-privilege role `nexus_app` (user types the superuser password locally).
2. Add JPA, Flyway and the PostgreSQL driver; first migration; `ddl-auto=validate`.
3. RFC 9457 error handling, structured logging with request ids, DB health indicator.
4. Integration tests against `nexus_test`.
