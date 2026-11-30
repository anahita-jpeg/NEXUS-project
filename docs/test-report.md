# Test report

Running log of test executions at each checkpoint (newest first).

## 2026-11-30: Phase 2 foundation
| Suite | Command | Result |
|---|---|---|
| Backend | `mvn verify` (backend/) | 3 passed, 0 failed |
| AI service | `.venv\Scripts\python.exe -m pytest` (ai-service/) | 5 passed, 1 deprecation warning (Starlette TestClient/httpx) |
| Frontend | `npm run lint`, `npm run typecheck`, `npm run build` | all clean |
| Integration (manual, scripted) | `scripts/start-nexus.ps1` + HTTP checks | proxy → backend 200; AI token 401/401/200; loopback binding confirmed |
