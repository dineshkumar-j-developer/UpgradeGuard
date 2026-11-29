# UpgradeGuard - Database Design

**Project:** UpgradeGuard  
**Scope:** Java + Maven MVP  
**Shared context and sources:** See `00_START_HERE.md` and `11_RESEARCH_REFERENCES.md`.

# Document 4 - Database Design

## 4.1 Design principles

- PostgreSQL is the source of truth for users, GitHub installations, repositories, jobs, dependency snapshots and findings.
- Use UUID primary keys for internal entities; preserve GitHub's numeric IDs separately as unique external identifiers.
- Store tool-specific raw output in JSONB only when useful; keep important queryable fields in typed columns.
- Pin an analysis to an immutable repository commit SHA and immutable tool configuration snapshot.
- Never store access tokens or app private keys in ordinary plaintext columns. Use environment secrets or an encrypted secret store; persist only an external secret reference if needed.
- Findings and snapshots are append-only per job so historical reports remain explainable.

## 4.2 Entity relationship diagram

```mermaid
erDiagram
    APP_USER ||--o{ REPOSITORY : owns_or_accesses
    GITHUB_INSTALLATION ||--o{ REPOSITORY : grants_access
    APP_USER ||--o{ ANALYSIS_JOB : requests
    REPOSITORY ||--o{ ANALYSIS_JOB : analyzed_in
    ANALYSIS_JOB ||--o{ DEPENDENCY_SNAPSHOT : creates
    DEPENDENCY_SNAPSHOT ||--o{ DEPENDENCY_NODE : contains
    DEPENDENCY_NODE ||--o{ DEPENDENCY_EDGE : parent_of
    ANALYSIS_JOB ||--o{ API_CHANGE : detects
    API_CHANGE ||--o{ SOURCE_USAGE : matched_to
    ANALYSIS_JOB ||--o{ VALIDATION_EXECUTION : validates
    ANALYSIS_JOB ||--|| ANALYSIS_REPORT : produces
    ANALYSIS_JOB ||--o{ AUDIT_EVENT : records
```

## 4.3 Main tables

### `app_user`

- `id UUID PK`
- `github_user_id BIGINT UNIQUE NOT NULL`
- `github_login VARCHAR(100) NOT NULL`
- `display_name VARCHAR(200) NULL`
- `email VARCHAR(320) NULL`
- `created_at`, `updated_at TIMESTAMPTZ`

### `github_installation`

- `id UUID PK`
- `github_installation_id BIGINT UNIQUE NOT NULL`
- `account_login VARCHAR(100) NOT NULL`
- `account_type VARCHAR(30) NOT NULL` (`User` / `Organization`)
- `created_at`, `updated_at`

Do not add `access_token` to this table. Use GitHub App credentials from environment/secret manager and create short-lived installation access tokens when calling GitHub. GitHub documents that installation tokens expire after one hour. [R9]

### `repository`

- `id UUID PK`
- `github_repo_id BIGINT UNIQUE NOT NULL`
- `installation_id UUID FK NULL`
- `owner VARCHAR(100) NOT NULL`
- `name VARCHAR(100) NOT NULL`
- `default_branch VARCHAR(255) NULL`
- `is_private BOOLEAN NOT NULL`
- `html_url TEXT NOT NULL`
- `created_at`, `updated_at`

### `repository_access`

- `repository_id UUID FK`
- `user_id UUID FK`
- `access_role VARCHAR(30)`
- Composite PK (`repository_id`, `user_id`)

### `analysis_job`

- `id UUID PK`
- `repository_id UUID FK NOT NULL`
- `requested_by UUID FK NOT NULL`
- `commit_sha CHAR(40) NOT NULL`
- `pom_path TEXT NOT NULL`
- `group_id`, `artifact_id`, `baseline_version`, `target_version`
- `status VARCHAR(40) NOT NULL`
- `validation_requested BOOLEAN NOT NULL DEFAULT FALSE`
- `active_profiles JSONB NOT NULL DEFAULT '[]'`
- `idempotency_key VARCHAR(128) NOT NULL`
- `attempt INTEGER NOT NULL DEFAULT 0`
- `lease_owner VARCHAR(128) NULL`
- `lease_expires_at TIMESTAMPTZ NULL`
- `stage VARCHAR(50) NULL`
- `failure_code VARCHAR(80) NULL`
- `queued_at`, `started_at`, `completed_at`, `created_at`
- Unique key (`requested_by`, `idempotency_key`)

