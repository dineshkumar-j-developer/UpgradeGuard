CREATE TABLE dependency_snapshots (
    id UUID PRIMARY KEY,
    repository_id UUID NOT NULL REFERENCES repository_connections(id) ON DELETE CASCADE,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    analysis_run_id UUID REFERENCES analysis_runs(id) ON DELETE SET NULL,
    commit_sha VARCHAR(128),
    context_key VARCHAR(120) NOT NULL,
    status VARCHAR(30) NOT NULL,
    complete BOOLEAN NOT NULL DEFAULT FALSE,
    diagnostics_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_dep_snapshot_status CHECK (status IN ('COMPLETED', 'PARTIAL', 'FAILED'))
);

CREATE INDEX idx_dep_snapshots_repo_created
    ON dependency_snapshots (repository_id, created_at DESC);

CREATE INDEX idx_dep_snapshots_owner_created
    ON dependency_snapshots (owner_user_id, created_at DESC);

CREATE TABLE dependency_snapshot_modules (
    id UUID PRIMARY KEY,
    snapshot_id UUID NOT NULL REFERENCES dependency_snapshots(id) ON DELETE CASCADE,
    source_file VARCHAR(512) NOT NULL,
    module_coordinates VARCHAR(512),
    complete BOOLEAN NOT NULL DEFAULT FALSE,
    unresolved_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    conflicts_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    CONSTRAINT uq_dep_snapshot_module UNIQUE (snapshot_id, source_file)
);

CREATE INDEX idx_dep_snapshot_modules_snapshot
    ON dependency_snapshot_modules (snapshot_id);

CREATE TABLE dependency_snapshot_nodes (
    id UUID PRIMARY KEY,
    module_id UUID NOT NULL REFERENCES dependency_snapshot_modules(id) ON DELETE CASCADE,
    node_key VARCHAR(512) NOT NULL,
    group_id VARCHAR(255) NOT NULL,
    artifact_id VARCHAR(255) NOT NULL,
    version VARCHAR(120),
    packaging VARCHAR(40),
    classifier VARCHAR(80),
    scope VARCHAR(30),
    is_optional BOOLEAN NOT NULL DEFAULT FALSE,
    is_direct BOOLEAN NOT NULL DEFAULT FALSE,
    depth INTEGER NOT NULL DEFAULT 0,
    is_resolved BOOLEAN NOT NULL DEFAULT TRUE,
    parent_node_key VARCHAR(512),
    CONSTRAINT uq_dep_snapshot_node UNIQUE (module_id, node_key)
);

CREATE INDEX idx_dep_snapshot_nodes_coords
    ON dependency_snapshot_nodes (module_id, group_id, artifact_id);
