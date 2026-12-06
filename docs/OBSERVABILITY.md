# Observability

Nexus produces the three signals: **metrics** (Prometheus), **logs** (Loki) and **traces** (Tempo). Grafana shows all
three and links them: a log line opens its trace, and a trace opens the log lines of both services written while it
ran. Decision record: [ADR-0012](adr/0012-observability-stack.md). CI/CD: [CI_CD.md](CI_CD.md).

```
 browser ─▶ Next.js ─▶ Spring Boot backend ──traceparent──▶ FastAPI AI service ─▶ Qdrant
                         │  :8080 API, /livez, /readyz        │  :8000 API, /health
                         │  :8081 Actuator (loopback)         │  /metrics
                         │  logs/backend.json (ECS)           │  logs/ai-service.json (ECS)
                         ▼                                    ▼
   Prometheus :9090 ◀── scrape every 15 s ──────────────────────┘ (+ Qdrant, postgres_exporter, the stack itself)
   Alloy :12345 ── tails logs/*.json ──▶ Loki :3100
   both services ── OTLP/HTTP :4318 (only if NEXUS_TRACING_EXPORT_ENABLED=true) ──▶ Tempo :3200
   Grafana :3001 ── reads Prometheus, Loki, Tempo; 4 provisioned dashboards
```

Everything listens on **127.0.0.1** only. Nothing here is required for Nexus to run: the application behaves the same
whether the monitoring stack is up, down or not installed.

## Running it (Windows, native)

```powershell
.\scripts\install-observability.ps1          # once: pinned, SHA-256-verified binaries into tools\ (git-ignored)
# .env: set NEXUS_GRAFANA_ADMIN_PASSWORD (12+ chars; see .env.example)
.\scripts\start-observability.ps1            # Prometheus, Loki, Alloy, Grafana
.\scripts\start-observability.ps1 -Only tempo                # + traces (optional, ~150 MB)
.\scripts\start-observability.ps1 -Only postgres-exporter    # + PostgreSQL metrics (optional, see below)
.\scripts\stop-observability.ps1             # stops only what it started; data is kept
```

To get **logs and traces from the application**, it must be (re)started by `scripts\start-nexus.ps1`, which sets
`NEXUS_LOG_FILE=logs\backend.json` and `NEXUS_AI_LOG_FILE=logs\ai-service.json`. Span export is opt-in: add
`NEXUS_TRACING_EXPORT_ENABLED=true` to `.env` when Tempo runs. Metrics need nothing: Prometheus pulls them.

Open Grafana at http://127.0.0.1:3001 (user `admin`). The admin password is applied when Grafana creates its
database on the first start; to change it later use `tools\grafana\bin\grafana.exe cli admin reset-admin-password`.

On **Linux**, the same configuration runs in containers: `infra/observability/docker-compose.yml` (host networking,
so the loopback targets are identical; profiles `tempo` and `postgres` for the optional parts).

| Component | Version | Port(s) | Data (outside OneDrive) | Retention | GOMEMLIMIT |
|---|---|---|---|---|---|
| Prometheus | 3.16.0 | 9090 | `%LOCALAPPDATA%\Nexus\prometheus` | 7 days or 1 GB | 256 MiB |
| Loki | 3.7.11 | 3100, 9096 | `%LOCALAPPDATA%\Nexus\loki` | 3 days | 200 MiB |
| Alloy | 1.22.0 | 12345 | `%LOCALAPPDATA%\Nexus\alloy` (read positions, WAL) | n/a | 128 MiB |
| Grafana | 13.3.2 | 3001 | `%LOCALAPPDATA%\Nexus\grafana` | n/a | 200 MiB |
| Tempo (optional) | 3.1.1 | 3200, 4317, 4318, 9097 | `%LOCALAPPDATA%\Nexus\tempo` | 2 days | 200 MiB |
| postgres_exporter (optional) | 0.21.1 | 9187 | none | n/a | 64 MiB |

