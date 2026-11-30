# Security model

> Status: design (Phase 1). Implemented controls are marked ✅; everything else is planned for the phase shown.

## Trust boundaries
1. **Browser ↔ Next.js ↔ Spring Boot**: untrusted. Every request is authenticated and authorized in Spring Boot.
2. **Spring Boot ↔ AI service**: internal. Shared service token, loopback binding. ✅ (Phase 2)
3. **Document content ↔ LLM**: document text is *untrusted data*. It is delimited in the prompt, never treated as
   instructions, and it can never change which chunks are retrievable (authorization happens before and after retrieval).

## Controls
| Area | Control | Phase |
|---|---|---|
| Service-to-service | `X-Nexus-Service-Token`, ≥32 chars enforced at start-up, constant-time compare, same 401 for missing/wrong | ✅ 2 |
| Network exposure | Backend and AI service bind to 127.0.0.1 in development | ✅ 2 |
| Error safety | No stack traces or exception messages in HTTP responses | ✅ 2 (config), 3 (handler) |
| Actuator | Only `health` and `info` exposed; health details hidden | ✅ 2 |
| Secrets | `.env` ignored by Git; `.env.example` holds placeholders only | ✅ 2 |
| Passwords | BCrypt/Argon2 hashing, never logged | 4 |
| Tokens | Short-lived access JWT + rotating refresh token stored hashed; logout revokes | 4 |
| Authorization | Single access-check service per workspace; non-members get 404 (do not reveal existence) | 5 |
| IDOR | Cross-user tests: user A changes ids to user B's resources → 404 | 5-10 |
| Uploads | Size limit, extension allow-list, magic-byte sniffing, generated storage names, path normalization | 6 |
| Vector leakage | Mandatory workspace filter in Qdrant **and** PostgreSQL re-check of every hit | 9 |
| Prompt injection | Context delimiting, system rules outside user/document text, citations validated in code | 10 |
| DB least privilege | Runtime role `nexus_app`, not the `postgres` superuser | 3 |
