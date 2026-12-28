CREATE TABLE analysis_runs (
    id UUID PRIMARY KEY,
    analysis_id VARCHAR(64) NOT NULL UNIQUE,
    repository_url VARCHAR(2048),
    commit_sha VARCHAR(128),
    overall_status VARCHAR(40) NOT NULL,
    risk_category VARCHAR(40),
    risk_score INTEGER,
    confidence_level VARCHAR(20),
    total_contexts INTEGER NOT NULL DEFAULT 0,
    validated_contexts INTEGER NOT NULL DEFAULT 0,
    unverified_contexts INTEGER NOT NULL DEFAULT 0,
    high_or_critical_contexts INTEGER NOT NULL DEFAULT 0,
    passed_representatives INTEGER NOT NULL DEFAULT 0,
    regression_count INTEGER NOT NULL DEFAULT 0,
    inconclusive_count INTEGER NOT NULL DEFAULT 0,
    infrastructure_failure_count INTEGER NOT NULL DEFAULT 0,
    timed_out_count INTEGER NOT NULL DEFAULT 0,
    validation_overall_status VARCHAR(40),
    risk_explanation TEXT,
    compatibility_note TEXT,
    full_result_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_analysis_runs_repository_url ON analysis_runs (repository_url);
CREATE INDEX idx_analysis_runs_risk_category ON analysis_runs (risk_category);
CREATE INDEX idx_analysis_runs_created_at ON analysis_runs (created_at DESC);
CREATE INDEX idx_analysis_runs_overall_status ON analysis_runs (overall_status);

CREATE TABLE analysis_upgrade_proposals (
    id UUID PRIMARY KEY,
    analysis_run_id UUID NOT NULL,
    group_id VARCHAR(256) NOT NULL,
    artifact_id VARCHAR(256) NOT NULL,
    target_version VARCHAR(128) NOT NULL,
    previous_version VARCHAR(128),
    updated_version VARCHAR(128),
    application_status VARCHAR(40) NOT NULL,
    control_source VARCHAR(64),
    source_file VARCHAR(512),
    profile_id VARCHAR(256),
    property_name VARCHAR(256),
    message TEXT,
    CONSTRAINT fk_analysis_upgrade_run
        FOREIGN KEY (analysis_run_id)
            REFERENCES analysis_runs (id)
            ON DELETE CASCADE
);

CREATE INDEX idx_analysis_upgrades_run_id ON analysis_upgrade_proposals (analysis_run_id);

CREATE TABLE analysis_stage_executions (
    id UUID PRIMARY KEY,
    analysis_run_id UUID NOT NULL,
    stage_name VARCHAR(64) NOT NULL,
    stage_status VARCHAR(40) NOT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    detail TEXT,
    CONSTRAINT fk_analysis_stage_run
        FOREIGN KEY (analysis_run_id)
            REFERENCES analysis_runs (id)
            ON DELETE CASCADE
);

CREATE INDEX idx_analysis_stages_run_id ON analysis_stage_executions (analysis_run_id);

CREATE TABLE analysis_diagnostics (
    id UUID PRIMARY KEY,
    analysis_run_id UUID NOT NULL,
    source_file VARCHAR(512),
    severity VARCHAR(32) NOT NULL,
    message TEXT NOT NULL,
    CONSTRAINT fk_analysis_diagnostic_run
        FOREIGN KEY (analysis_run_id)
            REFERENCES analysis_runs (id)
            ON DELETE CASCADE
);

CREATE INDEX idx_analysis_diagnostics_run_id ON analysis_diagnostics (analysis_run_id);