The data root can be moved with `NEXUS_OBSERVABILITY_DATA`. Application JSON logs are capped at 50 MB per service
(10 MB files, rotated). Measured RAM: see [Verification status](#verification-status).

## Security

- **Actuator is on its own port, 8081, bound to 127.0.0.1** (`management.server.*`). Only `health`, `info` and
  `prometheus` are exposed; the `/actuator` index page is disabled. `env`, `heapdump`, `configprops`, `beans`,
  `loggers`, `mappings`, `threaddump`, `metrics` and `shutdown` are not exposed at all, and Spring Security would
  still answer 401 to an anonymous caller (two layers; `FoundationSmokeIT` asserts both for each of these paths).
- The application port 8080 serves **no** Actuator path. Kubernetes-style probes `/livez` and `/readyz` are there,
  anonymous, and return only `{"status":"UP"}` (no component details).
- `/actuator/prometheus` and the AI service's `/metrics` are anonymous, like `/health`: both are loopback-only and
  carry no secrets, ids or user input. **Label cardinality is bounded by construction**: HTTP metrics use the route
  TEMPLATE (`/v1/vectors/documents/{document_id}`), every other label is a small fixed enum, and per-request ids
  (`traceId`, `requestId`) go to Loki *structured metadata*, never to labels. Tests assert the template labels.
- The monitoring processes receive only the settings they need: `start-observability.ps1` reads
  `NEXUS_GRAFANA_ADMIN_PASSWORD` and `NEXUS_DB_MONITOR_*` from `.env`, never the JWT secret or the app's DB password.
- Grafana: no sign-up, no anonymous access, no analytics, update checks or news feed. Loki, Tempo, Alloy and Grafana
  usage reporting is disabled.
- The AI service only logs an incoming `X-Request-Id` if it matches `[A-Za-z0-9._:-]{1,100}` (no log forging).
- In containers (Dockerfiles) the processes listen on all interfaces of the container; publish **only** 8080/3000,
  never 8081 or 8000.

## Metrics

### Backend (`/actuator/prometheus` on :8081)
Standard Spring Boot / Micrometer: `http_server_requests_seconds_*` (histogram; labels method, uri template,
status, outcome), `http_client_requests_seconds_*` (calls to the AI service, by uri template), `jvm_*`,
`process_*`, `hikaricp_*` (incl. acquire-time histogram), `executor_*`. Every series has `application="nexus-backend"`.

Nexus-specific (`ProcessingMetrics`):

| Metric | Labels | Meaning |
|---|---|---|
| `nexus_processing_job_duration_seconds` (histogram) | `outcome` = succeeded, retried, failed, abandoned | One observation per finished job run |
| `nexus_processing_jobs_recovered_total` | `result` = requeued, failed | Jobs taken back after a lease expired (crash/restart/hang) |
| `nexus_processing_queue_jobs` | `state` = queued, due, running | Queue depth (`due` = claimable now; `queued` includes backoff) |
| `nexus_processing_queue_oldest_due_age_seconds` | | How long the oldest claimable job has waited: "is the worker keeping up?" |
| `nexus_processing_workers_busy` / `_capacity` | | Worker slots in use on this instance |

Queue gauges read PostgreSQL through one aggregate query, cached for 5 s, so a scrape costs at most one query.
All series exist (at 0) from start-up, so alerts and dashboards never see "no data" before the first event.

### AI service (`/metrics` on :8000)
| Metric | Labels |
|---|---|
| `nexus_ai_http_requests_total`, `nexus_ai_http_request_duration_seconds`, `nexus_ai_http_requests_in_progress` | method, route (template or `unmatched`), status |
| `nexus_ai_embedding_duration_seconds`, `nexus_ai_embedded_texts_total` | kind = document, query |
| `nexus_ai_vector_search_duration_seconds`, `nexus_ai_search_hits` | |
| `nexus_ai_answers_total` | provider, outcome = grounded, ungrounded, no_context, insufficient |
| `nexus_ai_answer_duration_seconds` | provider |
| `nexus_ai_extractions_total` | file_type, outcome = ok, rejected |
| `nexus_ai_dependency_errors_total` | dependency = qdrant, llm |
| `process_*`, `python_*` | (on Windows from psutil, because prometheus_client's collector reads Linux `/proc`) |

### Recording rules (`prometheus/rules/nexus-recording.yml`)
`nexus:http_requests:rate5m` (by job, status_class), `nexus:http_request_errors:ratio_rate5m`,
`nexus:http_request_duration_seconds:p95_5m` (interactive requests: probes, scrapes, asking a question and uploads
excluded), `nexus:processing_jobs:rate15m`, `nexus:processing_job_duration_seconds:p95_15m`.

## Logs

Both services write one JSON object per line in the **Elastic Common Schema shape Spring Boot uses**
(`logging.structured.format.file: ecs`): `@timestamp`, `log.level`, `log.logger`, `process.*`, `service.name`,
`service.version`, `service.environment`, `message`, `error.*`, plus `traceId`, `spanId` and `requestId` at the top
level. The console output stays plain text. No JSON file is written unless the variable is set
(`LoggingConfigurationTest`, `test_no_log_file_when_nexus_ai_log_file_is_empty`), so tests and ad-hoc runs are
unaffected.

Alloy (`alloy/config.alloy`) tails exactly `logs/backend.json` and `logs/ai-service.json`, normalises the level
(`WARNING` → `warn`), uses the event's own timestamp, and sends them to Loki with labels `job="nexus"`,
`service_name`, `level`, `environment`. Useful queries:

```logql
{job="nexus", level=~"warn|error"}                         # problems in both services
{job="nexus"} | traceId="4bf92f3577b34da6a3ce929d0e0e4736"   # everything one request did, in both services
{job="nexus"} | requestId="..."                            # same, by the X-Request-Id shown in the API error body
```

## Traces

- The backend uses Micrometer Tracing with the OpenTelemetry bridge (`spring-boot-starter-opentelemetry`): every HTTP
  request gets a server span, and calls through the auto-configured `RestClient.Builder` (`AiServiceClient`) carry a
  W3C `traceparent` header. `ObservabilityIT` proves the trace id that arrives at the backend is the one the AI
  service receives.
- The AI service uses the OpenTelemetry SDK with the FastAPI and httpx instrumentations: it continues the
  backend's trace (parent-based sampling), and Qdrant calls are child spans. `/health` and `/metrics` are not traced.
- Trace ids are always created and written to the logs; spans are only **exported** when
  `NEXUS_TRACING_EXPORT_ENABLED=true` (OTLP/HTTP to `NEXUS_OTLP_TRACES_ENDPOINT`, default `127.0.0.1:4318`).
- Sampling: `NEXUS_TRACING_SAMPLING_PROBABILITY` (default 1.0, every request; lower it under real traffic).
- **Spring Boot 4 pitfall (guarded by a test):** do not switch tracing off with the global
  `management.tracing.export.enabled=false`. In Boot 4.2 that flag also removes the W3C propagator beans, so
  `traceparent` silently stops being sent. Nexus switches off only the OTLP exporter
  (`management.tracing.export.otlp.enabled`).
- The browser/Next.js layer is not traced (out of scope): traces start at the backend.

## Dashboards (`grafana/dashboards`, provisioned into the "Nexus" folder)

| Dashboard | Answers |
|---|---|
| **Nexus overview** (home) | Is everything up? Traffic, 5xx ratio, p95 latency of both services, queue age, firing alerts, recent warnings/errors |
| **Nexus backend** | Per-endpoint rate and p95, status codes, AI-service call latency, heap/GC/threads/CPU, Hikari pool |
| **Nexus AI service** | Per-route rate/p95, embedding and vector-search latency, answer outcomes, hits per search, dependency errors, RSS |
| **Nexus document processing** | Due / waiting / running jobs, slot usage, oldest waiting job, outcomes, p50/p95 duration, recoveries, worker log |

Dashboards are code (`allowUiUpdates: false`): change the JSON in the repository. CI checks every query parses.

## Alerting

There is deliberately **no Alertmanager** locally: nobody would receive a page on a laptop. Rules are evaluated by
Prometheus (http://127.0.0.1:9090/alerts) and listed on the overview dashboard. Adding Alertmanager later only needs
an `alerting:` block in `prometheus.yml`. Every rule has unit tests (`prometheus/tests/nexus-alerts.test.yml`,
`promtool test rules`, also run in CI).

### Runbook: NexusServiceDown
Backend or AI service not scraped for 1 minute. `.\scripts\check-ports.ps1`; look at `logs\backend.err.log` /
`logs\ai.err.log`. Backend: note that Actuator is on **8081** — if 8080 answers but 8081 does not, the management port
is taken by something else (`NEXUS_MANAGEMENT_PORT`). Restart with `start-nexus.ps1 -Only backend` (or `-Only ai`).

### Runbook: NexusVectorStoreDown
Qdrant down. Search and answers fail with 503; uploads stay queued and are retried with backoff. Start it with
`start-nexus.ps1 -Only qdrant`; data in `%LOCALAPPDATA%\Nexus\qdrant` is preserved (and can be rebuilt by re-indexing).

### Runbook: NexusHighErrorRate
More than 5 % 5xx for 5 minutes (with real traffic). Open the overview's warning/error log panel, pick a line,
"Open trace in Tempo". 503 from the backend usually means the AI service or Qdrant is down (see their alerts).

### Runbook: NexusSlowRequests
p95 of interactive requests above 2 s for 10 minutes. Backend dashboard → "p95 latency by endpoint" to find the
endpoint; check heap/GC (pauses) and the Hikari acquire time (pool contention). AI dashboard → embedding time (CPU
contention with indexing).

### Runbook: NexusProcessingBacklog
A claimable job has waited over 5 minutes. Is the worker running (`nexus_processing_workers_busy` vs capacity)? If
all slots are busy with long jobs, the queue simply needs time (or more `NEXUS_PROCESSING_CONCURRENCY`). If no slot is
busy, check the backend log for "Processing poll failed" (database problems).

### Runbook: NexusProcessingFailures
Three or more documents failed permanently in 15 minutes. The document status/`last_error` (Jobs tab in the UI, or
`GET /api/v1/documents/{id}/jobs`) says why: bad input (no text, corrupt PDF) is expected; "retries exhausted" points
to the AI service or Qdrant being down for longer than the retry window.

### Runbook: NexusJobsRecoveredAfterLeaseExpiry
Informational. Expected once after an unclean backend restart. Repeated recoveries mean a job runs longer than its
lease (`nexus.processing.lease`): look at job duration p95 on the processing dashboard.

### Runbook: NexusJvmHeapPressure
Heap above 90 % of `-Xmx` (384 MB locally) for 10 minutes. Check for large uploads in progress; raise `-Xmx` in
`start-nexus.ps1` if the machine has RAM; otherwise reduce processing concurrency.

### Runbook: NexusDatabasePoolExhausted
Threads waiting for a database connection for 2 minutes. Usually long-running transactions or a slow database. Check
PostgreSQL (`pg_stat_activity`, or the postgres_exporter metrics) and the Hikari panel.

### Runbook: NexusAiDependencyErrors
The AI service's calls to Qdrant or the LLM fail repeatedly. Qdrant: see NexusVectorStoreDown. LLM (only with
`NEXUS_LLM_PROVIDER=anthropic`): rate limits or an invalid key; the extractive provider has no external dependency.

## PostgreSQL metrics (optional)

`postgres_exporter` needs its own least-privilege role (never the application role). Once, as the PostgreSQL
superuser:

```sql
CREATE ROLE nexus_monitor WITH LOGIN PASSWORD '<random>' CONNECTION LIMIT 3;
GRANT pg_monitor TO nexus_monitor;
GRANT CONNECT ON DATABASE nexus TO nexus_monitor;
```

Then add `NEXUS_DB_MONITOR_USER=nexus_monitor` and `NEXUS_DB_MONITOR_PASSWORD=<random>` to `.env` and start
`-Only postgres-exporter`.

## Verification status

| What | How | Result |
|---|---|---|
| Actuator exposure, probes, port separation, 401/404 for sensitive endpoints | `FoundationSmokeIT` (17 tests) | ✅ |
| Trace propagation backend → AI service, uri-template labels, no exporter when disabled, processing metrics | `ObservabilityIT`, `ProcessingIT` | ✅ |
| JSON log file only when configured | `LoggingConfigurationTest`, pytest `test_telemetry.py` | ✅ |
| AI service metrics, trace continuation, ECS log shape, request-id validation | pytest `test_telemetry.py` (13) | ✅ |
| Prometheus config, 15 rules, rule unit tests; 48 dashboard queries parse | `promtool` 3.16.0 | ✅ |
| Loki, Tempo, Alloy configurations | each binary's own verify/validate command | ✅ |
| Compose file | `docker compose config` | ✅ (not started) |
| **Live, application side** (2026-12-06): `127.0.0.1:8081/actuator/prometheus` and AI `/metrics` answer 200, `logs/backend.json` and `logs/ai-service.json` are written, upload → processing → search → cited answer works on the instrumented build | `start-nexus.ps1` + API calls | ✅ |
| **Live, monitoring stack**: Grafana provisioning, Prometheus/Loki/Tempo receiving data, RAM measurements | `start-observability.ps1` | ⏳ pending (only ~0.4 GB RAM was free with the application running) |
