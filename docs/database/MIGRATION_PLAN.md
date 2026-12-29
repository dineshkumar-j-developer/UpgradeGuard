# UpgradeGuard — Database Migration Implementation Plan

**Baseline:** `UG-DOC-04` (Database Implementation Specification), `ADR-001`, `ADR-003`, `ADR-005`, `ADR-008`  
**Database Engine:** PostgreSQL 18 (`compose.yml`)  
**Migration Tool:** Flyway (`spring.jpa.hibernate.ddl-auto=validate`)  
**Legacy Supersession:** Supersedes `UpgradeGuard docs/initial_schema.sql` (`app_user`, `repository`, etc.).

---

## 1. Non-Negotiable Migration Rules
1. **Preserve `V1` and `V2`:** Never edit `V1__create_projects_table.sql` (`projects`) or `V2__create_repository_connections_table.sql` (`repository_connections`).
2. **Forward-Only Evolution:** All schema changes must be delivered as new `V3__*.sql`+ Flyway migrations.
3. **Strict Dependency Ordering:** `V5` (`analysis_jobs`) **must** be applied before `V6` (`analysis_runs`) and `V7` (`dependency_snapshots`). Therefore, `V5`, `V6`, and `V7` schema migrations are all scheduled in **Week 3 (`UG-016`)**, while full worker polling, leases, heartbeats, retries, and recovery are implemented in **Week 6 (`UG-032`, `UG-033`)**.
4. **No Auto-DDL:** Keep `spring.jpa.hibernate.ddl-auto: validate` in all environments.
5. **No Plaintext Secrets:** Store only Argon2id/bcrypt password hashes, SHA-256 hashed refresh tokens, and AES-256-GCM encrypted GitHub grant tokens.

---

## 2. Existing Baseline (Preserved)
- **`V1__create_projects_table.sql`:** `projects(id UUID PK, name VARCHAR(120), description TEXT, repository_url TEXT, created_at TIMESTAMPTZ, updated_at TIMESTAMPTZ)`.
- **`V2__create_repository_connections_table.sql`:** `repository_connections(id UUID PK, project_id UUID FK -> projects(id) ON DELETE CASCADE, repository_url VARCHAR(2048), provider VARCHAR(30), connected_at TIMESTAMPTZ)`.

---

## 3. Planned Flyway Migrations (`V3`–`V10`)

### `V3__create_users_refresh_tokens_and_audit.sql` (Week 2 — `UG-007`)
- **`users`**:
  - `id UUID PRIMARY KEY`
  - `email VARCHAR(320) NOT NULL UNIQUE` (normalized lowercase)
  - `password_hash VARCHAR(255) NOT NULL`
  - `display_name VARCHAR(120) NOT NULL`
  - `role VARCHAR(30) NOT NULL DEFAULT 'USER'` (`CHECK (role IN ('USER', 'ADMIN'))`)
  - `status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE'` (`CHECK (status IN ('ACTIVE', 'DISABLED'))`)
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
- **`refresh_tokens` (rotation + reuse detection)**:
  - `id UUID PRIMARY KEY`
  - `user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE`
  - `token_family_id UUID NOT NULL`
  - `token_hash CHAR(64) NOT NULL UNIQUE` (SHA-256 of opaque refresh token)
  - `replaced_by_token_id UUID REFERENCES refresh_tokens(id) ON DELETE SET NULL`
  - `expires_at TIMESTAMPTZ NOT NULL`
  - `revoked_at TIMESTAMPTZ`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Indexes:
    - `idx_refresh_tokens_user_active ON refresh_tokens(user_id, expires_at) WHERE revoked_at IS NULL`
    - `idx_refresh_tokens_family ON refresh_tokens(token_family_id)`
