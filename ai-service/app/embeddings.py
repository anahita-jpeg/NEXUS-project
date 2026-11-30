"""
Embedding provider abstraction + the default local implementation.

An embedding turns text into a vector (here 384 floats) so that texts with similar MEANING end up close together
(high cosine similarity), even when they share no words: "car" and "automobile" land near each other. Search then
becomes "find the stored chunk vectors closest to the query vector".

Default provider: fastembed running BAAI/bge-small-en-v1.5 on ONNX Runtime, on the CPU, locally.
  + free, offline, and document text never leaves the machine (no third-party data-retention question)
  + ~200 MB RAM, no PyTorch
  - English-focused, and smaller/less accurate than large hosted models (see docs/adr/0008)
The EmbeddingProvider protocol lets a hosted provider be added without touching callers.

bge models are trained with an instruction prefix for QUERIES (not for passages). fastembed's query_embed() adds
it, so queries and documents must go through the right method, and `kind` exists in the API for that reason.

The model loads lazily on first use (~2-5 s) and stays in memory; a lock prevents two threads loading it twice.
"""

import os
import threading
from typing import Protocol

# Windows without Developer Mode cannot create symlinks; the HF cache then copies files instead, which is fine.
os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")

from app.config import Settings


class EmbeddingProvider(Protocol):
    model_name: str
    dimensions: int

    def embed_documents(self, texts: list[str]) -> list[list[float]]: ...

    def embed_query(self, text: str) -> list[float]: ...


class FastEmbedProvider:
    def __init__(self, settings: Settings):
        self.model_name = settings.embedding_model
        self.dimensions = settings.embedding_dimensions
        self._threads = settings.embedding_threads
        self._cache_dir = settings.model_cache_dir
        self._model = None
        self._lock = threading.Lock()

    def _get(self):
        if self._model is None:
            with self._lock:
                if self._model is None:
                    from fastembed import TextEmbedding  # imported lazily: keeps start-up and test imports fast
                    self._cache_dir.mkdir(parents=True, exist_ok=True)
                    model = TextEmbedding(model_name=self.model_name, cache_dir=str(self._cache_dir),
                                          threads=self._threads)
                    probe = next(iter(model.embed(["dimension probe"])))
                    if len(probe) != self.dimensions:
                        raise RuntimeError(f"{self.model_name} produces {len(probe)} dimensions, "
                                           f"configured {self.dimensions}")
                    self._model = model
        return self._model

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        # batch_size bounds peak memory; vectors come back L2-normalized, so dot product == cosine.
        return [v.tolist() for v in self._get().passage_embed(texts, batch_size=16)]

    def embed_query(self, text: str) -> list[float]:
        return next(iter(self._get().query_embed([text]))).tolist()


_provider: EmbeddingProvider | None = None
_provider_lock = threading.Lock()


def get_embedding_provider(settings: Settings) -> EmbeddingProvider:
    global _provider
    if _provider is None:
        with _provider_lock:
            if _provider is None:
                _provider = FastEmbedProvider(settings)
    return _provider
