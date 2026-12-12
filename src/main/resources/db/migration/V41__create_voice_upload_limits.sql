CREATE TABLE vocab_voice_upload_limits (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    uploaded_at TIMESTAMPTZ[] NOT NULL
        CHECK (cardinality(uploaded_at) BETWEEN 1 AND 30)
);
