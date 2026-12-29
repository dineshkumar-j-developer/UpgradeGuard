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

## REST APIs

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/analysis/run` | Executes end-to-end analysis and persists the result transactionally |
| `GET` | `/api/analysis` | Paginated analysis history with optional filters: `repositoryUrl`, `riskCategory`, `fromDate`, `toDate`, `page`, `size` (max 100), `sortBy`, `direction` |
| `GET` | `/api/analysis/{analysisId}` | Retrieves the complete stored `AnalysisResponse` deserialized from `JSONB` |
| `DELETE` | `/api/analysis/{analysisId}` | Deletes an analysis run and cascades to child tables (`204 No Content`) |

## Failure Handling

- Serialization, constraint violation, and database errors throw `AnalysisPersistenceException` (`500 Internal Server Error` RFC 7807 `ProblemDetail`) — persistence failures are never masked as successful saves.
- Missing `analysisId` throws `AnalysisNotFoundException` (`404 Not Found` `ProblemDetail`).

## Limitations

- Database integration tests against a live PostgreSQL instance require a running PostgreSQL server (not started during unit testing). Repository, JSONB serialization/deserialization, constraint violations, pagination, and HTTP error mapping are verified with deterministic unit and MockMvc tests.
