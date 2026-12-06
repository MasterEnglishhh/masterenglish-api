-- Harden vocab_typing_sessions (V36) and add missing indexes for high-traffic queries.

DELETE FROM vocab_typing_session_items i
WHERE NOT EXISTS (SELECT 1 FROM word_senses ws WHERE ws.id = i.word_sense_id)
   OR NOT EXISTS (SELECT 1 FROM vocab_typing_sessions s WHERE s.id = i.session_id);

DELETE FROM vocab_typing_sessions s
WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.id = s.user_id)
   OR NOT EXISTS (SELECT 1 FROM decks d WHERE d.id = s.deck_id);

-- Sessions started before V37 could record wave 0 before play began.
UPDATE vocab_typing_sessions
SET wave_reached = 1
WHERE status = 'IN_PROGRESS' AND wave_reached < 1;

ALTER TABLE vocab_typing_sessions
    ADD CONSTRAINT fk_vocab_typing_sessions_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_vocab_typing_sessions_deck
        FOREIGN KEY (deck_id) REFERENCES decks(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_vocab_typing_sessions_mode
        CHECK (mode IN ('SPEED_STRIKE', 'RECALL_RAIN', 'ENDLESS')),
    ADD CONSTRAINT chk_vocab_typing_sessions_difficulty
        CHECK (difficulty IN ('RELAXED', 'STANDARD', 'HARD')),
    ADD CONSTRAINT chk_vocab_typing_sessions_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    ADD CONSTRAINT chk_vocab_typing_sessions_score
        CHECK (score >= 0),
    ADD CONSTRAINT chk_vocab_typing_sessions_wpm
        CHECK (wpm >= 0),
    ADD CONSTRAINT chk_vocab_typing_sessions_accuracy
        CHECK (accuracy_pct BETWEEN 0 AND 100),
    ADD CONSTRAINT chk_vocab_typing_sessions_max_combo
        CHECK (max_combo >= 0),
    ADD CONSTRAINT chk_vocab_typing_sessions_wave_reached
        CHECK (wave_reached >= 1),
    ADD CONSTRAINT chk_vocab_typing_sessions_duration_ms
        CHECK (duration_ms >= 0);

ALTER TABLE vocab_typing_session_items
    ADD CONSTRAINT fk_vocab_typing_session_items_word_sense
        FOREIGN KEY (word_sense_id) REFERENCES word_senses(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_vocab_typing_session_items_outcome
        CHECK (outcome IN ('CLEARED', 'MISSED')),
    ADD CONSTRAINT chk_vocab_typing_session_items_typed_ms
        CHECK (typed_ms >= 0),
    ADD CONSTRAINT chk_vocab_typing_session_items_mistakes
        CHECK (mistakes >= 0);

-- Missing indexes on foreign keys and hot query paths.
CREATE INDEX IF NOT EXISTS ix_ai_requests_attempt_snapshot
    ON ai_requests (attempt_id, snapshot_id);

CREATE INDEX IF NOT EXISTS ix_ai_requests_user_created
    ON ai_requests (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS ix_import_jobs_status_lease
    ON import_jobs (status, lease_until);

CREATE INDEX IF NOT EXISTS ix_import_jobs_status_upload_exp
    ON import_jobs (status, upload_expires_at);

CREATE INDEX IF NOT EXISTS ix_import_job_rows_result_item
    ON import_job_rows (result_content_item_id)
    WHERE result_content_item_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_notifications_user_unread
    ON notifications (user_id)
    WHERE visibility = 'USER' AND read_at IS NULL;

CREATE INDEX IF NOT EXISTS ix_notifications_reminder_rule
    ON notifications (reminder_rule_id)
    WHERE reminder_rule_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_notification_deliveries_otp
    ON notification_deliveries (otp_challenge_id)
    WHERE otp_challenge_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_notification_deliveries_finished
    ON notification_deliveries (finished_at)
    WHERE finished_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_lesson_progress_lesson
    ON lesson_progress (lesson_id);

-- Redundant prefix index covered by ix_question_words_sense (word_sense_id, question_id).
DROP INDEX IF EXISTS ix_question_words_target;

-- Allow IP rate-limit scopes for auth refresh and password reset.
ALTER TABLE auth_rate_limits DROP CONSTRAINT IF EXISTS ck_auth_rate_limits_scope;
ALTER TABLE auth_rate_limits
    ADD CONSTRAINT ck_auth_rate_limits_scope CHECK (scope IN (
        'OTP_SEND_EMAIL', 'LOGIN_FAILURE_EMAIL', 'OTP_VERIFY_EMAIL_VERIFICATION',
        'OTP_VERIFY_PASSWORD_CHANGE', 'OTP_VERIFY_PASSWORD_RESET',
        'OTP_SEND_IP', 'OTP_VERIFY_IP', 'LOGIN_IP',
        'AUTH_REFRESH_IP', 'PASSWORD_RESET_IP'
    ));
