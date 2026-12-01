"""
FastAPI application for the Nexus internal AI service.

Role in the system: Spring Boot is the only public backend. It authenticates the user, checks workspace/project
permissions, and only then calls this service for AI work. This service never talks to PostgreSQL and never decides
what a user may see; it only receives data Spring Boot already authorized, and every search is filtered by the
workspace ids Spring Boot sends.

Endpoints (all under /v1 require X-Nexus-Service-Token):
  POST   /v1/extract                 file bytes → normalized text segments (page / section)
  POST   /v1/chunk                   segments → overlapping chunks with offsets
  POST   /v1/embed                   texts → vectors (document or query mode)
  PUT    /v1/vectors/documents/{id}  replace all vectors of one document (idempotent)
  POST   /v1/vectors/delete          delete vectors of documents
  POST   /v1/search                  query → nearest chunk ids, filtered by workspace/project/document
  POST   /v1/answer                  question + authorized passages → grounded answer + validated citations
  GET    /v1/info                    configuration summary (no secrets) and dependency health

Public (no token, loopback only): GET /health (liveness) and GET /metrics (Prometheus; see app/telemetry.py).

Error contract (Spring Boot relies on it to decide whether to retry):
  422 → the INPUT is bad (corrupt file, no text...): permanent, do not retry
  502 → the upstream LLM rejected the call (bad key, refusal): permanent for this request
  503 → a dependency is temporarily unavailable (Qdrant down, LLM rate limit/timeout): retry later
Endpoints are plain `def` (not async): the work is CPU-bound or blocking, so FastAPI runs them in its threadpool.

Run locally (one worker, loopback only):
    .venv\\Scripts\\python -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --workers 1
"""

import logging
from typing import Annotated, Literal
from uuid import UUID

from fastapi import APIRouter, Depends, FastAPI, File, Form, Request, UploadFile
from fastapi.responses import JSONResponse

from app.chunking import chunk_segments
from app.config import Settings, get_settings
from app.embeddings import get_embedding_provider
from app.extraction import ExtractionError, extract
from app.llm import LLMRejected, LLMUnavailable, get_answer_provider
from app.rag import is_insufficient, validate_citations
from app.schemas import (AnswerRequest, AnswerResponse, ChunkRequest, ChunkResponse, DeleteVectorsRequest,
                         EmbedRequest, EmbedResponse, ExtractResponse, IndexDocumentRequest, SearchRequest,
                         SearchResponse)
from app import telemetry
from app.security import require_service_token
from app.telemetry import (ANSWER_DURATION, ANSWERS, DEPENDENCY_ERRORS, EMBEDDED_TEXTS, EMBEDDING_DURATION,
                           EXTRACTIONS, SEARCH_DURATION, SEARCH_HITS, timed)
from app.vectorstore import VectorStoreError, get_vector_store

log = logging.getLogger("nexus.ai")
MAX_UPLOAD_BYTES = 21 * 1024 * 1024   # matches the backend's 20 MB limit plus headroom

app = FastAPI(
    title="Nexus AI Service (internal)",
    version="1.0.0",
    description="Internal API called only by the Nexus Spring Boot backend.",
)
telemetry.setup(app)


@app.exception_handler(ExtractionError)
def _extraction_error(_: Request, exc: ExtractionError) -> JSONResponse:
    return JSONResponse(status_code=422, content={"error": exc.code, "detail": exc.detail})


@app.exception_handler(VectorStoreError)
def _vector_error(_: Request, exc: VectorStoreError) -> JSONResponse:
    DEPENDENCY_ERRORS.labels("qdrant").inc()
    log.warning("Vector store error: %s", exc)
    return JSONResponse(status_code=503, content={"error": "VECTOR_STORE_UNAVAILABLE", "detail": str(exc)})


@app.exception_handler(LLMUnavailable)
def _llm_unavailable(_: Request, exc: LLMUnavailable) -> JSONResponse:
    DEPENDENCY_ERRORS.labels("llm").inc()
    log.warning("LLM unavailable: %s", exc)
    return JSONResponse(status_code=503, content={"error": "LLM_UNAVAILABLE", "detail": str(exc)})


@app.exception_handler(LLMRejected)
def _llm_rejected(_: Request, exc: LLMRejected) -> JSONResponse:
    DEPENDENCY_ERRORS.labels("llm").inc()
    log.warning("LLM rejected: %s", exc)
    return JSONResponse(status_code=502, content={"error": "LLM_REJECTED", "detail": str(exc)})


@app.get("/health", tags=["health"])
def health() -> dict[str, str]:
    """Liveness only: says the process is up, without revealing configuration."""
    return {"status": "UP"}


# Every operation on this router requires the service token. New AI endpoints are added here,
# so they cannot be exposed without authentication by accident.
internal = APIRouter(prefix="/v1", dependencies=[Depends(require_service_token)])
SettingsDep = Annotated[Settings, Depends(get_settings)]


