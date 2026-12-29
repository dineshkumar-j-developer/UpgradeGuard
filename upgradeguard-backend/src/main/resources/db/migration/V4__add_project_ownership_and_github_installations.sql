ALTER TABLE projects
    ADD COLUMN owner_user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE INDEX idx_projects_owner_created
    ON projects(owner_user_id, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE github_installations (
    id UUID PRIMARY KEY,
    github_installation_id BIGINT NOT NULL UNIQUE,
    account_login VARCHAR(100) NOT NULL,
    account_type VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_github_installations_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'UNINSTALLED'))
);

CREATE TABLE user_github_grants (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    installation_id UUID NOT NULL REFERENCES github_installations(id) ON DELETE CASCADE,
    encrypted_access_token TEXT NOT NULL,
    encrypted_refresh_token TEXT,
    token_expires_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_user_github_grant UNIQUE (user_id, installation_id),
    CONSTRAINT ck_user_github_grants_status CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED'))
);

CREATE INDEX idx_user_github_grants_status
    ON user_github_grants(user_id, status);

CREATE TABLE github_oauth_states (
    state_hash CHAR(64) PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);

ALTER TABLE repository_connections
    ADD COLUMN installation_id UUID REFERENCES github_installations(id) ON DELETE SET NULL,
    ADD COLUMN grant_id UUID REFERENCES user_github_grants(id) ON DELETE SET NULL,
    ADD COLUMN provider_repository_id VARCHAR(64),
    ADD COLUMN owner_login VARCHAR(100),
    ADD COLUMN repository_name VARCHAR(100),
    ADD COLUMN default_branch VARCHAR(255),
    ADD COLUMN connection_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    ADD CONSTRAINT ck_repo_conn_status CHECK (connection_status IN ('ACTIVE', 'REVOKED', 'DISCONNECTED')),
    ADD CONSTRAINT uq_repo_conn_project_provider_id UNIQUE (project_id, provider, provider_repository_id);

CREATE INDEX idx_repo_conn_project_status
    ON repository_connections(project_id, connection_status);
