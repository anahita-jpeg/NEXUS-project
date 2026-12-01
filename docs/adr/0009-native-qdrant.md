# ADR-0009: Native Qdrant binary, storage outside OneDrive

**Status:** Accepted (2026-11-30)

## Context
Qdrant is the vector store. The usual setup is a Docker container, but Docker Desktop's WSL2 VM costs ~1.5 GB of RAM,
on a laptop that often has ~1 GB free.

## Decision
- Run the official **native Windows release** (v1.20.2), installed by `scripts/install-qdrant.ps1`, which pins the
  version and the release asset's SHA-256 and refuses mismatched downloads.
- Bind to `127.0.0.1`, disable telemetry, configure via `QDRANT__*` environment variables in `start-nexus.ps1`.
- Store data in `%LOCALAPPDATA%\Nexus\qdrant`, **not** in the repository.
- Talk to it over REST with httpx from the AI service (no qdrant-client/gRPC dependency).

## Why storage moved out of the repo (found during the live test)
Payload-index creation failed with `os error 3 (path not found)`: the deep OneDrive path plus Qdrant's nested segment
paths exceeded Windows' 260-character MAX_PATH. Separately, OneDrive syncing live database files risks corrupting them.
The AI service now verifies the payload indexes on every first use and repairs missing ones (regression-tested).

## Measurements
Native Qdrant with a small collection: **~48 MB** working set (vs ~1.5 GB for Docker Desktop + container).

## Consequences
+ Large RAM saving; no Docker needed for development at all.
− Windows-specific start-up; for Linux/cloud deployment the official Docker image is the natural choice:
  `infra/docker-compose.yml` runs the same pinned version (added in Phase 14).
− Qdrant data is not backed up by OneDrive. It can always be rebuilt from PostgreSQL by re-indexing.
