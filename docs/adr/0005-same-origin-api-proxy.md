# ADR-0005: Browser reaches the backend through a same-origin Next.js proxy

**Status:** Accepted (2026-11-30)

## Context
The frontend (port 3000) and backend (port 8080) are different origins. Browsers block cross-origin calls
unless CORS is configured, and cross-site cookies are increasingly restricted.

## Options
1. Configure CORS in Spring Boot and call `http://127.0.0.1:8080` from the browser.
2. Have the browser call `/api/*` on the Next.js origin, with Next.js `rewrites` forwarding the calls to the backend.

## Decision
Option 2 (`frontend/next.config.ts`). The backend stays bound to loopback and needs no CORS rules in development.
Auth cookies (Phase 4) are first-party.

## Consequences
+ Smaller attack surface; simpler auth.
− One extra hop through the Next.js server. In production the same effect is achieved with a reverse proxy
  (or the same rewrite), so it must be documented in deployment instructions.
