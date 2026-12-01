# Fresh-setup walkthrough

How to go from `git clone` to a working, tested Nexus on Windows 11. Every step below was run on a **fresh clone**
on 2026-12-01 (8 GB laptop, ~1–2 GB RAM free, clone outside OneDrive). The timings are from that run.

## 0. Prerequisites (install once)
| Tool | Version used | Check |
|---|---|---|
| JDK | Temurin 21 | `java -version` |
| Maven | 3.9.x | `mvn -v` |
| Node / npm | 22.x / 11.x | `node -v` |
| Python | **official CPython 3.14** (not MSYS2/Store builds) | `& "$env:LOCALAPPDATA\Programs\Python\Python314\python.exe" --version` |
| PostgreSQL | 18, running as a Windows service on 5432 | `pg_isready` (in `C:\Program Files\PostgreSQL\18\bin`) |
| Git | any recent | `git --version` |

Docker is **not** needed. Clone somewhere with a short path, ideally outside OneDrive (see troubleshooting).

## 1. Configuration (2 min)
```powershell
git clone https://github.com/anahita-jpeg/NEXUS-project.git; cd NEXUS-project
Copy-Item .env.example .env
```
Fill in `.env`: generate `NEXUS_JWT_SECRET` and `NEXUS_AI_SERVICE_TOKEN` with the command at the top of the file.
Leave `NEXUS_DB_PASSWORD` as is: the next step generates it.

## 2. Database (1 min, once per machine)
```powershell
.\scripts\setup-database.ps1     # asks for the postgres superuser password; never stores it
```
Expect `Connected as: nexus_app / nexus / superuser=false`. Tables are created by Flyway when the backend starts.

## 3. Dependencies (~3.5 min)
| Command | Measured | Notes |
|---|---|---|
| `& "$env:LOCALAPPDATA\Programs\Python\Python314\python.exe" -m venv ai-service\.venv` | 12 s | |
| `ai-service\.venv\Scripts\python.exe -m pip install -r ai-service\requirements.txt` | 124 s | a "new pip available" notice is harmless |
| `npm --prefix frontend ci` | 51 s | npm warns that eslint 9 is out of support; harmless (see "Known") |
| `.\scripts\install-qdrant.ps1` | 10 s | downloads Qdrant 1.20.2 and refuses it if the SHA-256 differs |
| `.\scripts\check-environment.ps1` | 6 s | every tool found, `.env present True`, ports 3000/6333/8000/8080 free |

## 4. Offline test suites (~2.5 min, no services needed)
| Command | Measured | Result |
|---|---|---|
| `cd ai-service; .venv\Scripts\python.exe -m pytest` | 14 s | 42 passed |
| `cd frontend; npm run lint; npm run typecheck` | 25 s | clean |
| `cd frontend; npm test` | 2 s | 13 passed |
| `cd frontend; npm run build` | 18 s | clean |
| `cd backend; mvn verify` | 91 s | 73 passed (12 unit + 61 integration, embedded PostgreSQL 18.7) |

The backend log shows `ERROR: duplicate key value violates unique constraint …` lines during `mvn verify`. They are
expected: tests deliberately provoke duplicate e-mails and duplicate jobs.

## 5. Start and check the live stack (~1 min)
```powershell
.\scripts\start-nexus.ps1 -Only qdrant,ai,backend     # 18 s until all three report UP
ai-service\.venv\Scripts\python.exe scripts\e2e_live.py
```
Measured: **24/24 checks passed** in 44 s (uploads, processing, semantic search, isolation, grounded answers,
deletion). The first run took 32 s to process three documents because the embedding model is downloaded and loaded
once (~65 MB into `ai-service\.models`); later runs take ~4 s.

Then the UI:
```powershell
.\scripts\start-nexus.ps1 -Only frontend    # dev server; http://127.0.0.1:3000
.\scripts\stop-nexus.ps1                    # stops everything
```

## 6. Browser tests (optional, ~2 min)
With the stack running and the frontend as a production server (`cd frontend; npm run build; npm start`):
```powershell
cd frontend; npm run test:e2e    # 5 journeys in the Edge already installed on Windows (no browser download)
```

## Total
About **6 minutes of commands** from clone to a fully tested backend, AI service and frontend, plus 1 minute for
the live check, on a machine that already has the prerequisites.

## Known (not blocking)
- `npm ci` warns that eslint 9.39 is no longer supported. Moving to eslint 10 is a separate upgrade that needs
  `eslint-config-next` support; lint passes as is.
- `infra/docker-compose.yml` is validated with `docker compose config` but was not started on this laptop (Docker
  Desktop's VM needs ~1.5 GB of RAM, more than was free). It is the documented alternative to steps 2 and 3's Qdrant
  install on machines with Docker.
- Problems and fixes: [troubleshooting.md](troubleshooting.md).
