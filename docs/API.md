# API

The backend's live, generated contract is at `http://127.0.0.1:8080/v3/api-docs` (Swagger UI: `/swagger-ui.html`)
while it runs. This page summarizes what exists and the conventions every endpoint follows.

## Conventions
* Prefix `/api/v1`, JSON in/out, request/response DTOs only (JPA entities are never serialized).
* Auth: `Authorization: Bearer <access JWT>` on everything except register/login/refresh/logout, system info, health
  and API docs. The refresh token is an HttpOnly cookie (`nexus_refresh`, path `/api/v1/auth`).
* Status codes: 200, 201 (+`Location`), 202 (async work accepted), 204, 400 validation, 401 not authenticated,
  403 role too low, **404 not found or not yours**, 409 conflict/duplicate, 413 too large, 415 unsupported/mismatched
  file, 429 login lockout, 502 upstream AI rejected the request, 503 AI/vector service temporarily unavailable.
* Errors: RFC 9457 `application/problem+json` with `title`, `status`, `detail`, `instance`, `requestId`
  (+ `errors[]` for field validation, `existingDocumentId` for duplicate uploads).
* Pagination: `?page=0&size=20` (size ≤ 100) → `{content, page, size, totalElements, totalPages}`.

## Backend endpoints (implemented and tested)
| Area | Method & path | Notes |
|---|---|---|
| System | `GET /system/info` | public |
| Auth | `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /auth/me` | login sets refresh cookie; refresh rotates it |
| Workspaces | `POST /workspaces`, `GET /workspaces`, `GET/PATCH/DELETE /workspaces/{id}` | rename = EDITOR+, delete = OWNER |
| Projects | `POST/GET /workspaces/{id}/projects`, `GET/PATCH/DELETE /projects/{id}` | names unique per workspace |
| Documents | `POST /projects/{id}/documents` (multipart `file`), `GET /projects/{id}/documents`, `GET/DELETE /documents/{id}`, `GET /documents/{id}/content` | upload returns 201 with status `QUEUED` |
| Processing | `GET /documents/{id}/jobs`, `POST /documents/{id}/retry`, `POST /documents/{id}/reindex`, `GET /workspaces/{id}/jobs?state=` | retry only FAILED, reindex only COMPLETED |
| Search | `POST /workspaces/{id}/search` `{query, projectIds?, limit?}` | results re-authorized in PostgreSQL |
| Conversations | `POST/GET /workspaces/{id}/conversations`, `GET/PATCH/DELETE /conversations/{id}`, `POST /conversations/{id}/messages` `{content}` | private to the creator; answer + citations |

Manual requests: `docs/http/foundation.http` (VS Code REST Client). Live end-to-end check: `scripts/e2e_live.py`.

## Internal AI service (127.0.0.1:8000, `X-Nexus-Service-Token` required on `/v1/*`)
| Method & path | Purpose |
|---|---|
| `GET /health` | liveness (public) |
| `GET /v1/info` | model, collection, Qdrant readiness, answer provider |
| `POST /v1/extract` (multipart `file`, `file_type`) | text segments with page/section |
| `POST /v1/chunk` `{segments, chunk_size, chunk_overlap}` | chunks with offsets |
| `POST /v1/embed` `{texts, kind: document|query}` | 384-d vectors |
| `PUT /v1/vectors/documents/{id}` `{workspace_id, project_id, points}` | replace a document's vectors |
| `POST /v1/vectors/delete` `{document_ids}` | delete vectors |
| `POST /v1/search` `{query, workspace_ids (required), project_ids?, limit, score_threshold}` | nearest chunk ids |
| `POST /v1/answer` `{question, contexts:[{ref, source, text}], history}` | answer, validated `cited_refs`, `grounded` |

Error contract: 422 = bad input (permanent), 502 = LLM rejected (permanent), 503 = dependency down (retry).
