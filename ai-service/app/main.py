"""
FastAPI application for the Nexus internal AI service.

Role in the system: Spring Boot is the only public backend. It authenticates the user, checks
workspace/project permissions, and only then calls this service for AI work (extraction, chunking,
embeddings, retrieval, generation; added in Phases 8-10). This service never talks to PostgreSQL
and never decides what a user may see.

Endpoints in Phase 2:
* GET /health    unauthenticated liveness probe (returns no internal details)
* GET /v1/info   authenticated; proves the service-token handshake with Spring Boot works

Run locally (one worker, loopback only):
    .venv\\Scripts\\python -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --workers 1
"""

from typing import Annotated

from fastapi import APIRouter, Depends, FastAPI

from app.config import Settings, get_settings
from app.security import require_service_token

app = FastAPI(
    title="Nexus AI Service (internal)",
    version="0.1.0",
    description="Internal API called only by the Nexus Spring Boot backend.",
)


@app.get("/health", tags=["health"])
def health() -> dict[str, str]:
    """Liveness only: says the process is up, without revealing configuration."""
    return {"status": "UP"}


# Every operation on this router requires the service token. New AI endpoints are added here,
# so they cannot be exposed without authentication by accident.
internal = APIRouter(prefix="/v1", dependencies=[Depends(require_service_token)])


@internal.get("/info", tags=["internal"])
def info(settings: Annotated[Settings, Depends(get_settings)]) -> dict[str, str]:
    return {"service": settings.service_name, "version": settings.version}


app.include_router(internal)
