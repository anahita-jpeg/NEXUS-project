# Troubleshooting

## Environment facts (this machine)
* `python` on PATH is **MSYS2 Python 3.12** (`C:\msys64\mingw64\bin`). The project uses the official 3.14 at
  `%LOCALAPPDATA%\Programs\Python\Python314\python.exe`, only through `ai-service\.venv`. Always run
  `ai-service\.venv\Scripts\python.exe ...` rather than bare `python`/`pip`.
* `psql` is not on PATH: use `& "C:\Program Files\PostgreSQL\18\bin\psql.exe"`.
* `gh` (GitHub CLI) is not installed; pushes use Git Credential Manager (`credential.helper=manager`).

## Symptoms and fixes
| Symptom | Cause | Fix |
|---|---|---|
| `start-nexus.ps1`: "Missing .env" | No local config | `Copy-Item .env.example .env`, then fill in values |
| AI service exits at start with a validation error on `NEXUS_AI_SERVICE_TOKEN` | Token missing or shorter than 32 chars | Generate one (README step 1) |
| AI `/v1/*` returns 401 | Backend/REST client token differs from `.env` | Use the same value everywhere |
| Port already in use | Previous run still alive | `.\scripts\stop-nexus.ps1`, then `.\scripts\check-ports.ps1` |
| Frontend page: "Backend unreachable" | Backend not started or still booting | `.\scripts\start-nexus.ps1 -Only backend`; see `logs\backend.log` |
| Next.js warns about `turbopack.root` / lockfiles | Stray `C:\Users\bhalm\package-lock.json` | Already pinned in `next.config.ts` |
| PowerShell shows `NativeCommandError` for java/mvn/npm output | Windows PowerShell 5.1 wraps stderr lines as errors | Check the real exit code (`$LASTEXITCODE`), not the red text |
| Laptop slows down / swaps | Too many services + browser tabs | Start only what you need (`-Only`), close Docker Desktop, close tabs |
