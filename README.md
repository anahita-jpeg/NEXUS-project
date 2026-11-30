# Nexus

**AI-powered personal knowledge and workflow platform.** Upload documents into workspaces and projects,
let Nexus extract and index them, search them by meaning, and ask questions that are answered with
citations to your own sources.

> **Current state:** Phase 2 (foundation) complete. The three services build, start, pass their tests and
> talk to each other. Authentication, documents, search and RAG are *not implemented yet*. See
> [`docs/PROJECT_STATUS.md`](docs/PROJECT_STATUS.md) for exactly what is verified.

## Architecture at a glance

```
Browser ──► Next.js (3000) ──/api proxy──► Spring Boot (8080) ──► PostgreSQL 18 (5432, source of truth)
                                                  │
                                                  └─ service token ─► FastAPI AI service (8000) ──► Qdrant / LLM API (later phases)
```

* **backend/**: Java 21, Spring Boot 4.2, modular monolith (`dev.nexus.*`). The only public API and the only authority on permissions.
* **ai-service/**: Python 3.14, FastAPI. Internal only (loopback + service token): extraction, chunking, embeddings, RAG.
* **frontend/**: Next.js 16, React 19, TypeScript, Tailwind 4.
* **docs/**: [architecture](docs/ARCHITECTURE.md), [database](docs/DATABASE.md), [security](docs/SECURITY.md),
  [API](docs/API.md), [ADRs](docs/adr/), [troubleshooting](docs/troubleshooting.md).

## Prerequisites (Windows 11)

| Tool | Version used |
|---|---|
| JDK | Temurin 21 (`JAVA_HOME` set) |
| Maven | 3.9.x |
| Node.js / npm | 22.x / 11.x |
| Python | 3.14 (official CPython; **use its full path**, see below) |
| PostgreSQL | 18, native Windows service on 5432 (needed from Phase 3) |
| Docker Desktop | only from Phase 9 (Qdrant); keep it closed otherwise |

## First-time setup (PowerShell, from the repository root)

```powershell
# 1. Configuration: copy the template, then edit .env locally (never commit it)
Copy-Item .env.example .env
#    Generate a service token and paste it into NEXUS_AI_SERVICE_TOKEN:
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)

# 2. AI service venv: use the official Python explicitly (`python` on PATH may be MSYS2)
& "$env:LOCALAPPDATA\Programs\Python\Python314\python.exe" -m venv ai-service\.venv
ai-service\.venv\Scripts\python.exe -m pip install -r ai-service\requirements.txt

# 3. Frontend dependencies
npm --prefix frontend ci

# 4. Check everything
.\scripts\check-environment.ps1
```

## Run

```powershell
.\scripts\start-nexus.ps1                    # backend + AI service + frontend; waits for health checks
.\scripts\start-nexus.ps1 -Only backend,ai   # start only what you need (saves RAM)
.\scripts\stop-nexus.ps1
```

Then open http://127.0.0.1:3000 (it shows live backend connectivity) or the API docs at
http://127.0.0.1:8080/swagger-ui.html. Logs go to `logs/`.

## Test

```powershell
cd backend;    mvn verify                                  # Spring context + HTTP smoke tests
cd ai-service; .venv\Scripts\python.exe -m pytest          # service-token boundary tests
cd frontend;   npm run lint; npm run typecheck; npm run build
```

Manual API calls: open `docs/http/foundation.http` in VS Code with the REST Client extension.
