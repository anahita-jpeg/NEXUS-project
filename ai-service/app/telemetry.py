"""
Telemetry for the AI service: Prometheus metrics, OpenTelemetry traces and structured (JSON) logs.
See docs/OBSERVABILITY.md for the whole picture; this module is the Python half of it.

Metrics (GET /metrics, Prometheus text format):
  HTTP:   nexus_ai_http_requests_total{method,route,status}
          nexus_ai_http_request_duration_seconds{method,route}       histogram
          nexus_ai_http_requests_in_progress
  RAG:    nexus_ai_embedding_duration_seconds{kind}                  histogram (kind = document | query)
          nexus_ai_embedded_texts_total{kind}
          nexus_ai_vector_search_duration_seconds                    histogram
          nexus_ai_search_hits                                       histogram (hits per search)
          nexus_ai_answers_total{provider,outcome}                   outcome = grounded | ungrounded | no_context
                                                                              | insufficient
          nexus_ai_answer_duration_seconds{provider}                 histogram (generation only)
          nexus_ai_extractions_total{file_type,outcome}              outcome = ok | rejected
          nexus_ai_dependency_errors_total{dependency}               qdrant | llm
  Process: process_cpu_seconds_total, process_resident_memory_bytes, process_start_time_seconds, ...
          (prometheus_client's own process collector reads /proc and so works only on Linux; on Windows the same
          series are produced from psutil, so dashboards do not care where the service runs.)

  Cardinality: `route` is the route TEMPLATE ("/v1/vectors/documents/{document_id}"), never the concrete path, and
  any path that matches no route is reported as "unmatched". No label ever carries an id or user input.

Traces: FastAPI server spans continue the W3C `traceparent` the backend sends, so one trace spans both services;
  httpx client spans cover Qdrant (and the Anthropic SDK, when enabled). Spans are always CREATED (their ids go into
  the logs) but only EXPORTED, over OTLP/HTTP to Tempo, when NEXUS_TRACING_EXPORT_ENABLED=true.

Logs: when NEXUS_AI_LOG_FILE is set, a size-rotated file receives one JSON object per line, in the same Elastic Common
  Schema shape Spring Boot uses for the backend (log.level, log.logger, service.name, ...), with traceId, spanId and
  requestId at the top level, exactly like the backend's MDC keys. Grafana Alloy ships the file to Loki. The console
  stays plain text. With the variable unset (tests, ad-hoc runs) no file is written.
"""

from __future__ import annotations

import contextvars
import json
import logging
import logging.handlers
import re
import sys
import threading
import time
import traceback
from datetime import UTC, datetime
from pathlib import Path

from fastapi import FastAPI, Request, Response
from opentelemetry import trace
from opentelemetry.instrumentation.fastapi import FastAPIInstrumentor
from opentelemetry.instrumentation.httpx import HTTPXClientInstrumentor
from opentelemetry.sdk.resources import Resource
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from opentelemetry.sdk.trace.sampling import ParentBased, TraceIdRatioBased
from prometheus_client import (CONTENT_TYPE_LATEST, CollectorRegistry, Counter, Gauge, GCCollector, Histogram,
                               PlatformCollector, ProcessCollector, generate_latest)
from prometheus_client.core import CounterMetricFamily, GaugeMetricFamily
from prometheus_client.registry import Collector
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

from app.config import REPO_ENV_FILE


