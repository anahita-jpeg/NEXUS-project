"""
Request/response models of the internal API: the Java <-> Python contract (also documented in docs/API.md).

Pydantic validates every incoming field (types, lengths, ranges) before any handler code runs, and FastAPI uses
these classes to generate the OpenAPI document at /docs. Limits such as max_length bound the work one request can
cause, which is a simple guard against accidental or malicious resource exhaustion.
"""

from typing import Literal
from uuid import UUID

from pydantic import BaseModel, Field


class Segment(BaseModel):
    """A contiguous piece of extracted text with its location in the source document."""
    text: str
    page: int | None = None          # 1-based page number (PDF only)
    section: str | None = None       # nearest heading (DOCX / Markdown)


class ExtractResponse(BaseModel):
    file_type: Literal["PDF", "DOCX", "TXT", "MD"]
    page_count: int | None
    char_count: int
    segments: list[Segment]


class ChunkRequest(BaseModel):
    segments: list[Segment] = Field(max_length=20_000)
    chunk_size: int = Field(default=1200, ge=200, le=4000)
    chunk_overlap: int = Field(default=200, ge=0, le=1000)


class Chunk(BaseModel):
    index: int
    text: str
    page: int | None
    section: str | None
    segment_index: int
    start_offset: int    # character offsets inside the segment (for highlighting / citation mapping)
    end_offset: int


class ChunkResponse(BaseModel):
    chunk_size: int
    chunk_overlap: int
    chunks: list[Chunk]


class EmbedRequest(BaseModel):
    texts: list[str] = Field(min_length=1, max_length=256)
    kind: Literal["document", "query"] = "document"


class EmbedResponse(BaseModel):
    model: str
    dimensions: int
    vectors: list[list[float]]


class VectorPoint(BaseModel):
    chunk_id: UUID
    chunk_index: int
    vector: list[float]


class IndexDocumentRequest(BaseModel):
    workspace_id: UUID
    project_id: UUID
    points: list[VectorPoint] = Field(max_length=20_000)


class DeleteVectorsRequest(BaseModel):
    document_ids: list[UUID] = Field(min_length=1, max_length=10_000)


class SearchRequest(BaseModel):
    query: str = Field(min_length=1, max_length=2000)
    # Mandatory, non-empty: the AI service never runs an unfiltered search (defence in depth; Spring Boot has
    # already decided which workspaces the user may read).
    workspace_ids: list[UUID] = Field(min_length=1, max_length=1000)
    project_ids: list[UUID] | None = Field(default=None, max_length=1000)
    document_ids: list[UUID] | None = Field(default=None, max_length=1000)
    limit: int = Field(default=8, ge=1, le=50)
    score_threshold: float | None = Field(default=None, ge=-1.0, le=1.0)


class SearchHit(BaseModel):
    chunk_id: UUID
    document_id: UUID
    project_id: UUID
    workspace_id: UUID
    score: float


class SearchResponse(BaseModel):
    model: str
    hits: list[SearchHit]


class AnswerContext(BaseModel):
    ref: int = Field(ge=1, le=100)      # the [n] number the model must use to cite this passage
    source: str = Field(max_length=500)  # human-readable label, e.g. "report.pdf, page 3"
    text: str = Field(max_length=20_000)


class AnswerRequest(BaseModel):
    question: str = Field(min_length=1, max_length=4000)
    contexts: list[AnswerContext] = Field(max_length=20)
    history: list[dict] = Field(default_factory=list, max_length=20)   # prior turns: {"role": "user"|"assistant", "content": str}


class AnswerResponse(BaseModel):
    answer: str
    cited_refs: list[int]
    grounded: bool       # False when the evidence was insufficient and the service declined to answer
    provider: str
    model: str
