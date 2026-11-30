# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Versions follow SemVer once releases begin.

## [Unreleased]

### Added
- Phase 1 design: architecture, module boundaries, planned ER diagram, security model, port plan,
  memory budget, version lock and ADRs 0001-0006.
- Spring Boot 4.2 backend skeleton (`dev.nexus`) with `/api/v1/system/info`, Actuator health probes,
  OpenAPI generation and an HTTP smoke test.
- FastAPI internal AI service (Python 3.14) with service-token authentication and tests.
- Next.js 16 frontend with a same-origin `/api` proxy and live backend status on the landing page.
- PowerShell scripts: `check-environment`, `check-ports`, `start-nexus`, `stop-nexus`.