class TelemetrySettings(BaseSettings):
    """
    Kept apart from app.config.Settings on purpose: telemetry is configured at import time, before (and
    independently of) the service token, and none of these values is a secret.
    """
    model_config = SettingsConfigDict(env_file=REPO_ENV_FILE, env_file_encoding="utf-8", extra="ignore",
                                      populate_by_name=True)

    service_name: str = "nexus-ai-service"
    service_version: str = "1.0.0"
    environment: str = Field(default="local", alias="NEXUS_ENVIRONMENT")
    # Its own variable, not NEXUS_LOG_FILE: the backend reads that one, and two processes must not share a file.
    log_file: str = Field(default="", alias="NEXUS_AI_LOG_FILE")
    tracing_export_enabled: bool = Field(default=False, alias="NEXUS_TRACING_EXPORT_ENABLED")
    tracing_sampling_probability: float = Field(default=1.0, ge=0.0, le=1.0,
                                                alias="NEXUS_TRACING_SAMPLING_PROBABILITY")
    otlp_traces_endpoint: str = Field(default="http://127.0.0.1:4318/v1/traces", alias="NEXUS_OTLP_TRACES_ENDPOINT")


# --------------------------------------------------------------------------------------------------------------------
# Metrics
# --------------------------------------------------------------------------------------------------------------------

# A registry of our own (not prometheus_client's global one), so importing a library that registers metrics globally
# cannot change what /metrics exposes.
REGISTRY = CollectorRegistry(auto_describe=True)

# Latency buckets in seconds: 5 ms … 60 s. Embedding a large batch or a Claude answer can take tens of seconds.
_LATENCY_BUCKETS = (0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10, 20, 30, 60)

HTTP_REQUESTS = Counter("nexus_ai_http_requests", "HTTP requests handled, by route template and status code",
                        ["method", "route", "status"], registry=REGISTRY)
HTTP_DURATION = Histogram("nexus_ai_http_request_duration_seconds", "HTTP request latency by route template",
                          ["method", "route"], buckets=_LATENCY_BUCKETS, registry=REGISTRY)
HTTP_IN_PROGRESS = Gauge("nexus_ai_http_requests_in_progress", "HTTP requests being handled right now",
                         registry=REGISTRY)

EMBEDDING_DURATION = Histogram("nexus_ai_embedding_duration_seconds", "Time to embed one batch of texts",
                               ["kind"], buckets=_LATENCY_BUCKETS, registry=REGISTRY)
EMBEDDED_TEXTS = Counter("nexus_ai_embedded_texts", "Texts embedded", ["kind"], registry=REGISTRY)
SEARCH_DURATION = Histogram("nexus_ai_vector_search_duration_seconds", "Qdrant similarity search latency",
                            buckets=_LATENCY_BUCKETS, registry=REGISTRY)
SEARCH_HITS = Histogram("nexus_ai_search_hits", "Hits returned per search (after the score threshold)",
                        buckets=(0, 1, 2, 4, 8, 16, 32, 50), registry=REGISTRY)
ANSWERS = Counter("nexus_ai_answers", "Answers produced, by provider and how well grounded they were",
                  ["provider", "outcome"], registry=REGISTRY)
ANSWER_DURATION = Histogram("nexus_ai_answer_duration_seconds", "Answer generation latency (the provider call)",
                            ["provider"], buckets=_LATENCY_BUCKETS, registry=REGISTRY)
EXTRACTIONS = Counter("nexus_ai_extractions", "Document text extractions, by file type and outcome",
                      ["file_type", "outcome"], registry=REGISTRY)
DEPENDENCY_ERRORS = Counter("nexus_ai_dependency_errors", "Failures of a downstream dependency",
                            ["dependency"], registry=REGISTRY)

# Pre-create the label combinations that alerts and dashboards use, so they read 0 (not "no data") before the first
# event. Provider/file-type values outside these sets still work; they just appear on first use.
for _kind in ("document", "query"):
    EMBEDDED_TEXTS.labels(_kind)
for _dependency in ("qdrant", "llm"):
    DEPENDENCY_ERRORS.labels(_dependency)
for _outcome in ("grounded", "ungrounded", "no_context", "insufficient"):
    ANSWERS.labels("extractive", _outcome)