- **`audit_events` (required in `V3` for `UG-007` refresh-token reuse-detection auditing)**:
  - `id UUID PRIMARY KEY`, `actor_user_id UUID REFERENCES users(id) ON DELETE SET NULL`, `event_type VARCHAR(60) NOT NULL`, `resource_type VARCHAR(60)`, `resource_id VARCHAR(64)`, `metadata JSONB NOT NULL DEFAULT '{}'::jsonb`, `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Index: `idx_audit_actor_created ON audit_events(actor_user_id, created_at DESC)`

### `V4__add_project_ownership_and_github_installations.sql` (Week 2 — `UG-008`, `UG-010`)
- **`projects` alterations**:
  - Add `owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE`, `deleted_at TIMESTAMPTZ`.
  - Index: `idx_projects_owner_created ON projects(owner_user_id, created_at DESC) WHERE deleted_at IS NULL`.
- **`github_installations` (App-level installation metadata — `ADR-008`)**:
  - `id UUID PRIMARY KEY`
  - `github_installation_id BIGINT NOT NULL UNIQUE`
  - `account_login VARCHAR(100) NOT NULL`, `account_type VARCHAR(30) NOT NULL`
  - `status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE'` (`CHECK (status IN ('ACTIVE', 'SUSPENDED', 'UNINSTALLED'))`)
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
- **`user_github_grants` (User-to-Installation OAuth association + encrypted tokens — `ADR-008`)**:
  - `id UUID PRIMARY KEY`
  - `user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE`
  - `installation_id UUID NOT NULL REFERENCES github_installations(id) ON DELETE CASCADE`
  - `encrypted_access_token TEXT NOT NULL` (AES-256-GCM ciphertext)
  - `encrypted_refresh_token TEXT` (AES-256-GCM ciphertext)
  - `token_expires_at TIMESTAMPTZ`
  - `status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE'` (`CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED'))`)
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Uniqueness: `uq_user_github_grant UNIQUE (user_id, installation_id)`
  - Index: `idx_user_github_grants_status ON user_github_grants(user_id, status)`
- **`github_oauth_states` (Single-use CSRF state nonces for OAuth callback)**:
  - `state_hash CHAR(64) PRIMARY KEY`, `user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE`, `expires_at TIMESTAMPTZ NOT NULL`
- **`repository_connections` alterations**:
  - Add `installation_id UUID REFERENCES github_installations(id) ON DELETE SET NULL`, `grant_id UUID REFERENCES user_github_grants(id) ON DELETE SET NULL`, `provider_repository_id VARCHAR(64)`, `owner_login VARCHAR(100)`, `repository_name VARCHAR(100)`, `default_branch VARCHAR(255)`, `connection_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE'` (`CHECK (connection_status IN ('ACTIVE', 'REVOKED', 'DISCONNECTED'))`).
  - Uniqueness: `uq_repo_conn_project_provider_id UNIQUE (project_id, provider, provider_repository_id)`
  - Index: `idx_repo_conn_project_status ON repository_connections(project_id, connection_status)`

### `V5__create_analysis_jobs_and_events.sql` (Week 3 Schema — `UG-016`; Week 6 Worker Lifecycle — `UG-032`, `UG-033`)
- **`analysis_jobs`**:
  - `id UUID PRIMARY KEY`
  - `repository_id UUID NOT NULL REFERENCES repository_connections(id) ON DELETE CASCADE`
  - `requested_by_user_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT`
  - `requested_ref VARCHAR(255) NOT NULL`
  - `resolved_commit_sha CHAR(40)`
  - `status VARCHAR(30) NOT NULL` (`CHECK (status IN ('QUEUED','RUNNING','RETRY_WAIT','CANCEL_REQUESTED','SUCCEEDED','FAILED','CANCELLED'))`)
  - `stage VARCHAR(50)`
  - `idempotency_key VARCHAR(128)`
  - `options_json JSONB NOT NULL DEFAULT '{}'::jsonb`
  - `attempt_count INTEGER NOT NULL DEFAULT 0`, `max_attempts INTEGER NOT NULL DEFAULT 3`
  - `available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - `lease_owner VARCHAR(128)`, `lease_expires_at TIMESTAMPTZ`, `heartbeat_at TIMESTAMPTZ`
  - `cancellation_requested_at TIMESTAMPTZ`
  - `error_code VARCHAR(80)`
  - `version BIGINT NOT NULL DEFAULT 0`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`, `started_at TIMESTAMPTZ`, `finished_at TIMESTAMPTZ`
  - Uniqueness: `uq_jobs_user_idempotency UNIQUE (requested_by_user_id, idempotency_key)`
  - Indexes:
    - `idx_jobs_claim ON analysis_jobs(status, available_at) WHERE status IN ('QUEUED', 'RETRY_WAIT')`
    - `idx_jobs_lease_expiry ON analysis_jobs(lease_expires_at) WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')`
    - `idx_jobs_repo_created ON analysis_jobs(repository_id, created_at DESC)`
