# ADR-0002: PostgreSQL-backed job queue instead of Kafka/RabbitMQ (initially)

**Status:** Accepted (2026-11-30); implementation in Phase 7

## Context
Document processing (extract → chunk → embed → index) must survive browser disconnects, crashes and
restarts, and it must retry transient failures. The machine cannot comfortably run a broker in addition to everything else.

## Options
1. **Kafka**: durable log, high throughput; a JVM broker (500 MB+), and far beyond our volume.
2. **RabbitMQ**: a good fit for work queues, but adds a container, a second source of truth and the
   dual-write problem (DB commit + publish), which needs an outbox to solve.
3. **PostgreSQL table as the queue**: the job row is inserted in the *same transaction* as the document,
   so there is no dual write. Workers claim jobs with `SELECT ... FOR UPDATE SKIP LOCKED`.

## Decision
Option 3. A `processing_jobs` table with explicit states, `attempts/max_attempts`, `run_after` for backoff
and `locked_until` as a lease, so that jobs held by a crashed worker are reclaimed after restart.

## Consequences
+ Atomic: a document is never saved without its job, and vice versa.
+ No extra infrastructure. Job state is queryable with SQL for the status UI.
− Polling adds latency (about a second) and DB load; fine at personal scale.
− Throughput is limited by PostgreSQL. Phase 12 revisits this with measurements before adding a broker.