class _PsutilProcessCollector(Collector):
    """The standard process_* series on platforms where prometheus_client cannot read /proc (Windows, macOS)."""

    def __init__(self) -> None:
        import psutil
        self._process = psutil.Process()

    def collect(self):
        p = self._process
        with p.oneshot():
            cpu = p.cpu_times()
            memory = p.memory_info()
            started = p.create_time()
            threads = p.num_threads()
            handles = p.num_handles() if hasattr(p, "num_handles") else p.num_fds()
        yield CounterMetricFamily("process_cpu_seconds", "Total user and system CPU time spent in seconds.",
                                  value=cpu.user + cpu.system)
        yield GaugeMetricFamily("process_resident_memory_bytes", "Resident memory size in bytes.", value=memory.rss)
        yield GaugeMetricFamily("process_virtual_memory_bytes", "Virtual memory size in bytes.", value=memory.vms)
        yield GaugeMetricFamily("process_start_time_seconds", "Start time of the process since unix epoch in seconds.",
                                value=started)
        yield GaugeMetricFamily("process_threads", "Number of OS threads in the process.", value=threads)
        yield GaugeMetricFamily("process_open_fds", "Number of open file descriptors (handles on Windows).",
                                value=handles)


if sys.platform.startswith("linux"):
    ProcessCollector(registry=REGISTRY)
else:
    REGISTRY.register(_PsutilProcessCollector())
PlatformCollector(registry=REGISTRY)
GCCollector(registry=REGISTRY)


def metrics_response() -> Response:
    return Response(content=generate_latest(REGISTRY), media_type=CONTENT_TYPE_LATEST)


class timed:
    """`with timed(HISTOGRAM.labels(...)):` — observes the block's duration, also when it raises."""

    def __init__(self, histogram) -> None:
        self._histogram = histogram

    def __enter__(self) -> None:
        self._started = time.perf_counter()

    def __exit__(self, *_) -> None:
        self._histogram.observe(time.perf_counter() - self._started)


# --------------------------------------------------------------------------------------------------------------------
# Request id (the backend's X-Request-Id) — joins this service's log lines to the backend's for the same request
# --------------------------------------------------------------------------------------------------------------------

request_id: contextvars.ContextVar[str | None] = contextvars.ContextVar("request_id", default=None)
_SAFE_REQUEST_ID = re.compile(r"^[A-Za-z0-9._:-]{1,100}$")


def _route_template(request: Request) -> str:
    route = request.scope.get("route")
    return getattr(route, "path", None) or "unmatched"


def install_http_middleware(app: FastAPI) -> None:
    @app.middleware("http")
    async def _telemetry(request: Request, call_next):
        header = request.headers.get("x-request-id", "")
        # Only well-formed ids are logged: the header is client input and must not be able to forge log content.
        token = request_id.set(header if _SAFE_REQUEST_ID.match(header) else None)
        HTTP_IN_PROGRESS.inc()
        started = time.perf_counter()
        status = 500
        try:
            response = await call_next(request)
            status = response.status_code
            return response
        finally:
            HTTP_IN_PROGRESS.dec()
            # The route is known only after routing, i.e. after call_next.
            route = _route_template(request)
            HTTP_REQUESTS.labels(request.method, route, str(status)).inc()
            HTTP_DURATION.labels(request.method, route).observe(time.perf_counter() - started)
            request_id.reset(token)


# --------------------------------------------------------------------------------------------------------------------
# Tracing
# --------------------------------------------------------------------------------------------------------------------

_tracing_lock = threading.Lock()
_tracer_provider: TracerProvider | None = None


def configure_tracing(app: FastAPI, settings: TelemetrySettings) -> TracerProvider:
    global _tracer_provider
    with _tracing_lock:
        if _tracer_provider is None:
            resource = Resource.create({
                "service.name": settings.service_name,
                "service.namespace": "nexus",
                "service.version": settings.service_version,
                "deployment.environment.name": settings.environment,
            })
            # ParentBased: when the backend sampled the request, so do we, and vice versa (one decision per trace).
            sampler = ParentBased(TraceIdRatioBased(settings.tracing_sampling_probability))
            provider = TracerProvider(resource=resource, sampler=sampler)
            if settings.tracing_export_enabled:
                from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
                provider.add_span_processor(BatchSpanProcessor(OTLPSpanExporter(endpoint=settings.otlp_traces_endpoint)))
            trace.set_tracer_provider(provider)
            HTTPXClientInstrumentor().instrument(tracer_provider=provider)
            _tracer_provider = provider
    # Probes and scrapes would otherwise produce a trace every few seconds and drown the useful ones.
    FastAPIInstrumentor.instrument_app(app, tracer_provider=_tracer_provider, excluded_urls="health,metrics")
    return _tracer_provider


