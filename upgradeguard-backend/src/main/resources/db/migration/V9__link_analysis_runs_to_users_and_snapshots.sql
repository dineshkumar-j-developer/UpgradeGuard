-- Link analysis_runs to owning user and original/upgraded dependency snapshots.
-- All columns are nullable to preserve backward compatibility with existing analysis records.
-- ON DELETE SET NULL avoids accidental cascade deletion of analysis history.

ALTER TABLE analysis_runs
    ADD COLUMN owner_user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN snapshot_id UUID REFERENCES dependency_snapshots(id) ON DELETE SET NULL,
    ADD COLUMN upgraded_snapshot_id UUID REFERENCES dependency_snapshots(id) ON DELETE SET NULL;

CREATE INDEX idx_analysis_runs_owner_created
    ON analysis_runs (owner_user_id, created_at DESC);

CREATE INDEX idx_analysis_runs_snapshot_id
    ON analysis_runs (snapshot_id);

CREATE INDEX idx_analysis_runs_upgraded_snapshot_id
    ON analysis_runs (upgraded_snapshot_id);
