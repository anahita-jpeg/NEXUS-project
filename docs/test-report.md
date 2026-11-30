# Test report

Running log of test executions at each checkpoint (newest first).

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
