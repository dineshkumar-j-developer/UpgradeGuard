# ADR-002: REST API Versioning and Response Standards

- **Status:** Proposed (Requires Team Approval)
- **Date:** 2026-12-28 (Revised in Phase 2 Review)
- **Owner:** Member 1 (Backend) & Member 2 (Frontend)

## Context
The canonical repository currently exposes unversioned endpoints (`/api/projects`, `/api/projects/{projectId}/repositories`, `/api/dependencies/*`) returning raw DTOs/lists and Spring `ProblemDetail` errors. Meanwhile, `UG-DOC-03` used example prefixed IDs (`prj_123`) while PostgreSQL tables (`V1`, `V2`, `UG-DOC-04`) use `UUID` primary keys.

## Problem
How should we standardize API versioning, response envelopes, error formats, pagination, and resource identifier formats so frontend, backend, and database stay 100% consistent?

## Options Considered
1. **Adopt `/api/v1` Standard Envelope (`{ data, meta }` / `{ error }`) with Canonical UUIDv4 Strings**
   - All new/migrated endpoints live under `/api/v1`.
   - Resource IDs are standard UUIDv4 strings (`format: uuid`, e.g., `550e8400-e29b-41d4-a716-446655440000`) matching PostgreSQL `UUID` columns directly.
2. **Prefixed Opaque IDs (`prj_...`, `job_...`) Mapped to UUIDs**
   - Adds translation/mapping boilerplate between every controller DTO and JPA entity.
3. **Keep Prototype `/api/*` Envelope (`{ success, message, data, diagnostics }`)**
   - Diverges from `UG-DOC-03` and lacks `requestId` / structured field `details` / pagination metadata.

## Recommended Decision
Adopt **Option 1 (`/api/v1` with `{ data, meta }`, `{ error }`, and UUIDv4 string IDs)**:
- **Identifiers:** All resource IDs (`userId`, `projectId`, `repositoryId`, `jobId`, `analysisId`, `reportId`) are **UUIDv4 strings** (`type: string, format: uuid`) across PostgreSQL, Java DTOs, OpenAPI, and TypeScript types.
- **Success Envelope:** `{ "data": <T>, "meta": { "requestId": "<uuid>", "pagination": { ... } } }`.
- **Error Envelope:** `{ "error": { "code": "<ERROR_CODE>", "message": "<summary>", "details": [{ "field": "...", "reason": "..." }], "requestId": "<uuid>" } }`.
- **Timestamps:** ISO-8601 UTC (`2026-12-28T15:00:00Z`).
- **Migration Compatibility:** Existing `/api/*` controllers remain untouched during Week 1–2 while `/api/v1/*` endpoints are built; legacy unauthenticated `/api/*` routes will be deprecated and removed before Week 8 release.

## Advantages and Disadvantages
- **Advantages:** Zero ID translation overhead between DB and API; strict OpenAPI 3.0 validation; clean contract boundary between M1 and M2.
- **Disadvantages:** Requires updating prototype frontend types/client from `{ success, data }` to `{ data, meta }` / `{ error }`.

## Security Implications
- Centralized `GlobalExceptionHandler` must sanitize error messages and never expose stack traces, SQL errors, internal hostnames, or tokens.
- Unauthorized cross-user resource lookups return `404 Not Found` (non-enumerating).

## Implementation Impact
- Publish `docs/api/openapi.yaml` and UUIDv4 fixtures (`docs/api/examples/`) in Week 1 (`UG-005`).
- Validate OpenAPI schema in CI (`UG-012`).
