# ADR-0001: Modular monolith for the main backend

**Status:** Accepted (2026-11-30)

## Context
Nexus has eight business areas (identity, workspaces, projects, documents, processing, knowledge,
conversations, platform). It is developed by one person on a laptop with ~7 GB RAM.

## Options
1. **Microservices** (one service per area): independent deployment, but every service needs its own JVM
   (~200 MB each), a network contract, distributed transactions and tracing. That is too much memory and complexity here.
2. **Unstructured monolith**: simple to start, but the boundaries erode, and it becomes hard to explain or extract later.
3. **Modular monolith**: one deployable, with explicit package-level modules and allowed dependencies.

## Decision
Option 3. One Spring Boot application with modules under `dev.nexus.<module>`, each using
`api / application / domain / persistence` layers. The allowed dependencies are listed in ARCHITECTURE.md §2.

## Consequences
+ One JVM, one transaction manager, simple local development and debugging.
+ Module seams make a later extraction possible if a real need appears.
− Boundaries are enforced by convention until an ArchUnit test is added.
− The Python AI service remains separate, for a language/ecosystem reason (ADR-0003), not for scale.
