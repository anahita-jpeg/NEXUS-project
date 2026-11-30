"""
Vector store and RAG tests without external services: Qdrant is replaced by an httpx MockTransport that records
requests (so the mandatory workspace filter can be asserted), and the embedder/LLM by deterministic fakes.
"""

import json
from uuid import uuid4

import httpx
import pytest
from fastapi.testclient import TestClient

from app import main as main_module
from app.config import get_settings
from app.llm import INSUFFICIENT, ExtractiveProvider
from app.rag import validate_citations
from app.schemas import AnswerContext, VectorPoint
from app.vectorstore import QdrantStore, VectorStoreError


class RecordingQdrant:
    """Minimal stateful fake: remembers whether the collection exists and which payload indexes it has."""

    def __init__(self, exists: bool = False, indexed: tuple[str, ...] = ()):
        self.requests: list[tuple[str, str, dict | None]] = []
        self.hit_payload = None
        self.exists = exists
        self.indexed = set(indexed)

    def __call__(self, request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content) if request.content else None
        self.requests.append((request.method, request.url.path, body))
        path = request.url.path
        if request.method == "GET" and path.startswith("/collections/"):
            if not self.exists:
                return httpx.Response(404)
            return httpx.Response(200, json={"result": {"config": {"params": {"vectors": {"size": 384}}},
                                                        "payload_schema": {f: {} for f in self.indexed}}})
        if request.method == "PUT" and path.endswith("/index"):
            self.indexed.add(body["field_name"])
        elif request.method == "PUT" and path.count("/") == 2:
            self.exists = True
        if request.url.path.endswith("/points/query"):
            points = [] if self.hit_payload is None else [{"id": self.hit_payload["chunk_id"], "score": 0.83,
                                                          "payload": self.hit_payload}]
            return httpx.Response(200, json={"result": {"points": points}})
        return httpx.Response(200, json={"result": {}})


def _store(fake: RecordingQdrant) -> QdrantStore:
    return QdrantStore(get_settings(), client=httpx.Client(base_url="http://qdrant", transport=httpx.MockTransport(fake)))


def test_collection_is_created_with_payload_indexes_and_document_replace_deletes_first() -> None:
    fake = RecordingQdrant()
    doc, ws, proj = uuid4(), uuid4(), uuid4()
    points = [VectorPoint(chunk_id=uuid4(), chunk_index=i, vector=[0.1] * 384) for i in range(3)]

    assert _store(fake).replace_document(doc, ws, proj, points) == 3

    paths = [(m, p) for m, p, _ in fake.requests]
    assert ("PUT", "/collections/" + get_settings().collection_name) in paths
    indexed = [b["field_name"] for m, p, b in fake.requests if p.endswith("/index")]
    assert indexed == ["workspace_id", "project_id", "document_id"]
    delete_pos = next(i for i, (m, p, _) in enumerate(fake.requests) if p.endswith("/points/delete"))
    upsert_pos = next(i for i, (m, p, _) in enumerate(fake.requests) if m == "PUT" and p.endswith("/points"))
    assert delete_pos < upsert_pos
    upserted = fake.requests[upsert_pos][2]["points"]
    assert upserted[0]["payload"] == {"workspace_id": str(ws), "project_id": str(proj), "document_id": str(doc),
                                      "chunk_index": 0}


def test_missing_payload_indexes_on_an_existing_collection_are_repaired() -> None:
    """Regression: on Windows, index creation once failed after the collection was created; later runs must fix it."""
    fake = RecordingQdrant(exists=True, indexed=("workspace_id",))
    _store(fake).ensure_collection()

    created = [b["field_name"] for m, p, b in fake.requests if p.endswith("/index")]
    assert created == ["project_id", "document_id"]
    assert not any(m == "PUT" and p.count("/") == 2 for m, p, _ in fake.requests)   # collection not re-created


def test_wrong_dimension_is_rejected() -> None:
    with pytest.raises(VectorStoreError):
        _store(RecordingQdrant()).replace_document(uuid4(), uuid4(), uuid4(),
                                                   [VectorPoint(chunk_id=uuid4(), chunk_index=0, vector=[0.1] * 10)])


