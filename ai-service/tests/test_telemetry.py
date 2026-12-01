"""
Telemetry contract of the AI service (docs/OBSERVABILITY.md): what Prometheus scrapes, how traces join the backend's,
and the shape of the JSON log lines Grafana Alloy ships to Loki.
"""

import json
import logging
import sys
import uuid

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from opentelemetry import trace
from opentelemetry.sdk.trace.export import SimpleSpanProcessor
from opentelemetry.sdk.trace.export.in_memory_span_exporter import InMemorySpanExporter

from app import telemetry
from app.telemetry import REGISTRY, EcsJsonFormatter, TelemetrySettings, configure_logging


def sample(name: str, **labels: str) -> float:
    return REGISTRY.get_sample_value(name, labels) or 0.0


# ---- Metrics -------------------------------------------------------------------------------------------------------

def test_metrics_are_public_and_in_prometheus_format(client: TestClient) -> None:
    client.get("/health")

    response = client.get("/metrics")

    assert response.status_code == 200
    assert response.headers["content-type"].startswith("text/plain")
    body = response.text
    for series in ("nexus_ai_http_requests_total", "nexus_ai_http_request_duration_seconds_bucket",
                   "process_resident_memory_bytes", "process_cpu_seconds_total", "process_start_time_seconds",
                   "python_info", "nexus_ai_dependency_errors_total"):
        assert series in body, series


def test_routes_are_labelled_by_template_never_by_concrete_path(client: TestClient) -> None:
    document_id = str(uuid.uuid4())
    client.put(f"/v1/vectors/documents/{document_id}")          # 401: no token, but routing happened
    client.get(f"/no/such/path/{document_id}")                   # 404: matches no route

    body = client.get("/metrics").text

    assert 'route="/v1/vectors/documents/{document_id}"' in body
    assert 'route="unmatched"' in body
    assert document_id not in body


def test_request_status_codes_are_counted(client: TestClient) -> None:
    labels = {"method": "GET", "route": "/v1/info", "status": "401"}
    before = sample("nexus_ai_http_requests_total", **labels)

    client.get("/v1/info")

    assert sample("nexus_ai_http_requests_total", **labels) == before + 1


def test_answer_outcomes_are_counted(client: TestClient, auth: dict) -> None:
    before = sample("nexus_ai_answers_total", provider="extractive", outcome="no_context")

    client.post("/v1/answer", headers=auth, json={"question": "What is X?", "contexts": []})

    assert sample("nexus_ai_answers_total", provider="extractive", outcome="no_context") == before + 1


def test_rejected_extractions_are_counted(client: TestClient, auth: dict) -> None:
    before = sample("nexus_ai_extractions_total", file_type="PDF", outcome="rejected")

    response = client.post("/v1/extract", headers=auth, files={"file": ("x.pdf", b"not a pdf", "application/pdf")},
                           data={"file_type": "PDF"})

    assert response.status_code == 422
    assert sample("nexus_ai_extractions_total", file_type="PDF", outcome="rejected") == before + 1


# ---- Tracing -------------------------------------------------------------------------------------------------------

@pytest.fixture
def spans():
    """Captures finished spans in memory for one test (the real service exports nothing unless enabled)."""
    exporter = InMemorySpanExporter()
    processor = SimpleSpanProcessor(exporter)
    provider = trace.get_tracer_provider()
    provider.add_span_processor(processor)
    yield exporter
    processor.shutdown()
    # TracerProvider has no remove_span_processor; a shut-down processor drops every later span.


def test_the_backends_traceparent_is_continued(client: TestClient, spans: InMemorySpanExporter) -> None:
    trace_id = uuid.uuid4().hex
    parent_span = "00f067aa0ba902b7"

    client.get("/v1/info", headers={"traceparent": f"00-{trace_id}-{parent_span}-01"})

    server_spans = [s for s in spans.get_finished_spans() if s.kind == trace.SpanKind.SERVER]
    assert server_spans, "the FastAPI request produced no server span"
    assert {format(s.context.trace_id, "032x") for s in server_spans} == {trace_id}
    assert format(server_spans[0].parent.span_id, "016x") == parent_span
    assert server_spans[0].resource.attributes["service.name"] == "nexus-ai-service"


def test_probes_and_scrapes_produce_no_traces(client: TestClient, spans: InMemorySpanExporter) -> None:
    client.get("/health")
    client.get("/metrics")

    assert spans.get_finished_spans() == ()


def test_spans_are_not_exported_by_default() -> None:
    assert TelemetrySettings(_env_file=None).tracing_export_enabled is False


# ---- Logging -------------------------------------------------------------------------------------------------------

def test_log_lines_use_the_backends_ecs_shape_with_trace_and_request_ids() -> None:
    formatter = EcsJsonFormatter(TelemetrySettings(_env_file=None))
    record = logging.LogRecord("nexus.ai", logging.WARNING, __file__, 1, "Vector store error: %s", ("down",), None)
    token = telemetry.request_id.set("req-123")
    try:
        with trace.get_tracer("test").start_as_current_span("work") as span:
            line = formatter.format(record)
            expected_trace = format(span.get_span_context().trace_id, "032x")
    finally:
        telemetry.request_id.reset(token)

    document = json.loads(line)
    assert document["message"] == "Vector store error: down"
    assert document["log"] == {"level": "WARNING", "logger": "nexus.ai"}
    assert document["service"]["name"] == "nexus-ai-service"
    assert document["traceId"] == expected_trace
    assert len(document["spanId"]) == 16
    assert document["requestId"] == "req-123"
    assert document["@timestamp"].endswith("Z")


def test_exceptions_are_logged_with_type_and_stack_trace() -> None:
    formatter = EcsJsonFormatter(TelemetrySettings(_env_file=None))
    try:
        raise ValueError("boom")
    except ValueError:
        record = logging.LogRecord("nexus.ai", logging.ERROR, __file__, 1, "failed", (), sys.exc_info())

    document = json.loads(formatter.format(record))

    assert document["error"]["type"] == "ValueError"
    assert "boom" in document["error"]["stack_trace"]
    assert "traceId" not in document          # no span active: no invented ids


@pytest.mark.parametrize("value", ["", "   "])
def test_no_log_file_when_nexus_ai_log_file_is_empty(value: str) -> None:
    assert configure_logging(TelemetrySettings(_env_file=None, NEXUS_AI_LOG_FILE=value)) is None


def test_only_well_formed_request_ids_are_logged() -> None:
    # A throwaway app with the same middleware, so the real app gets no test-only route.
    app = FastAPI()
    telemetry.install_http_middleware(app)
    seen = []

    @app.get("/probe")
    def _probe() -> dict:
        seen.append(telemetry.request_id.get())
        return {}

    client = TestClient(app)
    client.get("/probe", headers={"X-Request-Id": "ok-id_1.2:3"})
    client.get("/probe", headers={"X-Request-Id": "has spaces {and} braces"})
    client.get("/probe", headers={"X-Request-Id": "x" * 101})
    client.get("/probe")

    assert seen == ["ok-id_1.2:3", None, None, None]
