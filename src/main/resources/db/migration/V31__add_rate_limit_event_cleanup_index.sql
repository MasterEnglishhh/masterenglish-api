-- Index to support bounded batch pruning of expired auth rate-limit events without table locks.
CREATE INDEX IF NOT EXISTS ix_auth_rate_limit_events_occurred_at
    ON auth_rate_limit_events (occurred_at);
