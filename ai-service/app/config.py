"""
Settings for the internal AI service, read from environment variables (or ai-service/.env).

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


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=REPO_ENV_FILE, env_file_encoding="utf-8", extra="ignore")

    service_name: str = "nexus-ai-service"
    version: str = "0.1.0"
    # SecretStr hides the value from repr()/logs; .get_secret_value() is needed to read it.
    # min_length forces a real token: an empty string would let anyone through.
    service_token: SecretStr = Field(alias="NEXUS_AI_SERVICE_TOKEN", min_length=32)


@lru_cache
def get_settings() -> Settings:
    """Build Settings once and reuse it (FastAPI injects it through Depends)."""
    return Settings()
