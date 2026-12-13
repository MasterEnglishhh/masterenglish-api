CREATE TABLE vocab_voice_submissions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    word_id UUID NOT NULL REFERENCES words(id) ON DELETE CASCADE,
    storage_key VARCHAR(500) NOT NULL UNIQUE,
    mime_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 2097152),
    duration_ms INTEGER NOT NULL CHECK (duration_ms > 0 AND duration_ms <= 15000),
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING', 'PASS', 'NEEDS_PRACTICE')),
    feedback_note VARCHAR(500),
    reviewed_by UUID REFERENCES users(id) ON DELETE SET NULL,
    reviewed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_vocab_voice_submissions_pending_user_word
    ON vocab_voice_submissions (user_id, word_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_vocab_voice_submissions_user_created
    ON vocab_voice_submissions (user_id, created_at DESC);

CREATE INDEX idx_vocab_voice_submissions_user_word_created
    ON vocab_voice_submissions (user_id, word_id, created_at DESC);

CREATE INDEX idx_vocab_voice_submissions_status_created
    ON vocab_voice_submissions (status, created_at ASC);

CREATE INDEX idx_vocab_voice_submissions_word
    ON vocab_voice_submissions (word_id);