### `dependency_snapshot`

- `id UUID PK`
- `analysis_job_id UUID FK NOT NULL`
- `kind VARCHAR(20)` (`BASELINE` / `CANDIDATE`)
- `resolved_at TIMESTAMPTZ`
- `tool_name VARCHAR(80)`
- `tool_version VARCHAR(80)`
- `configuration JSONB`
- `resolution_status VARCHAR(30)`
- Unique (`analysis_job_id`, `kind`)

### `dependency_node`

- `id UUID PK`
- `snapshot_id UUID FK NOT NULL`
- `group_id`, `artifact_id`, `version`, `type`, `classifier`, `scope`
- `direct BOOLEAN NOT NULL`
- `optional BOOLEAN NOT NULL DEFAULT FALSE`
- `depth INTEGER NOT NULL`
- `selected BOOLEAN NOT NULL DEFAULT TRUE`
- `raw_evidence JSONB`
- Unique (`snapshot_id`, `group_id`, `artifact_id`, `version`, `type`, `classifier`, `scope`)

### `dependency_edge`

- `id UUID PK`
- `snapshot_id UUID FK NOT NULL`
- `parent_node_id UUID FK NULL` (NULL means project root)
- `child_node_id UUID FK NOT NULL`
- `path_ordinal INTEGER NOT NULL DEFAULT 0`
- `exclusion_applied BOOLEAN NOT NULL DEFAULT FALSE`

### `api_change`

- `id UUID PK`
- `analysis_job_id UUID FK NOT NULL`
- `group_id`, `artifact_id`, `old_version`, `new_version`
- `element_kind VARCHAR(30)` (`TYPE`, `METHOD`, `FIELD`, `CONSTRUCTOR`, etc.)
- `change_type VARCHAR(80)`
- `old_signature TEXT NULL`
- `new_signature TEXT NULL`
- `compatibility VARCHAR(40)`
- `tool_severity VARCHAR(30) NULL`
- `evidence JSONB NOT NULL`
- `created_at`

### `source_usage`

- `id UUID PK`
- `api_change_id UUID FK NOT NULL`
- `file_path TEXT NOT NULL`
- `line_number INTEGER NULL`
- `column_number INTEGER NULL`
- `symbol_signature TEXT NULL`
- `resolution_status VARCHAR(30) NOT NULL`
- `match_confidence VARCHAR(20) NOT NULL`
- `snippet_hash CHAR(64) NULL`
- `evidence JSONB`

### `validation_execution`

- `id UUID PK`
- `analysis_job_id UUID FK NOT NULL`
- `validation_type VARCHAR(30)` (`COMPILE`, `TEST`)
- `status VARCHAR(30) NOT NULL`
- `jdk_version VARCHAR(40) NULL`
- `maven_version VARCHAR(40) NULL`
- `command_template VARCHAR(200) NOT NULL`
- `exit_code INTEGER NULL`
- `duration_ms BIGINT NULL`
- `log_excerpt TEXT NULL`
- `runner_profile VARCHAR(80) NULL`
- `started_at`, `completed_at`

### `analysis_report`

- `id UUID PK`
- `analysis_job_id UUID UNIQUE FK NOT NULL`
- `report_status VARCHAR(40) NOT NULL`
- `confirmed_count INTEGER NOT NULL DEFAULT 0`
- `high_confidence_count INTEGER NOT NULL DEFAULT 0`
- `graph_conflict_count INTEGER NOT NULL DEFAULT 0`
- `warning_count INTEGER NOT NULL DEFAULT 0`
- `unknown_count INTEGER NOT NULL DEFAULT 0`
- `coverage JSONB NOT NULL`
- `summary TEXT NOT NULL`
- `generated_at TIMESTAMPTZ NOT NULL`

### `audit_event`

- `id UUID PK`
- `actor_user_id UUID FK NULL`
- `repository_id UUID FK NULL`
- `analysis_job_id UUID FK NULL`
- `event_type VARCHAR(80) NOT NULL`
- `event_data JSONB NOT NULL DEFAULT '{}'`
- `created_at TIMESTAMPTZ NOT NULL`

