# Nexus

**AI-powered personal knowledge and workflow platform.** Organise documents into workspaces and projects, let Nexus
extract and index them in the background, search them by meaning, and ask questions answered only from your own
sources, with citations to the exact document and page.

![Chat with cited answers](docs/screenshots/04-chat-citations.png)

## What works today (verified, see `docs/test-report.md`)
- Accounts: registration, login, logout, session restore on reload (rotating HttpOnly refresh cookie), lockout.
- Workspaces and projects with roles; other users cannot see or reach your data (tested at API and browser level).
- Uploads of PDF, DOCX, TXT and Markdown, with content-based validation, duplicate detection and safe downloads.
- Durable background processing: extraction → chunking → embeddings → indexing, with crash recovery, retries with
  backoff, a job monitor and manual retry/re-index.
- Semantic search (local embeddings, native Qdrant), re-authorized against PostgreSQL on every hit.
- Conversations: answers grounded in retrieved passages, validated citations, honest "not found" when evidence is
  missing. Default answer mode is **extractive** (quotes, free, offline); Claude can be enabled with your own API key.
- A responsive web UI covering the whole journey (Next.js 16).

## Architecture

```
Browser ─► Next.js (3000) ─/api proxy─► Spring Boot (8080) ─► PostgreSQL 18 (source of truth)
                                              │
                                              └─ service token ─► FastAPI AI service (8000) ─► Qdrant (6333, native)
                                                                    (extraction, chunking, local embeddings, answers)
```

| Part | Tech | Role |
|---|---|---|
| `backend/` | Java 21, Spring Boot 4.2, JPA, Flyway, Spring Security | The only public API; owns users, permissions, data, the job queue |
| `ai-service/` | Python 3.14, FastAPI, pypdf, python-docx, fastembed (ONNX) | Internal AI work; never makes authorization decisions |
| `frontend/` | Next.js 16, React 19, TypeScript, Tailwind 4 | The web app |
| Qdrant | native Windows binary | Vectors + filter ids only (rebuildable from PostgreSQL) |

Read more: [setup walkthrough](docs/SETUP.md) · [architecture](docs/ARCHITECTURE.md) · [database](docs/DATABASE.md) ·
[security](docs/SECURITY.md) · [API](docs/API.md) · [decisions (ADRs)](docs/adr/) · [status](docs/PROJECT_STATUS.md) ·
[troubleshooting](docs/troubleshooting.md) · [portfolio notes](docs/PORTFOLIO.md) · [changelog](CHANGELOG.md)

## Prerequisites (Windows 11, 8 GB RAM is enough)
JDK 21, Maven 3.9, Node 22, Python 3.14 (official CPython; always use its full path), PostgreSQL 18 (native service).
No Docker needed. A fresh clone takes about 10 minutes to set up and test; [docs/SETUP.md](docs/SETUP.md) walks
through it step by step with timings and what each step should print.

## First-time setup (PowerShell, repo root)

```powershell
Copy-Item .env.example .env                       # then fill in secrets locally (see comments in the file)
.\scripts\setup-database.ps1                      # creates database `nexus` + least-privilege role (asks for the postgres password)
& "$env:LOCALAPPDATA\Programs\Python\Python314\python.exe" -m venv ai-service\.venv
ai-service\.venv\Scripts\python.exe -m pip install -r ai-service\requirements.txt
.\scripts\install-qdrant.ps1                      # native Qdrant, checksum-verified
npm --prefix frontend ci
.\scripts\check-environment.ps1
```

## Run

```powershell
.\scripts\start-nexus.ps1                 # Qdrant, AI service, backend, frontend (dev); waits for health checks
.\scripts\start-nexus.ps1 -Only qdrant,ai,backend   # start only what you need (RAM)
.\scripts\stop-nexus.ps1
```
Open http://127.0.0.1:3000. The first document embeds slowly (~20 s) while the model downloads/loads once.

## Observability (optional)

Metrics, logs and traces of both services in Prometheus, Loki and Tempo, with four Grafana dashboards and tested
alert rules; native binaries, no Docker ([docs/OBSERVABILITY.md](docs/OBSERVABILITY.md), ADR-0012).

```powershell
.\scripts\install-observability.ps1      # once; set NEXUS_GRAFANA_ADMIN_PASSWORD in .env
.\scripts\start-observability.ps1        # Prometheus, Loki, Alloy, Grafana → http://127.0.0.1:3001
.\scripts\stop-observability.ps1
```

CI/CD (GitHub Actions: tests, config validation, images to GHCR): [docs/CI_CD.md](docs/CI_CD.md).

## Test

```powershell
cd backend;    mvn verify                                   # 16 unit + 81 integration tests (embedded PostgreSQL)
cd ai-service; .venv\Scripts\python.exe -m pytest           # 55 tests
cd frontend;   npm test; npm run lint; npm run typecheck; npm run build   # 13 unit tests + static checks
# With the stack running (frontend as production server: npm run build && npm start):
cd frontend;   npm run test:e2e                             # browser journeys in Edge (Playwright)
ai-service\.venv\Scripts\python.exe scripts\e2e_live.py     # API-level live check of the whole stack
```

## Optional: PostgreSQL and Qdrant in Docker
`infra/docker-compose.yml` runs the same pinned PostgreSQL 18 and Qdrant 1.20.2, bound to 127.0.0.1, and creates the
same least-privilege database role as `setup-database.ps1`, for machines where Docker's RAM cost is acceptable.
The other three services still run on the host (the start scripts are PowerShell; other OSes are untested).

Add `NEXUS_POSTGRES_SUPERUSER_PASSWORD=<random>` to `.env` (the container's superuser; compose refuses to start
without it), then:

```powershell
docker compose --env-file .env -f infra/docker-compose.yml up -d
```

