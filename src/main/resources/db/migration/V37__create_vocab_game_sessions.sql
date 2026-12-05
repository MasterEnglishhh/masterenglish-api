CREATE TABLE vocab_game_sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    deck_id UUID NOT NULL,
    game_type VARCHAR(32) NOT NULL,
    mode VARCHAR(32) NOT NULL,
    difficulty VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    accuracy_pct INTEGER NOT NULL DEFAULT 100,
    max_combo INTEGER NOT NULL DEFAULT 0,
    stage_reached INTEGER NOT NULL DEFAULT 1,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    metrics_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ
);

CREATE INDEX idx_vocab_game_sessions_user_game
    ON vocab_game_sessions (user_id, game_type, completed_at DESC);

CREATE TABLE vocab_game_session_items (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES vocab_game_sessions(id) ON DELETE CASCADE,
    word_sense_id UUID NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    response_ms INTEGER NOT NULL DEFAULT 0,
    mistakes INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_vocab_game_session_items_session
    ON vocab_game_session_items (session_id);
