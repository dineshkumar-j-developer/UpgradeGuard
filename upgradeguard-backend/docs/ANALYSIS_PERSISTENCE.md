# Analysis Database Persistence

This document describes the PostgreSQL, Flyway, and JPA persistence layer for UpgradeGuard analysis runs.

## Flyway Migration

- `src/main/resources/db/migration/V5__create_analysis_tables.sql` *(renumbered from `V3__create_analysis_tables.sql` to resolve duplicate Flyway version `3` with `V3__create_users_refresh_tokens_and_audit.sql`)*

> **Existing Local Database Note:** If a local developer database already recorded `V3__create_analysis_tables.sql` in `flyway_schema_history`, do **not** run Flyway blindly against it. Recreate the disposable local database from scratch so `V1`–`V5` apply in order, or perform a manual schema-history reconciliation after backup.

### Tables

1. **`analysis_runs`**: top-level queryable summary metadata (`analysis_id` unique, `repository_url`, `commit_sha`, `overall_status`, `risk_category`, `risk_score`, `confidence_level`, context/validation counts, `risk_explanation`, `compatibility_note`, `created_at`) plus `full_result_json JSONB NOT NULL` storing the complete `AnalysisResponse` so original contexts, representative mappings, graph comparisons, impact signatures, validation evidence, and explanations are preserved verbatim.
   - Indexes: `repository_url`, `risk_category`, `created_at DESC`, `overall_status`.
2. **`analysis_upgrade_proposals`**: per-proposal relational records (`group_id`, `artifact_id`, `target_version`, `previous_version`, `updated_version`, `application_status`, `control_source`, `source_file`, `profile_id`, `property_name`, `message`) with `ON DELETE CASCADE`.
3. **`analysis_stage_executions`**: per-stage execution records (`stage_name`, `stage_status`, `duration_ms`, `detail`) with `ON DELETE CASCADE`.
4. **`analysis_diagnostics`**: diagnostic records (`source_file`, `severity`, `message`) with `ON DELETE CASCADE`.

## Phase 3 Integration: Snapshots, Ownership & Automatic Impact Findings

- **Migration**: `src/main/resources/db/migration/V9__link_analysis_runs_to_users_and_snapshots.sql` adds nullable `owner_user_id`, `snapshot_id` (original/primary snapshot), and `upgraded_snapshot_id` (optional upgraded snapshot) foreign keys on `analysis_runs` with `ON DELETE SET NULL` to prevent accidental cascade deletion of history and preserve all legacy records.
- **Indexes**: `idx_analysis_runs_owner_created`, `idx_analysis_runs_snapshot_id`, `idx_analysis_runs_upgraded_snapshot_id`.
- **Automatic persistence**: `AnalysisPersistenceService.save(response, ownerUserId, snapshotId, upgradedSnapshotId)` persists `GRAPH_CHANGE`, `API_COMPATIBILITY`, and `SOURCE_USAGE` findings in the same transaction via `ImpactFindingPersistenceService`, using deterministic SHA-256 deduplication. If `snapshotId` is absent, relational `impact_findings` persistence is safely skipped without failing the run.
- **History summaries**: `findHistoryForOwner(...)` attaches lightweight `ImpactFindingSummaryDto` counts using the JPQL aggregation query `ImpactFindingRepository.summarizeBySnapshotIdsAndOwnerUserId(...)` without loading full finding entities.
- **Ownership enforcement**: Authenticated requests to `GET /api/analysis`, `GET /api/analysis/{analysisId}`, `GET /api/analysis/{analysisId}/findings`, `DELETE /api/analysis/{analysisId}`, and `GET /api/v1/analyses/{analysisId}/findings` filter strictly by `owner_user_id`. Accessing another user's analysis returns `404 Analysis Not Found` to avoid leaking resource existence.

## REST APIs

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/analysis/run` | Executes end-to-end analysis and persists the result transactionally |
| `GET` | `/api/analysis` | Paginated analysis history (owner-scoped when authenticated, includes `findingSummary`) |
| `GET` | `/api/analysis/{analysisId}` | Retrieves the complete stored `AnalysisResponse` (owner-scoped when authenticated) |
| `GET` | `/api/analysis/{analysisId}/findings` | Owner-scoped persisted impact findings with optional filters: `dimension`, `riskCategory`, `findingCode`, `confidenceLevel` |
| `GET` | `/api/v1/analyses/{analysisId}/findings` | Same owner-scoped filtered findings wrapped in v1 `ApiEnvelope` |
| `DELETE` | `/api/analysis/{analysisId}` | Deletes an owned analysis run (`204 No Content`) |

## Failure Handling

- Serialization, constraint violation, and database errors throw `AnalysisPersistenceException` (`500 Internal Server Error` RFC 7807 `ProblemDetail`) — persistence failures are never masked as successful saves.
- Missing `analysisId` throws `AnalysisNotFoundException` (`404 Not Found` `ProblemDetail`).

## Phase 3.1 Authoritative Snapshot Relationship & Validation

- **Authoritative side**: `analysis_runs.snapshot_id` (original/baseline snapshot) and `analysis_runs.upgraded_snapshot_id` (optional upgraded snapshot).
- **Synchronized back-reference**: `dependency_snapshots.analysis_run_id` is updated in the same transaction whenever an analysis run links a snapshot.
- **Validation on `POST /api/analysis/run` and `AnalysisPersistenceService.save(...)`**:
  - `snapshotId` and `upgradedSnapshotId` are optional on `ValidationRequest` (omitting both preserves legacy behavior and safely skips relational `impact_findings` persistence).
  - Supplying either ID requires authentication (`ownerUserId != null`).
  - `upgradedSnapshotId` cannot be supplied without `snapshotId`, and both IDs must be distinct.
  - Both snapshots must exist and belong to the authenticated user (otherwise `404 Resource Not Found`, preventing cross-user existence leakage).
  - When both are supplied, both must belong to the same `repository_id`.
- **Running PostgreSQL integration tests**:
  ```powershell
  # Requires running PostgreSQL matching application-test.yml (DB_URL, DB_USERNAME, DB_PASSWORD)
  .\mvnw.cmd test -Dgroups=integration -DexcludedGroups=network,docker
  ```

## Limitations

- Database integration tests against a live PostgreSQL instance require a running PostgreSQL server (not started during unit testing). Repository, JSONB serialization/deserialization, constraint violations, pagination, and HTTP error mapping are verified with deterministic unit and MockMvc tests.