## 4.4 Representative PostgreSQL DDL

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE app_user (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    github_user_id BIGINT NOT NULL UNIQUE,
    github_login VARCHAR(100) NOT NULL,
    display_name VARCHAR(200),
    email VARCHAR(320),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE github_installation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    github_installation_id BIGINT NOT NULL UNIQUE,
    account_login VARCHAR(100) NOT NULL,
    account_type VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE repository (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    github_repo_id BIGINT NOT NULL UNIQUE,
    installation_id UUID REFERENCES github_installation(id) ON DELETE SET NULL,
    owner VARCHAR(100) NOT NULL,
    name VARCHAR(100) NOT NULL,
    default_branch VARCHAR(255),
    is_private BOOLEAN NOT NULL DEFAULT FALSE,
    html_url TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE repository_access (
    repository_id UUID NOT NULL REFERENCES repository(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    access_role VARCHAR(30) NOT NULL DEFAULT 'READER',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (repository_id, user_id)
);

CREATE TABLE analysis_job (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    repository_id UUID NOT NULL REFERENCES repository(id) ON DELETE CASCADE,
    requested_by UUID NOT NULL REFERENCES app_user(id),
    commit_sha CHAR(40) NOT NULL,
    pom_path TEXT NOT NULL,
    group_id VARCHAR(255) NOT NULL,
    artifact_id VARCHAR(255) NOT NULL,
    baseline_version VARCHAR(120) NOT NULL,
    target_version VARCHAR(120) NOT NULL,
    status VARCHAR(40) NOT NULL,
    validation_requested BOOLEAN NOT NULL DEFAULT FALSE,
    active_profiles JSONB NOT NULL DEFAULT '[]'::jsonb,
    idempotency_key VARCHAR(128) NOT NULL,
    attempt INTEGER NOT NULL DEFAULT 0,
    lease_owner VARCHAR(128),
    lease_expires_at TIMESTAMPTZ,
    stage VARCHAR(50),
    failure_code VARCHAR(80),
    queued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_analysis_versions_differ CHECK (baseline_version <> target_version),
    CONSTRAINT uq_analysis_idempotency UNIQUE (requested_by, idempotency_key)
);

CREATE INDEX idx_analysis_job_status_queued
    ON analysis_job(status, queued_at);
CREATE INDEX idx_analysis_job_repo_created
    ON analysis_job(repository_id, created_at DESC);
CREATE INDEX idx_analysis_job_lease
    ON analysis_job(lease_expires_at)
    WHERE status NOT IN ('SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED');

CREATE TABLE dependency_snapshot (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    analysis_job_id UUID NOT NULL REFERENCES analysis_job(id) ON DELETE CASCADE,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('BASELINE', 'CANDIDATE')),
    resolved_at TIMESTAMPTZ,
    tool_name VARCHAR(80),
    tool_version VARCHAR(80),
    configuration JSONB NOT NULL DEFAULT '{}'::jsonb,
    resolution_status VARCHAR(30) NOT NULL,
    CONSTRAINT uq_snapshot_job_kind UNIQUE (analysis_job_id, kind)
);

CREATE TABLE dependency_node (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_id UUID NOT NULL REFERENCES dependency_snapshot(id) ON DELETE CASCADE,
    group_id VARCHAR(255) NOT NULL,
    artifact_id VARCHAR(255) NOT NULL,
    version VARCHAR(120) NOT NULL,
    type VARCHAR(40) NOT NULL DEFAULT 'jar',
    classifier VARCHAR(80) NOT NULL DEFAULT '',
    scope VARCHAR(40) NOT NULL DEFAULT 'compile',
    direct BOOLEAN NOT NULL,
    optional BOOLEAN NOT NULL DEFAULT FALSE,
    depth INTEGER NOT NULL DEFAULT 0,
    selected BOOLEAN NOT NULL DEFAULT TRUE,
    raw_evidence JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT uq_dependency_node UNIQUE
      (snapshot_id, group_id, artifact_id, version, type, classifier, scope)
);
CREATE INDEX idx_dependency_node_ga
    ON dependency_node(group_id, artifact_id);

CREATE TABLE dependency_edge (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_id UUID NOT NULL REFERENCES dependency_snapshot(id) ON DELETE CASCADE,
    parent_node_id UUID REFERENCES dependency_node(id) ON DELETE CASCADE,
    child_node_id UUID NOT NULL REFERENCES dependency_node(id) ON DELETE CASCADE,
    path_ordinal INTEGER NOT NULL DEFAULT 0,
    exclusion_applied BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_dependency_edge_child ON dependency_edge(child_node_id);

CREATE TABLE api_change (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    analysis_job_id UUID NOT NULL REFERENCES analysis_job(id) ON DELETE CASCADE,
    group_id VARCHAR(255) NOT NULL,
    artifact_id VARCHAR(255) NOT NULL,
    old_version VARCHAR(120) NOT NULL,
    new_version VARCHAR(120) NOT NULL,
    element_kind VARCHAR(30) NOT NULL,
    change_type VARCHAR(80) NOT NULL,
    old_signature TEXT,
    new_signature TEXT,
    compatibility VARCHAR(40) NOT NULL,
    tool_severity VARCHAR(30),
    evidence JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_api_change_job_compat ON api_change(analysis_job_id, compatibility);

CREATE TABLE source_usage (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    api_change_id UUID NOT NULL REFERENCES api_change(id) ON DELETE CASCADE,
    file_path TEXT NOT NULL,
    line_number INTEGER,
    column_number INTEGER,
    symbol_signature TEXT,
    resolution_status VARCHAR(30) NOT NULL,
    match_confidence VARCHAR(20) NOT NULL,
    snippet_hash CHAR(64),
    evidence JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX idx_source_usage_change ON source_usage(api_change_id);
CREATE INDEX idx_source_usage_file ON source_usage(file_path);

CREATE TABLE validation_execution (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    analysis_job_id UUID NOT NULL REFERENCES analysis_job(id) ON DELETE CASCADE,
    validation_type VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL,
    jdk_version VARCHAR(40),
    maven_version VARCHAR(40),
    command_template VARCHAR(200) NOT NULL,
    exit_code INTEGER,
    duration_ms BIGINT,
    log_excerpt TEXT,
    runner_profile VARCHAR(80),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
);
CREATE INDEX idx_validation_job ON validation_execution(analysis_job_id);

CREATE TABLE analysis_report (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    analysis_job_id UUID NOT NULL UNIQUE REFERENCES analysis_job(id) ON DELETE CASCADE,
    report_status VARCHAR(40) NOT NULL,
    confirmed_count INTEGER NOT NULL DEFAULT 0,
    high_confidence_count INTEGER NOT NULL DEFAULT 0,
    graph_conflict_count INTEGER NOT NULL DEFAULT 0,
    warning_count INTEGER NOT NULL DEFAULT 0,
    unknown_count INTEGER NOT NULL DEFAULT 0,
    coverage JSONB NOT NULL DEFAULT '{}'::jsonb,
    summary TEXT NOT NULL,
    generated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE audit_event (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id UUID REFERENCES app_user(id) ON DELETE SET NULL,
    repository_id UUID REFERENCES repository(id) ON DELETE SET NULL,
    analysis_job_id UUID REFERENCES analysis_job(id) ON DELETE SET NULL,
    event_type VARCHAR(80) NOT NULL,
    event_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_event_created ON audit_event(created_at DESC);
CREATE INDEX idx_audit_event_job ON audit_event(analysis_job_id);
```

## 4.5 Indexing and query patterns

- `analysis_job(status, queued_at)` supports worker polling.
- `analysis_job(repository_id, created_at DESC)` supports repository history.
- `dependency_node(group_id, artifact_id)` supports dependency lookup.
- `api_change(analysis_job_id, compatibility)` supports report summaries.
- `source_usage(api_change_id)` supports finding detail views.
- `audit_event(created_at DESC)` supports recent audit history.
- Add JSONB GIN indexes only when a real query uses a JSONB field; do not index every evidence blob.

## 4.6 Data lifecycle and retention

- Keep report metadata and findings for the demo/project lifetime.
- Store only bounded logs (e.g. 200 KB excerpt per validation) in PostgreSQL for MVP.
- Delete ephemeral source workspaces immediately after the job completes or expires.
- Offer repository disconnect and data deletion; cascade analysis history only after explicit confirmation.
- Never persist raw GitHub tokens. Rotate app secrets outside the database.
- If later using object storage for full logs/artifacts, store object key and checksum in the database, enforce private access and expiry.

## 4.7 Migration strategy

Use Flyway migrations (`V1__initial_schema.sql`, `V2__add_worker_leases.sql`, etc.). Never change a migration that has already been applied to a shared environment; add a new migration. Use PostgreSQL constraints for invariants such as distinct baseline/target versions and unique idempotency keys.

---
