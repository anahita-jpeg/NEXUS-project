# syntax=docker/dockerfile:1
#
# Nexus internal AI service (FastAPI) container image. Built and pushed by .github/workflows/publish.yml;
# see docs/CI_CD.md.
#
#   docker build -t nexus-ai-service ai-service
#
# The embedding model (~130 MB, BAAI/bge-small-en-v1.5) is NOT baked in: it is downloaded on first use into
# NEXUS_MODEL_CACHE_DIR, which should be a volume so it survives container restarts.
# No secret is baked in: NEXUS_AI_SERVICE_TOKEN (and optionally ANTHROPIC_API_KEY) are supplied at run time.

FROM python:3.14-slim AS build
ENV PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_NO_CACHE_DIR=1
WORKDIR /build
COPY requirements.txt .
# Runtime dependencies only: pytest is a test tool and stays out of the image.
RUN grep -v '^pytest==' requirements.txt > requirements.runtime.txt \
 && python -m venv /opt/venv \
 && /opt/venv/bin/pip install -r requirements.runtime.txt

FROM python:3.14-slim AS runtime
RUN groupadd --system --gid 10001 nexus && useradd --system --uid 10001 --gid nexus --no-create-home nexus
COPY --from=build /opt/venv /opt/venv
WORKDIR /app
COPY app ./app
ENV PATH=/opt/venv/bin:$PATH \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    NEXUS_MODEL_CACHE_DIR=/models \
    NEXUS_QDRANT_URL=http://qdrant:6333
RUN mkdir -p /models && chown nexus:nexus /models
VOLUME /models
USER nexus
EXPOSE 8000
# One worker: the embedding model is loaded per process, and a second copy would double the RAM (ADR-0008).
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
