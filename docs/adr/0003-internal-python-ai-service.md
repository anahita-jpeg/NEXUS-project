# ADR-0003: Internal Python AI service with a service token

**Status:** Accepted (2026-11-30); implemented in Phase 2 (auth), extended in Phases 8-10

## Context
The best document-parsing and AI SDKs are in Python. Spring Boot must remain the single authority on users and permissions.

## Decision
* A separate FastAPI service, bound to `127.0.0.1`, run with one Uvicorn worker.
* All `/v1/*` endpoints require `X-Nexus-Service-Token` (≥32 chars, constant-time comparison).
* It never receives user JWTs, never connects to PostgreSQL, and never decides access. Spring Boot sends it only
  data the user is already authorized for, and re-validates anything it returns (e.g. vector hits).

## Alternatives
* Do the AI work in Java (Spring AI / LangChain4j): one fewer process, but weaker document-extraction libraries.
  Reconsider if the Python service ends up trivial.
* mTLS between services: stronger, but heavy for local development. A shared token plus loopback binding is enough at this stage.

## Consequences
+ Clear security boundary that can be explained and tested (tests prove 401 for missing/wrong tokens).
− One more process (~55 MB measured) and an HTTP contract to keep in sync (documented in API.md).
