# CI/CD

Deliberately light: GitHub Actions runs the same checks a developer runs locally, and publishes container images.
There is no deployment environment, so the images are the release artifact. Observability: [OBSERVABILITY.md](OBSERVABILITY.md).

## Workflows

| Workflow | Trigger | What it does |
|---|---|---|
| `.github/workflows/ci.yml` | every pull request; pushes to branches other than `main`; called by `publish.yml` | Five parallel jobs (below). Read-only token, no secrets. |
| `.github/workflows/publish.yml` | push to `main`; tags `v*.*.*` | Runs `ci.yml` as a gate, then builds and pushes three images to GHCR. |

### CI jobs
| Job | Checks |
|---|---|
| Backend | `mvn verify`: unit tests, ArchUnit module rules, integration tests against embedded PostgreSQL 18 (no Docker needed) |
| AI service | `pytest` on Python 3.14 (fake embedder; no model download, no network) |
| Frontend | `npm ci`, ESLint, `tsc --noEmit`, Vitest, `next build` |
| Observability config | `promtool check config` + `promtool test rules`; Loki `-verify-config`; Tempo `-config.verify`; `alloy validate`; dashboards are valid JSON with unique uids; `docker compose config`; **actionlint** on the workflows |
| Image builds | `docker build` of all three Dockerfiles, without pushing (proves they still build) |

Test reports are uploaded as an artifact when the backend job fails.

### Published images
`ghcr.io/<owner>/nexus-backend`, `nexus-ai-service`, `nexus-frontend`.

| Event | Tags |
|---|---|
| push to `main` | `main`, `sha-<short>` |
| tag `v1.2.3` | `1.2.3`, `1.2`, `latest`, `sha-<short>` |

Each image carries build provenance (`mode=max`) and an SBOM. Pushing uses only the built-in `GITHUB_TOKEN` with
`packages: write`, granted to the publishing job alone.

## Supply-chain choices
- Every third-party action is pinned to a **full commit SHA** (the version is in a comment), so a moved tag cannot
  change what runs. Upgrade by replacing SHA and comment together.
- `actions/checkout` runs with `persist-credentials: false`: no later step can reuse the token from `.git/config`.
- Workflow-level `permissions: contents: read`; nothing else unless a job needs it.
- Native tool downloads (`scripts/install-*.ps1`) are pinned by version **and** SHA-256.

## Images
| Image | Base | Notes |
|---|---|---|
| backend | `eclipse-temurin:21-jre-noble` | Layered jar (Spring Boot `jarmode=tools`), non-root uid 10001, `MaxRAMPercentage=75`, documents in volume `/data` |
| ai-service | `python:3.14-slim` | venv without test tools, non-root, one uvicorn worker; embedding model cached in volume `/models` (downloaded on first use) |
| frontend | `node:22.20.0-alpine` | Next.js `standalone` output, runs as `node` |

**Frontend caveat:** the `/api` proxy destination (`NEXUS_BACKEND_URL`) is a **build argument**, because Next.js
evaluates `rewrites()` at build time. The published image uses the default `http://127.0.0.1:8080` (backend in the
same pod / on the same host); another topology needs its own build (`--build-arg NEXUS_BACKEND_URL=...`).

Containers listen on all interfaces inside the container. Publish only the API/UI ports (8080, 3000); the backend's
management port 8081 and the AI service's 8000 belong on an internal network only.

## Running the checks locally
```powershell
cd backend; mvn verify
cd ai-service; .\.venv\Scripts\python -m pytest -q
cd frontend; npm run lint; npm run typecheck; npm test
tools\prometheus\promtool.exe test rules infra\observability\prometheus\tests\nexus-alerts.test.yml
```

## Not included (on purpose)
Deployment, environments and their secrets; dependency/container scanning (a natural next step: Dependabot or a
scanner job); signing images with cosign; branch protection (a repository setting, not a file).
