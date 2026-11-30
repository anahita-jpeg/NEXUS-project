# ADR-0006: Start fresh rather than import the earlier Nexus draft

**Status:** Accepted (2026-11-30)

## Context
Two earlier attempts exist outside this repository and were left untouched:
* `C:\Users\bhalm\OneDrive\Desktop\PERSONAL\nexus`: a generated multi-service draft (Spring Boot 3.3.5, RabbitMQ,
  Redis, MinIO, Prometheus/Grafana, a separate document worker). Its own `PROJECT_STATE.md` says the backend
  **was never compiled or run**.
* `C:\Users\bhalm\nexus-backend`: an empty Spring Initializr project (Boot 4.2.0).

## Decision
Do not copy code from either. Reuse only *ideas* that remain valid under the new constraints, credited where used:
mandatory retrieval filters, citations validated in code, deterministic vector ids, non-member → 404.

## Why
The draft's architecture contradicts the current requirements (no broker or Redis until justified, native PostgreSQL,
resource limits), its framework version is outdated, and code nobody has run would need line-by-line re-verification
anyway. Building incrementally with tests at each gate is faster and easier to explain.