- **`analysis_job_events`**:
  - `id UUID PRIMARY KEY`, `job_id UUID NOT NULL REFERENCES analysis_jobs(id) ON DELETE CASCADE`, `sequence_no INTEGER NOT NULL`, `event_type VARCHAR(40) NOT NULL`, `stage VARCHAR(50)`, `safe_message TEXT NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Uniqueness: `uq_job_events_seq UNIQUE (job_id, sequence_no)`

### `V6__create_analysis_runs.sql` (Week 3 — `UG-016`)
- **`analysis_runs`**:
  - `id UUID PRIMARY KEY`
  - `job_id UUID NOT NULL UNIQUE REFERENCES analysis_jobs(id) ON DELETE CASCADE`
  - `commit_sha CHAR(40) NOT NULL`
  - `engine_version VARCHAR(40) NOT NULL`, `java_version VARCHAR(40)`, `maven_version VARCHAR(40)`
  - `source_manifest_hash CHAR(64)`
  - `outcome VARCHAR(30) NOT NULL` (`CHECK (outcome IN ('SUCCEEDED','PARTIAL','FAILED'))`)
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Index: `idx_analysis_runs_commit ON analysis_runs(commit_sha)`

### `V7__create_dependency_snapshots_nodes_edges.sql` (Week 3 — `UG-016`)
- **`dependency_snapshots`**:
  - `id UUID PRIMARY KEY`, `analysis_run_id UUID NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE`, `snapshot_role VARCHAR(20) NOT NULL` (`CHECK (snapshot_role IN ('BASELINE','CANDIDATE'))`), `context_key VARCHAR(120) NOT NULL`, `jdk_version VARCHAR(40)`, `os_family VARCHAR(40)`, `active_profiles JSONB NOT NULL DEFAULT '[]'::jsonb`, `diagnostics JSONB NOT NULL DEFAULT '[]'::jsonb`, `complete BOOLEAN NOT NULL DEFAULT TRUE`, `created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
  - Uniqueness: `uq_snapshot_run_role_ctx UNIQUE (analysis_run_id, snapshot_role, context_key)`
- **`dependency_nodes`**:
  - `id UUID PRIMARY KEY`, `snapshot_id UUID NOT NULL REFERENCES dependency_snapshots(id) ON DELETE CASCADE`, `group_id VARCHAR(255) NOT NULL`, `artifact_id VARCHAR(255) NOT NULL`, `version VARCHAR(120)`, `packaging VARCHAR(40)`, `classifier VARCHAR(80)`, `scope VARCHAR(30)`, `is_root BOOLEAN NOT NULL DEFAULT FALSE`, `is_direct BOOLEAN NOT NULL DEFAULT FALSE`, `is_optional BOOLEAN NOT NULL DEFAULT FALSE`, `resolution_status VARCHAR(30) NOT NULL` (`CHECK (resolution_status IN ('RESOLVED','UNRESOLVED','CONFLICT_LOST'))`), `source_pom_path TEXT`
  - Index: `idx_dep_nodes_snapshot_coords ON dependency_nodes(snapshot_id, group_id, artifact_id, version)`
- **`dependency_edges`**:
  - `id UUID PRIMARY KEY`, `snapshot_id UUID NOT NULL REFERENCES dependency_snapshots(id) ON DELETE CASCADE`, `from_node_id UUID NOT NULL REFERENCES dependency_nodes(id) ON DELETE CASCADE`, `to_node_id UUID NOT NULL REFERENCES dependency_nodes(id) ON DELETE CASCADE`, `scope VARCHAR(30)`, `is_optional BOOLEAN NOT NULL DEFAULT FALSE`, `declaration_path TEXT`, `mediation_metadata JSONB`
  - Indexes: `idx_dep_edges_from ON dependency_edges(snapshot_id, from_node_id)`, `idx_dep_edges_to ON dependency_edges(snapshot_id, to_node_id)`

