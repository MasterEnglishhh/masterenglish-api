CREATE INDEX IF NOT EXISTS ix_attempts_user_source_set
    ON attempts (user_id, source_set_id, COALESCE(effective_finished_at, submitted_at, started_at) DESC, id DESC)
    WHERE source_set_id IS NOT NULL;
