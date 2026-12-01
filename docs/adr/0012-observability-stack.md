# ADR-0012: Observability with Prometheus, Loki, Tempo and Grafana, run natively; light CI/CD

**Status:** Accepted (2026-12-01)

## Context
Nexus had health and info endpoints and plain-text logs with a request id. Diagnosing a slow answer or a stuck upload
meant reading two log files side by side. The project is a portfolio piece, so observability should be
production-grade in design, but it must run on the same 8 GB Windows laptop (~1 GB free with the application up),
without Docker Desktop (ADR-0009: its VM alone costs ~1.5 GB).

## Decision
1. **Signals and tools:** metrics in Prometheus (pull), logs in Loki (shipped by Grafana Alloy from JSON files),
   traces in Tempo (OTLP), all shown and cross-linked in Grafana. All open source, all vendor-neutral formats
   (Prometheus exposition, OTLP, W3C Trace Context, ECS JSON logs).
2. **Instrumentation:** backend via Spring Boot Actuator + Micrometer (Prometheus registry) and Micrometer Tracing
   with the OpenTelemetry bridge; AI service via `prometheus-client` and the OpenTelemetry SDK (FastAPI + httpx).
   Custom metrics for the parts only Nexus knows: the job queue and the RAG pipeline.
3. **Actuator on a separate loopback management port (8081)**; probes `/livez` `/readyz` stay on the app port.
4. **Run natively on Windows** from pinned, checksum-verified official binaries (`install-observability.ps1`),
   started and stopped independently of the application. The same configuration files run on Linux through
   `infra/observability/docker-compose.yml` with host networking.
5. **Bounded cost:** retention 7 d / 1 GB (Prometheus), 3 d (Loki), 2 d (Tempo); `GOMEMLIMIT` per process; Tempo and
   postgres_exporter optional; span export off unless enabled.
6. **No Alertmanager locally**; alert rules with unit tests and runbooks.
7. **CI/CD in GitHub Actions**: one CI workflow (tests, config validation, image builds) reused as the gate of a
   publish workflow that pushes images to GHCR. No deployment.

## Alternatives considered
- **Docker Compose on Windows:** simplest to describe, but ~1.5 GB for Docker Desktop on a machine with ~1 GB free.
  Kept for Linux, where it is cheap.
- **OpenTelemetry Collector instead of Alloy:** comparable; Alloy is Grafana's distribution of it with native Loki
  components and a Windows build, one process for log shipping.
- **Elastic / OpenSearch stack:** heavier (JVM, multi-GB heap) and overlapping with what Prometheus + Loki do here.
- **Pushing metrics via OTLP:** possible, but pull + `/metrics` is simpler to debug (curl it) and needs no agent.
- **A hosted backend (Grafana Cloud free tier):** would send data off the machine and need an account; rejected for
  a local-first, offline-capable project.

## Consequences
+ One request can be followed across both services: log line → trace → all log lines of that trace.
+ Alerts and dashboards are code, tested in CI (`promtool test rules`, config validation).
+ The application is unaffected when monitoring is off (no exporter warnings, no log file unless configured).
− More moving parts and ports (see `scripts/check-ports.ps1`); Windows-specific start scripts.
− Frontend (browser/Next.js) is not traced.
− The frontend image bakes the backend URL in at build time (Next.js rewrites), see `docs/CI_CD.md`.
