# API

The backend's live, generated contract is at `http://127.0.0.1:8080/v3/api-docs` (Swagger UI:
`/swagger-ui.html`) while it runs. This file lists what exists and the conventions every endpoint follows.

## Conventions
* Prefix `/api/v1`. JSON in and out. Request/response DTOs only; JPA entities are never serialized.
* Status codes: 200 OK, 201 Created (+ `Location`), 202 Accepted (async processing), 204 No Content,
  400 validation, 401 not authenticated, 403 authenticated but forbidden action, 404 not found *or not yours*,
  409 conflict (duplicate), 413 too large, 415 unsupported type, 422 well-formed but rejected (corrupt file).
* Errors use RFC 9457 `application/problem+json` (`type`, `title`, `status`, `detail`, `instance`, plus `errors[]`
  for field validation). Implemented in Phase 3.
* Pagination: `?page=0&size=20&sort=createdAt,desc`; responses carry `content`, `page`, `size`, `totalElements`.

## Implemented endpoints

### Backend (public)
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/api/v1/system/info` | none | Backend name, version, server time |
| GET | `/actuator/health` (`/liveness`, `/readiness`) | none | Health probes |

### AI service (internal, 127.0.0.1:8000)
| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/health` | none | Liveness |
| GET | `/v1/info` | `X-Nexus-Service-Token` | Service name and version |

Try them from VS Code with the REST Client extension: `docs/http/foundation.http`.
