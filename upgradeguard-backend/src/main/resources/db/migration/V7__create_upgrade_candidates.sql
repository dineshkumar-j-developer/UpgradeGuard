CREATE TABLE upgrade_candidates (
    id UUID PRIMARY KEY,
    snapshot_id UUID NOT NULL REFERENCES dependency_snapshots(id) ON DELETE CASCADE,
    repository_id UUID NOT NULL REFERENCES repository_connections(id) ON DELETE CASCADE,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    module_source_file VARCHAR(512) NOT NULL,
    group_id VARCHAR(255) NOT NULL,
    artifact_id VARCHAR(255) NOT NULL,
    classifier VARCHAR(80) NOT NULL DEFAULT '',
    current_version VARCHAR(120) NOT NULL,
    candidate_version VARCHAR(120) NOT NULL,
    update_type VARCHAR(20) NOT NULL,
    metadata_source VARCHAR(512) NOT NULL,
    rationale TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_upgrade_candidate_update_type CHECK (update_type IN ('PATCH', 'MINOR', 'MAJOR')),
    CONSTRAINT uq_upgrade_candidate UNIQUE (
        snapshot_id,
        module_source_file,
        group_id,
        artifact_id,
        classifier,
        current_version,
        candidate_version
    )
);

CREATE INDEX idx_upgrade_candidates_snapshot
    ON upgrade_candidates (snapshot_id, module_source_file, group_id, artifact_id);

CREATE INDEX idx_upgrade_candidates_repo_owner
    ON upgrade_candidates (repository_id, owner_user_id);
