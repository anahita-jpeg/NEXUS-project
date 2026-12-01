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
| `mvn verify`: "Unable to rename … nexus-backend-*.jar" | The running backend holds its jar open (Windows file lock) | `.\scripts\stop-nexus.ps1 -Only backend`, then build |
| Frontend stuck on "Loading…" after a rebuild | An old `next start` still owns port 3000 and serves the previous build's HTML (its JS chunks no longer exist) | Stop the process listening on 3000 (`check-ports.ps1` shows the pid), then `npm start` |
| Upload > 10 MB fails with 500 only through the UI | Next.js proxy body limit (default 10 MB) | Already set: `experimental.proxyClientMaxBodySize: "22mb"` in `next.config.ts` |
| Logged out after a quick reload | (fixed) refresh-token reuse detection; now a 30 s grace period for rotated tokens | Update to V7+ |
| `java`/`javac` "illegal character '﻿'" | A file written by PowerShell with a UTF-8 BOM | Write with `New-Object Text.UTF8Encoding($false)` or an editor |
| Qdrant payload index creation fails with "os error 3" | Storage path too long for Windows MAX_PATH (deep OneDrive path) | Storage now defaults to `%LOCALAPPDATA%\Nexus\qdrant`; the AI service repairs missing indexes |
| Playwright: `getByLabel` matches two fields | Next.js 16 keeps visited routes mounted but hidden (`<Activity>`) | Use `field()` from `e2e/helpers.ts` (visible elements only) |
| `mvn verify` output shows `ERROR: duplicate key value violates unique constraint` | Tests deliberately provoke duplicate e-mails/jobs; embedded PostgreSQL logs them | Nothing to fix: look at the build result (`BUILD SUCCESS` / exit code 0) |
| `npm ci` warns `eslint@9.39.5 … no longer supported` | eslint 9 reached end of support | Harmless; lint still runs. Upgrade to eslint 10 together with `eslint-config-next` when it supports it |
