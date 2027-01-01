CREATE TABLE analysis_jobs (
    id UUID PRIMARY KEY,
    job_id VARCHAR(64) NOT NULL UNIQUE,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    analysis_id VARCHAR(64),
    repository_url VARCHAR(2048),
    snapshot_id UUID REFERENCES dependency_snapshots(id) ON DELETE SET NULL,
    upgraded_snapshot_id UUID REFERENCES dependency_snapshots(id) ON DELETE SET NULL,
    parent_job_id VARCHAR(64),
    status VARCHAR(30) NOT NULL,
    current_stage VARCHAR(64),
    progress_percent INTEGER NOT NULL DEFAULT 0,
    request_payload_json JSONB NOT NULL,
    retry_count INTEGER NOT NULL DEFAULT 0,
    max_retries INTEGER NOT NULL DEFAULT 3,
    failure_category VARCHAR(64),
    failure_message TEXT,
    worker_id VARCHAR(120),
    cancel_requested_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    last_heartbeat_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_analysis_job_status CHECK (
        status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCEL_REQUESTED', 'CANCELLED')
    ),
    CONSTRAINT ck_analysis_job_progress CHECK (
        progress_percent BETWEEN 0 AND 100
    )
);

CREATE INDEX idx_analysis_jobs_status_created
    ON analysis_jobs (status, created_at ASC);

CREATE INDEX idx_analysis_jobs_owner_created
    ON analysis_jobs (owner_user_id, created_at DESC);

CREATE INDEX idx_analysis_jobs_heartbeat
    ON analysis_jobs (status, last_heartbeat_at);

CREATE INDEX idx_analysis_jobs_parent_job
    ON analysis_jobs (parent_job_id);