@internal.get("/info", tags=["internal"])
def info(settings: SettingsDep) -> dict:
    return {
        "service": settings.service_name,
        "version": settings.version,
        "embedding_model": settings.embedding_model,
        "embedding_dimensions": settings.embedding_dimensions,
        "collection": settings.collection_name,
        "qdrant_ready": get_vector_store(settings).health(),
        "llm_provider": settings.llm_provider,
        "llm_model": settings.anthropic_model if settings.llm_provider == "anthropic" else "extractive",
    }


@internal.post("/extract", tags=["documents"], response_model=ExtractResponse)
def extract_document(settings: SettingsDep, file: Annotated[UploadFile, File()],
                     file_type: Annotated[Literal["PDF", "DOCX", "TXT", "MD"], Form()]) -> ExtractResponse:
    try:
        data = file.file.read(MAX_UPLOAD_BYTES + 1)
        if len(data) > MAX_UPLOAD_BYTES:
            raise ExtractionError("TOO_LARGE", "File exceeds the maximum size")
        result = extract(data, file_type, settings)
    except ExtractionError:
        EXTRACTIONS.labels(file_type, "rejected").inc()
        raise
    EXTRACTIONS.labels(file_type, "ok").inc()
    return result


@internal.post("/chunk", tags=["documents"], response_model=ChunkResponse)
def chunk(request: ChunkRequest) -> ChunkResponse:
    if request.chunk_overlap >= request.chunk_size:
        raise ExtractionError("INVALID", "chunk_overlap must be smaller than chunk_size")
    return chunk_segments(request.segments, request.chunk_size, request.chunk_overlap)


@internal.post("/embed", tags=["embeddings"], response_model=EmbedResponse)
def embed(settings: SettingsDep, request: EmbedRequest) -> EmbedResponse:
    provider = get_embedding_provider(settings)
    with timed(EMBEDDING_DURATION.labels(request.kind)):
        vectors = ([provider.embed_query(t) for t in request.texts] if request.kind == "query"
                   else provider.embed_documents(request.texts))
    EMBEDDED_TEXTS.labels(request.kind).inc(len(request.texts))
    return EmbedResponse(model=provider.model_name, dimensions=provider.dimensions, vectors=vectors)


@internal.put("/vectors/documents/{document_id}", tags=["vectors"])
def index_document(settings: SettingsDep, document_id: UUID, request: IndexDocumentRequest) -> dict:
    count = get_vector_store(settings).replace_document(document_id, request.workspace_id, request.project_id,
                                                        request.points)
    return {"document_id": str(document_id), "indexed": count, "collection": get_vector_store(settings).collection}


@internal.post("/vectors/delete", tags=["vectors"])
def delete_vectors(settings: SettingsDep, request: DeleteVectorsRequest) -> dict:
    get_vector_store(settings).delete_documents(request.document_ids)
    return {"deleted_documents": len(request.document_ids)}


@internal.post("/search", tags=["search"], response_model=SearchResponse)
def search(settings: SettingsDep, request: SearchRequest) -> SearchResponse:
    provider = get_embedding_provider(settings)
    with timed(EMBEDDING_DURATION.labels("query")):
        vector = provider.embed_query(request.query)
    EMBEDDED_TEXTS.labels("query").inc()
    with timed(SEARCH_DURATION):
        hits = get_vector_store(settings).search(vector, request.workspace_ids, request.project_ids,
                                                 request.document_ids, request.limit, request.score_threshold)
    SEARCH_HITS.observe(len(hits))
    return SearchResponse(model=provider.model_name, hits=hits)


@internal.post("/answer", tags=["rag"], response_model=AnswerResponse)
def answer(settings: SettingsDep, request: AnswerRequest) -> AnswerResponse:
    provider = get_answer_provider(settings, get_embedding_provider(settings))
    if not request.contexts:
        # Nothing relevant was retrieved: answer honestly without calling the model at all.
        ANSWERS.labels(provider.name, "no_context").inc()
        return AnswerResponse(answer="I could not find information about this in your documents.",
                              cited_refs=[], grounded=False, provider=provider.name, model=provider.model)
    with timed(ANSWER_DURATION.labels(provider.name)):
        raw = provider.answer(request.question, request.contexts, request.history)
    if is_insufficient(raw):
        ANSWERS.labels(provider.name, "insufficient").inc()
        return AnswerResponse(answer="Your documents do not contain enough information to answer this question.",
                              cited_refs=[], grounded=False, provider=provider.name, model=provider.model)
    text, cited = validate_citations(raw, {c.ref for c in request.contexts})
    ANSWERS.labels(provider.name, "grounded" if cited else "ungrounded").inc()
    # An answer that cites nothing is not demonstrably grounded; report it as such rather than presenting it as fact.
    return AnswerResponse(answer=text, cited_refs=cited, grounded=bool(cited), provider=provider.name,
                          model=provider.model)


app.include_router(internal)