### `V8__create_candidates_diffs_and_impact.sql` (Week 4 / Week 5 — `UG-021`, `UG-026`–`UG-028`)
- **`upgrade_candidates`**: `id UUID PK`, `analysis_run_id UUID FK -> analysis_runs(id) ON DELETE CASCADE`, `group_id`, `artifact_id`, `current_version`, `candidate_version`, `update_type`, `metadata_source`, `rationale`.
- **`dependency_diffs`**: `id UUID PK`, `analysis_run_id UUID FK -> analysis_runs(id) ON DELETE CASCADE`, `context_key`, `group_id`, `artifact_id`, `change_type`, `from_version`, `to_version`, `origin_type`.
- **`impact_findings`**: `id UUID PK`, `analysis_run_id UUID FK -> analysis_runs(id) ON DELETE CASCADE`, `finding_type`, `severity`, `confidence` (`HIGH`,`MEDIUM`,`LOW`,`UNKNOWN`), `title`, `description`, `evidence JSONB`, `affected_dependency`, `affected_symbols JSONB`, `recommendation`, `analyzer_version`.
  - Index: `idx_impact_findings_run_sev ON impact_findings(analysis_run_id, severity)`.

### `V9__create_validation_and_reports.sql` (Week 6 / Week 7 — `UG-035`, `UG-038`)
- **`validation_executions`**: `id UUID PK`, `analysis_run_id UUID FK -> analysis_runs(id) ON DELETE CASCADE`, `sandbox_image_digest`, `command_profile`, `status` (`NOT_REQUESTED`,`NOT_PERFORMED`,`SKIPPED`,`BLOCKED`,`PASSED`,`FAILED`,`TIMED_OUT`), `exit_code`, `timeout_flag BOOLEAN`, `resource_summary JSONB`, `sanitized_log_key`, `started_at`, `finished_at`.
- **`reports`**: `id UUID PK`, `analysis_run_id UUID FK -> analysis_runs(id) ON DELETE CASCADE`, `format` (`PDF`), `status` (`GENERATING`,`READY`,`FAILED`,`EXPIRED`), `object_key`, `sha256_checksum CHAR(64)`, `generated_at`, `expires_at`.
  - Index: `idx_reports_run_status ON reports(analysis_run_id, status)`.

### `V10__retention_and_operational_indexes.sql` (Week 7 — `UG-040`)
- Reserved for retention policies and operational query-plan indexes (e.g., `audit_events(event_type, created_at DESC)`).

---

## 4. Transactional Job Claiming & Concurrency Protection
1. **Atomic Claim (`SKIP LOCKED`):**
   ```sql
   UPDATE analysis_jobs
   SET status = 'RUNNING',
       lease_owner = :workerId,
       lease_expires_at = CURRENT_TIMESTAMP + INTERVAL '120 seconds',
       heartbeat_at = CURRENT_TIMESTAMP,
       started_at = COALESCE(started_at, CURRENT_TIMESTAMP),
       attempt_count = attempt_count + 1,
       version = version + 1
   WHERE id = (
       SELECT id FROM analysis_jobs
       WHERE status IN ('QUEUED', 'RETRY_WAIT')
         AND available_at <= CURRENT_TIMESTAMP
       ORDER BY available_at ASC
       FOR UPDATE SKIP LOCKED
       LIMIT 1
   )
   RETURNING *;
   ```
2. **Heartbeat & Lease Expiry:** Workers renew `lease_expires_at` every 30s while `status = 'RUNNING'` and `lease_owner = :workerId`. A reaper transitions expired leases (`lease_expires_at < CURRENT_TIMESTAMP`) to `RETRY_WAIT` (with exponential backoff) or `FAILED` if `attempt_count >= max_attempts`.
3. **No Long Transactions:** Database transactions wrap only state transitions and snapshot writes—never GitHub HTTP calls or Maven/Docker execution.
