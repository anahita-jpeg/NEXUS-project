"""
Service boundary tests: liveness is public; EVERY /v1 endpoint rejects missing or wrong service tokens. That
rejection is the security boundary that keeps anything other than the Spring Boot backend from using this service.
"""

import pytest
from fastapi.testclient import TestClient

from app.config import get_settings

PROTECTED = [("GET", "/v1/info"), ("POST", "/v1/extract"), ("POST", "/v1/chunk"), ("POST", "/v1/embed"),
             ("PUT", "/v1/vectors/documents/00000000-0000-0000-0000-000000000001"), ("POST", "/v1/vectors/delete"),
             ("POST", "/v1/search"), ("POST", "/v1/answer")]


def test_health_is_public(client: TestClient) -> None:
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "UP"}


@pytest.mark.parametrize("method,path", PROTECTED)
def test_every_internal_endpoint_requires_the_token(client: TestClient, method: str, path: str) -> None:
    assert client.request(method, path).status_code == 401
    assert client.request(method, path, headers={"X-Nexus-Service-Token": "x" * 40}).status_code == 401


def test_short_token_is_refused_at_startup(monkeypatch: pytest.MonkeyPatch) -> None:
    """A weak/empty token must stop the service from starting rather than silently allow access."""
    monkeypatch.setenv("NEXUS_AI_SERVICE_TOKEN", "short")
    get_settings.cache_clear()
    with pytest.raises(Exception):
        get_settings()


def test_collection_name_encodes_model_and_dimension() -> None:
    assert get_settings().collection_name == "nexus_chunks__baai_bge_small_en_v1_5__384"
