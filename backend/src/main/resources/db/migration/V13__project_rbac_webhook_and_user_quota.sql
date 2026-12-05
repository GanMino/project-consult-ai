ALTER TABLE project
    ADD COLUMN access_scope VARCHAR(16) NOT NULL DEFAULT 'ALL',
    ADD COLUMN webhook_secret_enc BYTEA;

CREATE TABLE project_member (
    project_id UUID NOT NULL REFERENCES project(id) ON DELETE CASCADE,
    user_id    UUID NOT NULL REFERENCES sys_user(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (project_id, user_id)
);

CREATE INDEX idx_project_member_user_id ON project_member(user_id);

ALTER TABLE sys_user
    ADD COLUMN daily_ask_limit INTEGER;