def test_search_always_filters_by_workspace() -> None:
    fake = RecordingQdrant()
    ws, proj = uuid4(), uuid4()
    _store(fake).search([0.0] * 384, [ws], [proj], None, 5, 0.3)

    body = next(b for m, p, b in fake.requests if p.endswith("/points/query"))
    assert {"key": "workspace_id", "match": {"any": [str(ws)]}} in body["filter"]["must"]
    assert {"key": "project_id", "match": {"any": [str(proj)]}} in body["filter"]["must"]
    assert body["score_threshold"] == 0.3

    with pytest.raises(VectorStoreError):
        _store(fake).search([0.0] * 384, [], None, None, 5, None)


def test_search_endpoint_rejects_requests_without_workspace_ids(client: TestClient, auth: dict) -> None:
    assert client.post("/v1/search", headers=auth, json={"query": "x", "workspace_ids": []}).status_code == 422


def test_unreachable_qdrant_is_reported_as_503(client: TestClient, auth: dict, monkeypatch) -> None:
    def down(request):
        raise httpx.ConnectError("refused")
    store = QdrantStore(get_settings(), client=httpx.Client(base_url="http://q", transport=httpx.MockTransport(down)))
    monkeypatch.setattr(main_module, "get_vector_store", lambda settings: store)
    response = client.post("/v1/vectors/delete", headers=auth, json={"document_ids": [str(uuid4())]})
    assert response.status_code == 503


def test_invented_citations_are_removed() -> None:
    text, cited = validate_citations("Revenue grew [1]. Costs fell [7]. Hiring paused [2][1].", {1, 2})
    assert cited == [1, 2]
    assert "[7]" not in text
    assert text == "Revenue grew [1]. Costs fell . Hiring paused [2][1]."


class FakeEmbedder:
    """Bag-of-letters 'embedding': deterministic and good enough to test ranking logic."""
    model_name, dimensions = "fake", 26

    def _vec(self, text: str) -> list[float]:
        counts = [text.lower().count(chr(97 + i)) for i in range(26)]
        norm = sum(c * c for c in counts) ** 0.5 or 1.0
        return [c / norm for c in counts]

    def embed_documents(self, texts):
        return [self._vec(t) for t in texts]

    def embed_query(self, text):
        return self._vec(text)


def test_extractive_provider_quotes_best_sentence_with_its_ref() -> None:
    provider = ExtractiveProvider(FakeEmbedder(), max_sentences=1, min_similarity=0.0)
    contexts = [AnswerContext(ref=1, source="a.txt", text="Bananas are yellow and grow in bunches."),
                AnswerContext(ref=2, source="b.txt", text="The quarterly revenue increased by twelve percent.")]
    answer = provider.answer("How much did quarterly revenue increase?", contexts, [])
    assert answer.endswith("[2]") and "revenue" in answer


def test_answer_without_contexts_is_not_grounded_and_calls_no_model(client: TestClient, auth: dict) -> None:
    body = client.post("/v1/answer", headers=auth, json={"question": "What is X?", "contexts": []}).json()
    assert body["grounded"] is False and body["cited_refs"] == []


def test_insufficient_evidence_and_citation_validation_through_the_endpoint(client: TestClient, auth: dict,
                                                                            monkeypatch) -> None:
    class Scripted:
        name, model = "scripted", "scripted"

        def __init__(self, reply):
            self.reply = reply

        def answer(self, question, contexts, history):
            return self.reply

    ctx = [{"ref": 1, "source": "a.pdf, page 1", "text": "Some text."}]
    monkeypatch.setattr(main_module, "get_answer_provider", lambda s, e: Scripted(INSUFFICIENT))
    body = client.post("/v1/answer", headers=auth, json={"question": "q", "contexts": ctx}).json()
    assert body["grounded"] is False

    monkeypatch.setattr(main_module, "get_answer_provider", lambda s, e: Scripted("It is so [1] and also [9]."))
    body = client.post("/v1/answer", headers=auth, json={"question": "q", "contexts": ctx}).json()
    assert body == {"answer": "It is so [1] and also .", "cited_refs": [1], "grounded": True,
                    "provider": "scripted", "model": "scripted"}
