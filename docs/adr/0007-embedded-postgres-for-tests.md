# ADR-0007: Integration tests use an embedded PostgreSQL 18, not a shared `nexus_test` database

**Status:** Accepted (2026-11-30)

## Context
Integration tests need a real PostgreSQL. H2 is not an option, because its dialect differs: no `FOR UPDATE SKIP LOCKED`
and different index behaviour. The usual alternative, Testcontainers, needs Docker (~1.5 GB RAM on this laptop).
A shared `nexus_test` database on the native server needs superuser setup on every machine and leaks state between runs.

## Decision
Use `io.zonky.test:embedded-postgres` with PostgreSQL **18.7** binaries (same major version as production).
`IntegrationTest` starts one instance per test JVM on a random port; Flyway migrates it like production.

## Consequences
+ `mvn verify` works on a fresh clone with no Docker and no passwords. Tests run against the real dialect and the real migrations.
+ Each run starts from an empty database.
− Adds about 5 s of start-up time and about 60 MB during tests. The binaries (~30 MB) are downloaded once into `~/.m2`.
− Tests do not exercise the native server's configuration; `scripts/setup-database.ps1` plus a manual start covers that.
