CREATE TABLE repository_connections (
                                        id UUID PRIMARY KEY,

                                        project_id UUID NOT NULL,

                                        repository_url VARCHAR(2048) NOT NULL,

                                        provider VARCHAR(30) NOT NULL,

                                        connected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                        CONSTRAINT fk_repository_project
                                            FOREIGN KEY (project_id)
                                                REFERENCES projects(id)
                                                ON DELETE CASCADE
);