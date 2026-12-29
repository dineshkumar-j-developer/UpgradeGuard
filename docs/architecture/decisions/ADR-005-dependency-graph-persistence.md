# ADR-005: Dependency Graph Persistence Model

- **Status:** Proposed (Requires Team Approval)
- **Date:** 2026-12-28 (Revised in Phase 2 Review)
- **Owner:** Member 1 (Backend)

## Context
Canonical `ContextDependencyGraphService` and `MavenDependencyGraphResolver` resolve transitive graphs in memory, and the prototype compares before/after graphs and computes SHA-256 impact signatures. Production requires graphs and diffs to survive restarts and be queryable/paginated.

## Problem
How should resolved dependency graphs, multi-context snapshots, upgrade candidates, and before/after diffs be modeled and persisted in PostgreSQL?

## Options Considered
1. **Normalized Relational Snapshot Tables (`dependency_snapshots`, `dependency_nodes`, `dependency_edges`, `upgrade_candidates`, `dependency_diffs`)**
2. **Opaque JSONB Blob per Analysis Run**

## Recommended Decision
Adopt **Option 1 (Normalized Relational Snapshot Model)** aligned with `UG-DOC-04`:
- `V5` (`analysis_jobs`) is created in Week 3 before `V6` (`analysis_runs`) so `analysis_runs.job_id` has a valid foreign key.
- `V6` (`analysis_runs`) ties each run to an immutable `commit_sha`, `engine_version`, `java_version`, `maven_version`, and `options_json`.
- `V7` (`dependency_snapshots`, `dependency_nodes`, `dependency_edges`) stores normalized coordinates, `is_root`, `is_direct`, `is_optional`, `resolution_status` (`RESOLVED`, `UNRESOLVED`, `CONFLICT_LOST`), `source_pom_path`, and edge mediation metadata.
- `V8` (`upgrade_candidates`, `dependency_diffs`, `impact_findings`) stores upgrade targets, graph diffs, and explainable impact findings.

## Advantages and Disadvantages
- **Advantages:** Supports bounded/paginated graph retrieval (`UG-020`), deterministic graph comparison, and traceability from every finding back to exact coordinates and commit SHA.
- **Disadvantages:** Higher write volume for large multi-module graphs (mitigated via JDBC batch inserts).

## Security Implications
- Graph APIs enforce project ownership via `analysis_run -> analysis_job -> repository -> project -> owner_user_id`.
- Response payloads bound node/edge counts to prevent memory exhaustion.

## Implementation Impact
- `UG-016` (Week 3) delivers `V5`–`V7` migrations and snapshot persistence; `UG-019`–`UG-021` (Week 4) and `UG-026`–`UG-028` (Week 5) add `V8`.