# --------------------------------------------------------------------------------------------------------------------
# Logging
# --------------------------------------------------------------------------------------------------------------------

class EcsJsonFormatter(logging.Formatter):
    """One JSON object per line, field-compatible with Spring Boot's `logging.structured.format.file: ecs`."""

    def __init__(self, settings: TelemetrySettings) -> None:
        super().__init__()
        self._service = {"name": settings.service_name, "version": settings.service_version,
                         "environment": settings.environment}

    def format(self, record: logging.LogRecord) -> str:
        document: dict = {
            "@timestamp": datetime.fromtimestamp(record.created, UTC).isoformat(timespec="milliseconds")
                                  .replace("+00:00", "Z"),
            "log": {"level": record.levelname, "logger": record.name},
            "process": {"pid": record.process, "thread": {"name": record.threadName}},
            "service": self._service,
            "message": record.getMessage(),
        }
        span = trace.get_current_span().get_span_context()
        if span.is_valid:
            document["traceId"] = format(span.trace_id, "032x")
            document["spanId"] = format(span.span_id, "016x")
        rid = request_id.get()
        if rid:
            document["requestId"] = rid
        if record.exc_info and record.exc_info[0] is not None:
            document["error"] = {"type": record.exc_info[0].__name__, "message": str(record.exc_info[1]),
                                 "stack_trace": "".join(traceback.format_exception(*record.exc_info))}
        document["ecs"] = {"version": "8.11"}
        return json.dumps(document, ensure_ascii=False, default=str)


_logging_lock = threading.Lock()
_file_handler: logging.Handler | None = None


def configure_logging(settings: TelemetrySettings) -> logging.Handler | None:
    """Adds the JSON file handler to the root logger when NEXUS_AI_LOG_FILE is set. Idempotent."""
    global _file_handler
    if not settings.log_file.strip():
        return None
    with _logging_lock:
        if _file_handler is None:
            path = Path(settings.log_file).expanduser()
            path.parent.mkdir(parents=True, exist_ok=True)
            # Same bounded retention as the backend: 10 MB per file, the current file plus 2 rotated ones.
            handler = logging.handlers.RotatingFileHandler(path, maxBytes=10 * 1024 * 1024, backupCount=2,
                                                           encoding="utf-8", delay=True)
            handler.setFormatter(EcsJsonFormatter(settings))
            handler.setLevel(logging.INFO)
            root = logging.getLogger()
            root.addHandler(handler)
            if root.level > logging.INFO or root.level == logging.NOTSET:
                root.setLevel(logging.INFO)
            # uvicorn's own "uvicorn" logger does not propagate to the root, so its start-up and error messages get
            # the handler directly. The access log ("uvicorn.access") stays on the console only: the HTTP metrics
            # already count every request, and one JSON line per request would just fill the 50 MB budget.
            logging.getLogger("uvicorn").addHandler(handler)
            _file_handler = handler
    return _file_handler


def setup(app: FastAPI) -> TelemetrySettings:
    """Called once by app.main: metrics middleware + /metrics, tracing, JSON log file."""
    settings = TelemetrySettings()
    install_http_middleware(app)
    configure_tracing(app, settings)
    configure_logging(settings)

    @app.get("/metrics", include_in_schema=False)
    def metrics() -> Response:
        # Unauthenticated like /health: the service binds to 127.0.0.1 and the series carry no ids or secrets.
        return metrics_response()

    return settings

