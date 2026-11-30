# ADR-0010: Evaluate Redis and Kafka; adopt neither for now

**Status:** Accepted (2026-11-30, Phase 12)

The specification lists Redis and Kafka as optional, to be added only if a measured requirement justifies them.
This ADR records the evaluation.

## What the current design handles, with evidence
| Concern | Current solution | Evidence |
|---|---|---|
| Durable async processing | PostgreSQL job table, `FOR UPDATE SKIP LOCKED`, leases, backoff (ADR-0002) | `ProcessingIT`: crash recovery, 6 concurrent claimers never share a job, retries, attempt limits |
| Atomic "document + job" | Same DB transaction, so the dual-write problem never arises | `ProcessingIT.uploadEnqueuesAJob…` |
| Throughput | Bottleneck is embedding CPU (measured ~145 passages/s on this laptop), not the queue: a claim is one indexed `UPDATE` | live run: 3 documents processed in 4.2–5.2 s, warm |
| Latency to start a job | ≤ poll interval (2 s) | live runs |
| Session revocation | Refresh tokens in PostgreSQL (hashed, rotated); access tokens expire in 15 min | `AuthIT` |
| Login brute force | In-memory per-email lockout | `AuthIT.repeatedFailures…` |

## Redis
- **Would solve:** shared rate limiting/lockout and a denylist for access tokens across several backend instances;
  response caching.
- **Why not now:** Nexus runs as a single backend instance. Search is already fast (one local embedding plus one
  Qdrant query), so there is no measured latency problem for a cache to fix. Caching search results would also add
  an invalidation problem on every document change.
- **Cost here:** no official Windows build; Docker would add ~1.5 GB (WSL2 VM) on an 8 GB machine, or a third-party
  port would be needed.
- **Adopt when:** more than one backend instance runs (lockout and rate limits must be shared), or a measured
  hot path needs caching.

## Kafka
- **Would solve:** high-throughput, replayable event streams with many independent consumers.
- **Why not now:** one producer and one consumer, and the PostgreSQL queue gives transactional enqueue for free.
  Kafka would bring back the dual-write problem (an outbox would be needed) and add a JVM broker (~1 GB RAM estimated)
  plus operational work (topics, retention, consumer groups), all for a bottleneck that is CPU-bound embedding,
  not message delivery.
- **Adopt when:** several independent services must react to document events (e.g. notifications, analytics,
  re-indexing pipelines), job volume reaches levels where DB polling load is measurable (order of hundreds of jobs
  per second, *estimate*), or events must be replayed.

## Consequences
- Zero extra infrastructure; the whole stack runs in about 1 GB of RAM (measured: backend ~330 MB, AI service ~300 MB,
  Qdrant ~48 MB, Next.js production server ~150 MB *estimate*).
- `LoginThrottle` and `JobQueue` are the seams where a shared store or broker would be introduced later.
