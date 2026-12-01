# Security model

Every control below is implemented and has an automated test unless marked otherwise. Test names refer to
`backend/src/test/...` (JUnit), `ai-service/tests/...` (pytest), `frontend/e2e/...` (Playwright) and
`scripts/e2e_live.py`.

## Trust boundaries
1. **Browser ↔ Next.js ↔ Spring Boot**: untrusted. The browser only talks to the Next.js origin; `/api/*` is proxied
   to Spring Boot, which authenticates and authorizes every request. The frontend's route guard is UX only.
2. **Spring Boot ↔ AI service**: internal. Shared service token (≥32 chars, constant-time compare) + loopback binding.
   The AI service never sees user JWTs, never touches PostgreSQL and makes no authorization decisions.
3. **Document content ↔ LLM**: document text is untrusted data. It is placed inside `<document>` tags in the user
   turn, never in the system prompt, and it cannot change which chunks are retrievable.

## Authentication
| Control | Where | Test |
|---|---|---|
| BCrypt (cost 10), 10–72 character passwords (BCrypt ignores bytes after 72) | `AuthService`, `AuthDtos` | `AuthIT` |
| Same error and one BCrypt comparison for unknown email vs wrong password (no account enumeration by timing) | `AuthService.login` | `AuthIT.wrongPasswordAndUnknownEmailGiveTheSameAnswer` |
| Per-email lockout after 5 failures (5 min) → 429 | `LoginThrottle` (in-memory; see ADR-0010) | `AuthIT.repeatedFailures…` |
| HS256 access JWT, 15 min, issuer checked, `alg` pinned; forged/expired tokens → 401 | `SecurityConfig` | `AuthIT.expiredTokenIsRejected`, `…AnotherKeyIsRejected` |
| Start-up refuses a missing, short or **placeholder** JWT secret | `SecurityConfig.jwtSigningKey` | `SecurityConfigTest` |
| Refresh token: 256-bit random, stored as SHA-256 only, HttpOnly + Secure + SameSite=Strict cookie, Path `/api/v1/auth` | `TokenService`, `AuthController` | `AuthIT.refreshRotates…` |
| Rotation on every refresh; replaying a rotated token **after a 30 s grace period**, or one revoked by logout, revokes all the user's sessions | `AuthService.refresh` | `AuthIT` (3 tests) |
| Grace period exists because the browser e2e test found that a reload aborting an in-flight refresh logged users out (V7 records *why* a token was revoked) | V7 migration | `journey.spec.ts` reload step |
| Access token only in browser memory (not localStorage); single-flight refresh so parallel 401s never present the same refresh token twice | `frontend/src/lib/api.ts` | `journey.spec.ts` |
| `?next=` after login accepted only for local paths (`/x`, not `//evil.com`): no open redirect | `AuthForms.safeNext` | code review |

## Authorization
| Control | Test |
|---|---|
| One choke point `WorkspaceAccess.require`; non-members get **404** (existence not revealed), low role 403 | `WorkspaceProjectIT` |
| Every id-addressed route (project, document, job, conversation) re-derives the workspace from the database | `WorkspaceProjectIT`, `DocumentUploadIT`, `ProcessingIT`, `ConversationIT` |
| Deny by default: unknown routes are 401 for anonymous callers | `DatabaseFoundationIT` |
| Conversations are private to their creator even inside a shared workspace | `ConversationIT.conversationsArePrivate` |
| Browser check: a second user opening the first user's workspace URL sees "not found" | `journey.spec.ts` |

## Retrieval and RAG (vector leakage, prompt injection)
| Control | Test |
|---|---|
| Qdrant search always filtered by the authorized workspace; the AI service refuses an empty workspace list | `test_vectors_and_rag.py`, `SearchIT` |
| Every hit re-loaded from PostgreSQL and re-authorized; deleted/stale/foreign chunks dropped; text comes from PostgreSQL | `SearchIT.resultsComeFromPostgres…` (simulated filter bug) |
| Only authorized passages reach the answer model | `ConversationIT.answerIsGroundedOnly…` |
| Citations validated twice (AI service + backend); invented `[n]` removed | `test_vectors_and_rag.py`, `ConversationIT` |
| Insufficient evidence → "not found", no citations, marked `grounded=false` | `ConversationIT`, live e2e |
| Instructions vs data separation for Claude; injected "ignore previous instructions" text stays inside document tags | `test_anthropic_provider.py` |
| Answer text rendered as plain text in the UI (never HTML), so model output cannot inject markup | `MessageBubble.tsx` (code review) |

## Uploads and files
| Control | Test |
|---|---|
| Extension allow-list + content sniffing (PDF magic, OOXML structure, strict UTF-8 without NUL) → 415 | `DocumentUploadIT` |
| Size limit 20 MB → 413; empty → 400; DOCX zip-bomb check before parsing | `DocumentUploadIT`, `extraction.py` |
| Generated storage keys; client filename sanitized and only displayed; path normalization check in storage | `DocumentUploadIT.pathTraversal…` |
| Downloads as `attachment` with detected type and `nosniff` (an uploaded HTML/script cannot run in our origin) | `DocumentUploadIT.download…` |

## Infrastructure and secrets
- Backend, AI service, Qdrant and the Next.js server bind to `127.0.0.1` (verified with `check-ports.ps1`).
- `.env` is git-ignored; `.env.example` holds placeholders only; the helper's forbidden-path check also blocks `.env`.
- Database runtime role `nexus_app`: not a superuser, cannot create databases or roles, owns only schema `nexus`.
- Errors never include stack traces; unexpected errors return a generic 500 with a request id.
- Actuator runs on a separate management port bound to 127.0.0.1 (8081) and exposes only `health`, `info` and
  `prometheus`; `env`, `heapdump`, `configprops` etc. are not exposed, and are refused to anonymous callers anyway
  (tested per endpoint; docs/OBSERVABILITY.md §Security). The app port serves only the `/livez` and `/readyz` probes. Swagger UI can be switched off with `NEXUS_API_DOCS_ENABLED=false`.
- The Qdrant installer pins version and SHA-256.

## Abuse limits and response headers
| Control | Test |
|---|---|
| Per-user sliding-window rate limits: search 60/min, ask 20/min → 429 with `Retry-After` | `RateLimiterTest`, `SearchIT.searchIsRateLimited…` |
| Frontend security headers: `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy` | verified with an HTTP check (Phase 13) |

## Known limitations (not done)
- Login lockout and rate limits are per process (no shared store), so they do not span multiple backend instances (ADR-0010).
- No CSRF tokens: state changes need a bearer token, and refresh/logout rely on SameSite=Strict.
- No full script Content-Security-Policy yet (Next.js inline bootstrap scripts need per-request nonces).
- No automated dependency vulnerability scanning in CI (`npm audit` reports 0 issues as of 2026-11-30; Maven/pip not scanned).
- The service token is a shared secret, not mTLS.
- Real LLM behaviour against adversarial documents has not been tested live (needs a paid key).
