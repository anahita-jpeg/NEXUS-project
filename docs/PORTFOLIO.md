# Nexus: portfolio notes

Material for a CV, a project page, or an interview. Every number here is measured and has its source in
`docs/test-report.md`, `docs/PROJECT_STATUS.md` or an ADR.

## One-line pitch
A self-hosted knowledge base that indexes your documents in the background, searches them by meaning, and answers
questions **only from your own sources, with citations to the exact page**, built as a Spring Boot modular monolith
with a Python AI service and a Next.js UI, running in under 1 GB of RAM on an 8 GB laptop.

## The problem it solves
Personal documents (reports, notes, papers) are scattered and searchable only by exact words. Chat assistants answer
confidently but cannot say *where* an answer came from, and uploading private files to them is a privacy question.
Nexus keeps the files local, finds passages by meaning, and refuses to answer when the evidence is not there.

## What was built
| Layer | Highlights |
|---|---|
| Backend: Java 21, Spring Boot 4.2, PostgreSQL 18 | 8 modules with ArchUnit-enforced boundaries; JWT + rotating refresh tokens with reuse detection; one authorization choke point; durable PostgreSQL job queue (`SKIP LOCKED`, leases, crash recovery, backoff with jitter); RFC 9457 errors; per-user rate limits |
| AI service: Python 3.14, FastAPI | PDF/DOCX/Markdown extraction with page and section metadata; sentence-packed chunking; local ONNX embeddings (no PyTorch, no data leaves the machine); Qdrant over REST; pluggable answer providers (extractive offline / Claude) |
| Frontend: Next.js 16, React 19, Tailwind 4 | Full journey from sign-up to cited answers; live processing status; same-origin API proxy; in-memory access token with single-flight refresh; responsive to 390 px |
| Ops | One-command start/stop scripts with health checks; checksum-pinned Qdrant installer; least-privilege database role; optional Docker Compose for the data services |

## Engineering decisions worth talking about
Each has an ADR in `docs/adr/` with the alternatives and the measurements.

1. **PostgreSQL as the job queue instead of Kafka/Redis** (ADR-0002, ADR-0010). The upload and its job are written
   in one transaction, so a job can never be lost or orphaned. Redis and Kafka were measured on this machine and
   rejected: they would add RAM and failure modes for a throughput the system does not need.
2. **Vectors are never trusted for authorization.** Qdrant is filtered by workspace, but every hit is re-loaded from
   PostgreSQL and re-authorized; a test simulates a broken vector filter and proves nothing leaks.
3. **Grounding enforced in code, not in the prompt.** Citations are validated twice (AI service and backend); an
   invented `[7]` is removed. If no passage clears the calibrated threshold, no model is called at all.
4. **Local embeddings and a native Qdrant binary** (ADR-0008, ADR-0009): free, private, and ~1.5 GB less RAM than the
   Docker setup. Thresholds were calibrated on real query/passage pairs (correct passage ranked first 12/12).
5. **Free by default** (ADR-0011): an extractive answer mode that cannot hallucinate, with Claude as a configuration
   switch. The whole system, including every test, runs without a paid account.

## Bugs the tests found (good interview stories)
- **Reloading the page logged users out.** Browser tests showed a reload aborting an in-flight token refresh: the
  browser never stored the rotated cookie, and reuse detection treated the next request as theft. Fixed with a 30 s
  grace period for *rotated* tokens only, plus a migration recording why each token was revoked.
- **Uploads of 10–20 MB failed only through the UI.** A manual 18 MB upload returned 500 via Next.js but 201
  directly. Cause: the proxy's 10 MB default body limit. Fixed and covered by a 12 MB browser test.
- **Qdrant payload indexes silently missing on Windows.** The deep OneDrive path exceeded MAX_PATH. Storage moved
  out of the repo, and the AI service now verifies and repairs indexes on first use.
- **Guards proven to guard.** The ArchUnit rules and the single-flight refresh test were each run against a planted
  defect to confirm they fail.

## Numbers
| Metric | Value |
|---|---|
| Automated tests | 12 backend unit + 61 integration (embedded PostgreSQL 18.7), 42 pytest, 13 Vitest, 5 Playwright journeys, 16-check live API script |
| Processing time | PDF/DOCX/MD processed in ~4.2 s warm |
| Memory, whole stack idle | backend 330 MB, AI service 306 MB (model loaded), Qdrant 48 MB |
| Search calibration | relevant pairs 0.577–0.875, unrelated p90 0.488; correct passage first 12/12 |

## CV bullets (pick 3–4)
- Built Nexus, a full-stack RAG knowledge platform (Spring Boot 4, PostgreSQL 18, FastAPI, Qdrant, Next.js 16) that
  answers questions only from a user's own documents, with page-level citations validated in code.
- Designed a durable PostgreSQL job queue (`SKIP LOCKED`, leases, crash recovery, retries with jitter) for document
  processing, choosing it over Kafka/Redis after measuring their cost on the target hardware.
- Secured a multi-tenant API with rotating refresh tokens and reuse detection, a single authorization choke point, and
  re-authorization of every vector-search hit against PostgreSQL; enforced module boundaries with ArchUnit.
- Kept the whole stack under 1 GB of RAM using local ONNX embeddings and a native vector store, and covered it with
  130+ automated tests; end-to-end testing against the real stack found 3 bugs that unit tests missed, each now
  fixed and regression-tested.

## 5-minute demo script
1. `.\scripts\start-nexus.ps1`, open http://127.0.0.1:3000, register.
2. Create a workspace and a project; upload a PDF and a Markdown file. Point out the live status
   (queued → extracting → … → completed) and that a renamed `.exe` → `.pdf` is rejected.
3. **Search** tab: query with words that do *not* appear in the document; show the hit and its page number.
4. **Conversations**: ask a question the documents answer → answer with `[1]` citations; click one to see the passage.
   Then ask something off-topic → "could not find", no citations.
5. Open the same workspace URL as a second user in a private window → "not found".
6. Close with the architecture diagram (README) and one decision from the list above.

## Honest limits (say them before you are asked)
- Single-machine design: rate limits and login lockout are in-memory, per process.
- The Claude answer path is unit-tested with a stubbed SDK but has not been run live (needs a paid key).
- Tested in Edge/Chromium only; no CI pipeline yet; English-focused embedding model.
