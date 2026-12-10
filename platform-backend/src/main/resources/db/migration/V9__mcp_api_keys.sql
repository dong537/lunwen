CREATE TABLE mcp_api_key (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES sys_user(id) ON DELETE CASCADE,
    name         VARCHAR(64)  NOT NULL,
    api_key      VARCHAR(64)  NOT NULL UNIQUE,
    last_used_at TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_mcp_api_key_user_id ON mcp_api_key(user_id, created_at DESC, id DESC);
