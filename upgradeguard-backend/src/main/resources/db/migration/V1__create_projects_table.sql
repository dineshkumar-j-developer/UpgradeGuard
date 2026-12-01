
CREATE TABLE projects (
                          id UUID PRIMARY KEY,

                          name VARCHAR(120) NOT NULL,

                          description TEXT,

                          repository_url TEXT,

                          created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                          updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
