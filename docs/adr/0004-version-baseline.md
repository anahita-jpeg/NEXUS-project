# ADR-0004: Version baseline (Spring Boot 4.2, Next.js 16, Python 3.14)

**Status:** Accepted (2026-11-30)

## Context
Versions were checked against Maven Central, the npm registry and PyPI on 2026-11-30, rather than copied from tutorials.
An earlier Nexus draft (`PERSONAL\nexus`) pinned Spring Boot 3.3.5, which is outside open-source support.

## Decision
* **Spring Boot 4.2.0**: latest stable. Note the Boot 4 changes: modular starters (`spring-boot-starter-webmvc`),
  Jackson 3, JUnit 6 platform. springdoc **3.2.1** (the line built for Boot 4); verified by a test that fetches `/v3/api-docs`.
* **Next.js 16.4.6 / React 19 / Tailwind 4**: generated with `create-next-app@16.4.6`. Next 16 ships its own docs in
  `node_modules/next/dist/docs`; consult them, as APIs changed (e.g. Cache Components).
* **Python 3.14.0** for the AI service: FastAPI 0.165 / Pydantic 2.14 install and pass tests. pydantic-core ships cp314
  Windows wheels. Each later AI dependency must be checked for cp314 wheels; if a critical one lacks them, use a
  project-local Python 3.13 venv instead of forcing it.

## Consequences
− Boot 4 is newer than most tutorials, which mostly show Boot 3 package names. Verify against the official docs.
+ Long support window and current security fixes.
