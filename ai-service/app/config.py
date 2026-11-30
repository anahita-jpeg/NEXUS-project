"""
Settings for the internal AI service, read from environment variables (or the repo-root .env file).

Why pydantic-settings: values are type-checked at start-up, so a missing or malformed setting
fails immediately with a clear error instead of surfacing later as a confusing runtime bug.

NEXUS_AI_SERVICE_TOKEN is the shared service-to-service credential. Only Spring Boot knows it.
This service never sees user passwords or user JWTs; Spring Boot makes all authorization decisions
before calling here (see docs/ARCHITECTURE.md, "Python service boundaries").
"""

from functools import lru_cache
from pathlib import Path

from pydantic import Field, SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict

# One configuration file for the whole project: <repo>/.env (git-ignored). Real environment
# variables take precedence over values in the file.
REPO_ENV_FILE = Path(__file__).resolve().parents[2] / ".env"
SERVICE_DIR = Path(__file__).resolve().parents[1]


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=REPO_ENV_FILE, env_file_encoding="utf-8", extra="ignore",
                                      populate_by_name=True)

    service_name: str = "nexus-ai-service"
    version: str = "0.2.0"
    # SecretStr hides the value from repr()/logs; .get_secret_value() is needed to read it.
    # min_length forces a real token: an empty string would let anyone through.
    service_token: SecretStr = Field(alias="NEXUS_AI_SERVICE_TOKEN", min_length=32)

    # ---- Extraction limits (defence against decompression bombs and absurd inputs) ----
    max_pdf_pages: int = Field(default=1000, alias="NEXUS_MAX_PDF_PAGES")
    max_docx_uncompressed_bytes: int = 200 * 1024 * 1024
    max_extracted_chars: int = 5_000_000

    # ---- Embeddings (local ONNX model via fastembed; see docs/adr/0008) ----
    embedding_model: str = Field(default="BAAI/bge-small-en-v1.5", alias="NEXUS_EMBEDDING_MODEL")
    embedding_dimensions: int = Field(default=384, alias="NEXUS_EMBEDDING_DIMENSIONS")
    embedding_threads: int = Field(default=2, alias="NEXUS_EMBEDDING_THREADS")
    model_cache_dir: Path = Field(default=SERVICE_DIR / ".models", alias="NEXUS_MODEL_CACHE_DIR")

    # ---- Qdrant (native binary on 127.0.0.1:6333; see docs/adr/0009) ----
    qdrant_url: str = Field(default="http://127.0.0.1:6333", alias="NEXUS_QDRANT_URL")
    qdrant_api_key: SecretStr | None = Field(default=None, alias="NEXUS_QDRANT_API_KEY")

    # ---- Answer generation (docs/adr/0010) ----
    # "anthropic" uses the Claude API (needs ANTHROPIC_API_KEY; paid). "extractive" quotes the best-matching
    # passages without an LLM: free and offline, but it does not write prose answers.
    llm_provider: str = Field(default="extractive", alias="NEXUS_LLM_PROVIDER")
    anthropic_api_key: SecretStr | None = Field(default=None, alias="ANTHROPIC_API_KEY")
    # Default is the current Opus. A cheaper model (e.g. claude-sonnet-5-5 or claude-haiku-5-5) is a cost/quality
    # choice for the owner to make, through this setting.
    anthropic_model: str = Field(default="claude-opus-5-5", alias="NEXUS_ANTHROPIC_MODEL")
    # Effort controls thinking depth and token spend (low|medium|high|xhigh|max). Set explicitly: Opus 5.5 defaults to medium.
    anthropic_effort: str = Field(default="medium", alias="NEXUS_ANTHROPIC_EFFORT")
    llm_timeout_seconds: float = 120.0
    llm_max_output_tokens: int = 16000

    @property
    def collection_name(self) -> str:
        """The model is part of the collection name: switching models = new collection + explicit re-index."""
        slug = self.embedding_model.lower().replace("/", "_").replace("-", "_").replace(".", "_")
        return f"nexus_chunks__{slug}__{self.embedding_dimensions}"


@lru_cache
def get_settings() -> Settings:
    """Build Settings once and reuse it (FastAPI injects it through Depends)."""
    return Settings()
