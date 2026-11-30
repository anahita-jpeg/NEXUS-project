"""
Qdrant access over its REST API (plain httpx; no qdrant-client/gRPC dependency).

Data model: one collection per embedding model (name includes model + dimensions). One POINT per chunk:
    id      = the chunk's UUID from PostgreSQL (deterministic per document+index, so re-indexing overwrites)
    vector  = the chunk embedding
    payload = {workspace_id, project_id, document_id, chunk_index}   ← used ONLY for filtering
The chunk TEXT is not stored in Qdrant: PostgreSQL is the source of truth, and Spring Boot re-loads every hit from
there (and drops hits whose document was deleted or is not accessible).

Isolation: search() always applies a `workspace_id IN (...)` filter, built from the ids Spring Boot authorized.
Payload indexes on the filter fields keep filtered search fast.

Idempotent indexing: replace_document() first deletes every point of the document, then upserts the new ones,
so chunks that disappeared in a re-run (fewer chunks than before) do not linger as stale vectors.
"""

from uuid import UUID

import httpx

from app.config import Settings
from app.schemas import SearchHit, VectorPoint

_FILTER_FIELDS = ("workspace_id", "project_id", "document_id")


class VectorStoreError(Exception):
    pass


class QdrantStore:
    def __init__(self, settings: Settings, client: httpx.Client | None = None):
        headers = {}
        if settings.qdrant_api_key is not None:
            headers["api-key"] = settings.qdrant_api_key.get_secret_value()
        self._client = client or httpx.Client(base_url=settings.qdrant_url, headers=headers, timeout=30.0)
        self.collection = settings.collection_name
        self._dimensions = settings.embedding_dimensions
        self._ready = False

    # ---- collection management ----

    def ensure_collection(self) -> None:
        """Creates the collection if missing, verifies its dimension, and makes sure every filter field has a payload
        index. Indexes are checked on EVERY first use, not only at creation: if index creation failed once (it did on
        Windows with an over-long storage path), a later run repairs it instead of silently running unindexed."""
        if self._ready:
            return
        r = self._request("GET", f"/collections/{self.collection}", allow_404=True)
        if r.status_code == 404:
            self._request("PUT", f"/collections/{self.collection}",
                          json={"vectors": {"size": self._dimensions, "distance": "Cosine"}})
            r = self._request("GET", f"/collections/{self.collection}")
        info = r.json()["result"]
        size = info["config"]["params"]["vectors"]["size"]
        if size != self._dimensions:
            raise VectorStoreError(f"Collection {self.collection} has dimension {size}, expected {self._dimensions}")
        existing = set((info.get("payload_schema") or {}).keys())
        for field in _FILTER_FIELDS:
            if field not in existing:
                self._request("PUT", f"/collections/{self.collection}/index?wait=true",
                              json={"field_name": field, "field_schema": "keyword"})
        self._ready = True

    def health(self) -> bool:
        try:
            return self._client.get("/readyz").status_code == 200
        except httpx.HTTPError:
            return False

    # ---- writes ----

    def replace_document(self, document_id: UUID, workspace_id: UUID, project_id: UUID, points: list[VectorPoint]) -> int:
        self.ensure_collection()
        for p in points:
            if len(p.vector) != self._dimensions:
                raise VectorStoreError(f"Vector for chunk {p.chunk_id} has {len(p.vector)} dimensions")
        self.delete_documents([document_id])
        for start in range(0, len(points), 256):  # batches keep request bodies reasonably small
            batch = points[start:start + 256]
            self._request("PUT", f"/collections/{self.collection}/points?wait=true", json={"points": [
                {"id": str(p.chunk_id), "vector": p.vector,
                 "payload": {"workspace_id": str(workspace_id), "project_id": str(project_id),
                             "document_id": str(document_id), "chunk_index": p.chunk_index}}
                for p in batch]})
        return len(points)

    def delete_documents(self, document_ids: list[UUID]) -> None:
        self.ensure_collection()
        self._request("POST", f"/collections/{self.collection}/points/delete?wait=true", json={
            "filter": {"must": [{"key": "document_id", "match": {"any": [str(d) for d in document_ids]}}]}})

    # ---- reads ----

    def search(self, vector: list[float], workspace_ids: list[UUID], project_ids: list[UUID] | None,
               document_ids: list[UUID] | None, limit: int, score_threshold: float | None) -> list[SearchHit]:
        if not workspace_ids:
            raise VectorStoreError("Refusing to search without a workspace filter")
        self.ensure_collection()
        must = [{"key": "workspace_id", "match": {"any": [str(w) for w in workspace_ids]}}]
        if project_ids:
            must.append({"key": "project_id", "match": {"any": [str(p) for p in project_ids]}})
        if document_ids:
            must.append({"key": "document_id", "match": {"any": [str(d) for d in document_ids]}})
        body = {"query": vector, "filter": {"must": must}, "limit": limit, "with_payload": True}
        if score_threshold is not None:
            body["score_threshold"] = score_threshold
        r = self._request("POST", f"/collections/{self.collection}/points/query", json=body)
        return [SearchHit(chunk_id=UUID(str(p["id"])), document_id=UUID(p["payload"]["document_id"]),
                          project_id=UUID(p["payload"]["project_id"]), workspace_id=UUID(p["payload"]["workspace_id"]),
                          score=p["score"])
                for p in r.json()["result"]["points"]]

    def _request(self, method: str, path: str, json: dict | None = None, allow_404: bool = False) -> httpx.Response:
        try:
            r = self._client.request(method, path, json=json)
        except httpx.HTTPError as exc:
            raise VectorStoreError(f"Qdrant unreachable: {exc.__class__.__name__}") from exc
        if r.status_code >= 400 and not (allow_404 and r.status_code == 404):
            raise VectorStoreError(f"Qdrant {method} {path.split('?')[0]} failed with HTTP {r.status_code}")
        return r


_store: QdrantStore | None = None


def get_vector_store(settings: Settings) -> QdrantStore:
    global _store
    if _store is None:
        _store = QdrantStore(settings)
    return _store
