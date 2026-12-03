-- V1: Initial schema for Project Consult AI MVP

CREATE TABLE sys_user (
    id              UUID PRIMARY KEY,
    username        VARCHAR(64) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(16) NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    token_version   INT NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE llm_config (
    id              UUID PRIMARY KEY,
    name            VARCHAR(128) NOT NULL,
    protocol        VARCHAR(32) NOT NULL,
    base_url        VARCHAR(512),
    api_key_enc     BYTEA NOT NULL,
    model_name      VARCHAR(128) NOT NULL,
    temperature     DOUBLE PRECISION,
    max_tokens      INT,
    is_default      BOOLEAN NOT NULL DEFAULT FALSE,
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_llm_config_default
    ON llm_config (is_default)
    WHERE is_default = TRUE;

CREATE TABLE project (
    id                  UUID PRIMARY KEY,
    name                VARCHAR(128) NOT NULL,
    description         TEXT,
    source_type         VARCHAR(16) NOT NULL,
    source_ref          VARCHAR(1024),
    git_branch          VARCHAR(128),
    root_path           VARCHAR(1024),
    git_credential_enc  BYTEA,
    status              VARCHAR(16) NOT NULL,
    error_message       TEXT,
    overview_status     VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    overview_text       TEXT,
    overview_error      TEXT,
    llm_config_id       UUID REFERENCES llm_config(id),
    deleted_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_project_name_active
    ON project (name)
    WHERE deleted_at IS NULL;

CREATE TABLE conversation (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES sys_user(id),
    project_id      UUID NOT NULL REFERENCES project(id),
    title           VARCHAR(255) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_conversation_user_project
    ON conversation (user_id, project_id, created_at DESC);

CREATE TABLE message (
    id              UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
    role            VARCHAR(16) NOT NULL,
    content         TEXT NOT NULL,
    tool_trace      JSONB,
    citations       JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_message_conversation
    ON message (conversation_id, created_at ASC);

CREATE TABLE llm_call_log (
    id                UUID PRIMARY KEY,
    call_type         VARCHAR(16) NOT NULL,
    user_id           UUID,
    project_id        UUID,
    conversation_id   UUID,
    config_id         UUID,
    model_name        VARCHAR(128) NOT NULL,
    protocol          VARCHAR(32) NOT NULL,
    prompt_tokens     INT,
    completion_tokens INT,
    latency_ms        BIGINT NOT NULL,
    status            VARCHAR(16) NOT NULL,
    error             TEXT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_llm_call_log_created_at
    ON llm_call_log (created_at DESC);

CREATE INDEX idx_llm_call_log_project_status
    ON llm_call_log (project_id, status);

CREATE INDEX idx_llm_call_log_user_created
    ON llm_call_log (user_id, created_at DESC);
