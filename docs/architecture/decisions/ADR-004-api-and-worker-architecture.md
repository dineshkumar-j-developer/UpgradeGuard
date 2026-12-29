# ADR-004: API and Background Worker Architecture

- **Status:** Accepted (Baseline from `UG-DOC-02`, pending team sign-off)
- **Date:** 2026-12-28
- **Owner:** Member 1 (Backend) & Member 3 (Infrastructure)

## Context
Running heavy Maven resolution, source parsing, and optional build validation inside HTTP request threads blocks the API, exhausts thread pools, and blurs trust boundaries.

## Problem
Should UpgradeGuard be split into separate microservices, run everything in one process, or separate API and worker runtime roles within a modular monolith?

## Options Considered
1. **Modular Monolith with Separate Runtime Profiles (`api` and `worker`)**
   - Single codebase and versioned artifact/image, started with `--spring.profiles.active=api` or `--spring.profiles.active=worker`.
   - API handles HTTP, auth, metadata, and job submission; Worker disables HTTP controllers (or exposes only internal health) and runs the job poller/analysis pipeline.
2. **Single Combined Process**
   - Analysis CPU/memory spikes degrade API responsiveness and risk OOM-killing the web server.
3. **Separate Microservices**
   - Premature distributed-system overhead, duplicated domain models, and slower 8-week MVP delivery.

## Recommended Decision
Adopt **Option 1 (Modular Monolith with Separated `api` and `worker` Runtime Roles)**:
- Clear internal module boundaries (`identity`, `github`, `project`, `repository`, `dependency`, `impact`, `job`, `report`, `validation`).
- API process **must never** execute Maven builds or untrusted repository code.
- Worker process runs with bounded `WORKER_CONCURRENCY` and fewer privileges than the API.

## Advantages and Disadvantages
- **Advantages:** Shared domain model and Flyway migrations; independent scaling/restarts of API and worker; isolates long-running analysis from HTTP latency.
- **Disadvantages:** Requires discipline to keep module boundaries clean and avoid accidental coupling to web classes in worker services.

## Security Implications
- Enforces the trust boundary (`UG-DOC-05`): API has no Docker socket or build execution capability.
- Worker credentials are scoped strictly to job execution and DB persistence.

## Implementation Impact
- Configure `application-api.yml` and `application-worker.yml` profiles (`UG-004`).
- Multi-stage `Dockerfile` supports both `api` and `worker` entrypoints (`UG-037`).
