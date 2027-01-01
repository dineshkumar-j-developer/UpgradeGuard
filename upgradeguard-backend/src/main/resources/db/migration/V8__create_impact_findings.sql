CREATE TABLE impact_findings (
    id UUID PRIMARY KEY,
    snapshot_id UUID NOT NULL REFERENCES dependency_snapshots(id) ON DELETE CASCADE,
    repository_id UUID NOT NULL REFERENCES repository_connections(id) ON DELETE CASCADE,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    module_source_file VARCHAR(512) NOT NULL,
    context_key VARCHAR(120) NOT NULL,
    dimension VARCHAR(40) NOT NULL,
    finding_code VARCHAR(80) NOT NULL,
    risk_category VARCHAR(30) NOT NULL,
    confidence_level VARCHAR(20) NOT NULL,
    graph_completeness VARCHAR(20) NOT NULL,
    signature_algorithm VARCHAR(20) NOT NULL DEFAULT 'SHA-256',
    signature_hash VARCHAR(64) NOT NULL DEFAULT '',
    summary TEXT NOT NULL,
    diagnostics_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_impact_finding_dimension CHECK (
        dimension IN ('GRAPH_CHANGE', 'API_COMPATIBILITY', 'SOURCE_USAGE', 'TRANSITIVE_IMPACT', 'VALIDATION')
    ),
    CONSTRAINT ck_impact_finding_risk CHECK (
        risk_category IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL', 'INSUFFICIENT_EVIDENCE')
    ),
    CONSTRAINT ck_impact_finding_confidence CHECK (
        confidence_level IN ('HIGH', 'MEDIUM', 'LOW', 'UNKNOWN')
    ),
    CONSTRAINT ck_impact_finding_completeness CHECK (
        graph_completeness IN ('FULL', 'PARTIAL', 'UNAVAILABLE')
    ),
    CONSTRAINT ck_impact_finding_unknown_not_low CHECK (
        NOT (confidence_level = 'UNKNOWN' AND risk_category = 'LOW')
    ),
    CONSTRAINT uq_impact_finding UNIQUE (
        snapshot_id,
        module_source_file,
        context_key,
        dimension,
        finding_code,
        signature_hash
    )
);

CREATE INDEX idx_impact_findings_snapshot
    ON impact_findings (snapshot_id, module_source_file, dimension);

CREATE INDEX idx_impact_findings_repo_owner
    ON impact_findings (repository_id, owner_user_id);
