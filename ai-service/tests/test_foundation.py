"""
Phase 2 gate for the AI service: liveness works without credentials, and every /v1 endpoint
rejects missing or wrong service tokens. That rejection is the security boundary that keeps
anything other than the Spring Boot backend from using this service.
"""

import pytest
from fastapi.testclient import TestClient

from app.config import get_settings
from app.main import app

TEST_TOKEN = "test-token-0123456789abcdef0123456789"


@pytest.fixture
def client(monkeypatch: pytest.MonkeyPatch) -> TestClient:
    monkeypatch.setenv("NEXUS_AI_SERVICE_TOKEN", TEST_TOKEN)
    get_settings.cache_clear()  # make sure the test token, not a cached value, is used
    return TestClient(app)


def test_health_is_public(client: TestClient) -> None:
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "UP"}


def test_internal_endpoint_rejects_missing_token(client: TestClient) -> None:
    assert client.get("/v1/info").status_code == 401


def test_internal_endpoint_rejects_wrong_token(client: TestClient) -> None:
    response = client.get("/v1/info", headers={"X-Nexus-Service-Token": "x" * 40})
    assert response.status_code == 401


def test_internal_endpoint_accepts_correct_token(client: TestClient) -> None:
    response = client.get("/v1/info", headers={"X-Nexus-Service-Token": TEST_TOKEN})
    assert response.status_code == 200
    assert response.json()["service"] == "nexus-ai-service"


def test_short_token_is_refused_at_startup(monkeypatch: pytest.MonkeyPatch) -> None:
    """A weak/empty token must stop the service from starting rather than silently allow access."""
    monkeypatch.setenv("NEXUS_AI_SERVICE_TOKEN", "short")
    get_settings.cache_clear()
    with pytest.raises(Exception):
        get_settings()
    get_settings.cache_clear()
