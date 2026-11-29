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
