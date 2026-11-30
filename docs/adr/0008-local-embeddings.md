# ADR-0008: Local ONNX embeddings (fastembed + BAAI/bge-small-en-v1.5)

**Status:** Accepted (2026-11-30)

## Context
Semantic search needs an embedding model. The options were evaluated for quality, cost, privacy, Windows/Python 3.14
compatibility, RAM on an 8 GB laptop, dimensions, and re-indexing impact.

| Option | Quality | Cost | Privacy | Footprint |
|---|---|---|---|---|
| Hosted API (e.g. OpenAI/Voyage/Cohere embeddings) | High, multilingual | Pay per token; needs billing | Document text sent to a third party; retention terms must be checked | Tiny locally |
| sentence-transformers + PyTorch | High | Free | Local | PyTorch alone is ~1-2 GB of RAM; excluded by the project rules |
| **fastembed (ONNX Runtime) + bge-small-en-v1.5** | Good for English | Free | **Text never leaves the machine** | **~250-300 MB**, cp314 wheels available |

## Decision
fastembed with BAAI/bge-small-en-v1.5 (384 dimensions, MIT-licensed model), behind the `EmbeddingProvider` protocol,
so a hosted provider can be added without touching callers. bge models use an instruction prefix for queries, so the
API distinguishes `query` and `document` embeddings.

## Measurements (this laptop)
- AI-service process with the model loaded: ~300 MB working set; 64 passages embed in ~0.44 s.
- `ai-service/scripts/calibrate_thresholds.py`: relevant query/passage pairs scored 0.577-0.875; unrelated pairs had
  median 0.398, p90 0.488, max 0.663 (topically close); the correct passage ranked first for 12/12 queries.
  → search threshold 0.52, RAG threshold 0.55 (`application.yml`, `nexus.ai.*`).

## Consequences
+ No cost, no API key, no data-retention question for indexing private documents.
− English-focused, and weaker than large hosted models on subtle queries; absolute scores overlap, so ranking matters
  more than thresholds.
− **Changing the model changes the vector space.** Old and new vectors are not comparable, so the collection name
  encodes model and dimension (`nexus_chunks__<model>__<dim>`); switching models means a new collection plus
  re-indexing every document (`POST /api/v1/documents/{id}/reindex`).
