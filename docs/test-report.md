# Test report

Running log of test executions at each checkpoint (newest first).

## 2026-12-01: Phase 14 (release 1.0.0)
**Fresh clone** (HEAD cloned outside OneDrive, README steps in order; details and timings in `docs/SETUP.md`):
| Step | Result |
|---|---|
| venv + `pip install`, `npm ci`, `install-qdrant.ps1`, `check-environment.ps1` | all succeeded (~3.5 min) |
| AI pytest / frontend lint, typecheck, Vitest, build / backend `mvn verify` | 42 / clean, clean, 13, clean / 73 (12 unit + 61 IT) |
| Stack started from the clone (`start-nexus.ps1 -Only qdrant,ai,backend`) | all UP in 18 s |
| `scripts/e2e_live.py` against the clone's stack | 24/24 passed (first run 32 s processing: one-time model download) |

**Main repository after the 1.0.0 changes**:
| Suite | Result |
|---|---|
| Backend `mvn clean verify` | 73 passed (12 unit + 61 integration); `/system/info` reports 1.0.0 |
| AI service pytest | 42 passed |
| Frontend lint / typecheck / Vitest / build | clean / clean / 13 passed / clean |
| `scripts/e2e_live.py` | all passed |
| Playwright in Edge, production build | 5/5 passed |
| `docker compose config` on `infra/docker-compose.yml` | valid (not started: Docker Desktop needs more RAM than was free) |

Bug found and fixed: **`start-nexus.ps1` would start a stale backend after a version bump.** It took the first
`nexus-backend-*.jar` by name, and `0.1.0-SNAPSHOT` sorts before `1.0.0`; the live `/system/info` check showed the
old version. It now takes the newest jar.

## 2026-11-30: Phase 13 (hardening)
| Suite | Result |
|---|---|
| Backend `mvn verify` | 12 unit (8 ArchUnit module rules, rate limiter, JWT config) + 61 integration passed |
| Frontend unit (`npm test`, Vitest) | 13 passed (API client refresh/retry/single-flight, open-redirect guard) |
| Frontend lint / typecheck / build | clean |
| Playwright in Edge, real stack | 5/5 passed (new: 12 MB upload through the proxy) |
| Live API check `scripts/e2e_live.py` | all passed |
| AI service pytest | 42 passed |

Tests proven to fail on the defect they guard against (planted, then removed):
- ArchUnit: a workspace class importing a document class → `workspaceDoesNotKnowWhatIsInsideIt` failed.
- Vitest: single-flight refresh removed from `api.ts` → "shares ONE refresh between parallel requests" failed.

Bug found and fixed: **uploads between 10 and 20 MB failed with HTTP 500 through the UI**. Next.js cut proxied
bodies at 10 MB; a manual 18 MB upload exposed it (direct-to-backend: 201). Fixed with `proxyClientMaxBodySize: 22mb`;
regression test added.

## 2026-11-30: Phase 11 (frontend) and Phase 12
| Suite | Result |
|---|---|
| Backend `mvn verify` | 3 unit + 60 integration passed (+2 auth tests for the refresh grace period) |
| Frontend lint / typecheck / build | clean |
| Playwright in Edge, real stack (`npm run test:e2e`) | 4/4 passed: full journey (register → workspace → project → upload PDF+MD, rejected fake PDF → processing → search → cited answer → off-topic declined → reload keeps session → delete → job monitor → logout guard) with API-level assertions of backend state; validation errors; cross-user isolation; 390 px layout without overflow |
| Independent UI checklist review | checker calibrated on a planted violation (caught); 1 blocking + 9 minor findings, all fixed |

Bugs found by the browser tests and fixed:
- **Refresh-token reuse detection logged users out on a fast reload** (an aborted response meant the rotated cookie
  was never stored). Fixed with a 30 s grace period for *rotated* tokens; V7 records the revocation reason.
- Explicit logout redirected to `/login?next=<old page>`; now plain `/login`.
- Test-side: Next.js 16 keeps visited routes mounted but hidden (`<Activity>`), so label queries must filter to visible elements.

## 2026-11-30: Phases 3–9
| Suite | Command | Result |
|---|---|---|
| Backend | `mvn verify` (backend/) | 3 unit + 51 integration passed (Auth 10, Workspace/Project 7, Upload 11, Processing 12, Search 4, foundation 7) |
| AI service | `.venv\Scripts\python.exe -m pytest` | 34 passed |
| Live stack | `ai-service\.venv\Scripts\python.exe scripts\e2e_live.py` | 16/16 checks passed against PostgreSQL + Spring Boot + AI service + native Qdrant |
| Calibration | `ai-service\scripts\calibrate_thresholds.py` | correct passage ranked first 12/12; thresholds 0.52 / 0.55 |

Bugs found by tests and fixed: chunk overlap was zero with paragraph units; `char(64)` vs entity type mismatch;
JWT placeholder secret accepted; recovery SQL parameter typing; relative `../storage` path binding; Qdrant payload
indexes never created on Windows (MAX_PATH) and not repaired on retry.

## 2026-11-30: Phase 2 foundation
| Suite | Command | Result |
|---|---|---|
| Backend | `mvn verify` (backend/) | 3 passed, 0 failed |
| AI service | `.venv\Scripts\python.exe -m pytest` (ai-service/) | 5 passed, 1 deprecation warning (Starlette TestClient/httpx) |
| Frontend | `npm run lint`, `npm run typecheck`, `npm run build` | all clean |
| Integration (manual, scripted) | `scripts/start-nexus.ps1` + HTTP checks | proxy → backend 200; AI token 401/401/200; loopback binding confirmed |
