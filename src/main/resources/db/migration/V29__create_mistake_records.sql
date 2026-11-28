-- V22: Learning mistake records (S3, ADR-12, D13 MVP scope).
-- The learning module records wrong and unanswered questions from ResultsEvents.AttemptSubmitted.
-- Only OPEN is written for now; IMPROVING/RESOLVED, attempt_source_mistakes and the MISTAKES
-- source arrive with the rest of D13 through later additive migrations.
CREATE TABLE mistake_records (
    id                        UUID        NOT NULL DEFAULT gen_random_uuid(),
    user_id                   UUID        NOT NULL,
    question_id               UUID        NOT NULL,
    source_attempt_id         UUID        NOT NULL,
    last_processed_attempt_id UUID        NOT NULL,
    status                    VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    wrong_count               INTEGER     NOT NULL,
    consecutive_correct_count INTEGER     NOT NULL DEFAULT 0,
    last_wrong_at             TIMESTAMPTZ NOT NULL,
    created_at                TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT mistake_records_c1 PRIMARY KEY (id),
    CONSTRAINT mistake_records_c2 UNIQUE (user_id, question_id),
    CONSTRAINT mistake_records_c3 CHECK (status IN ('OPEN', 'IMPROVING', 'RESOLVED')),
    CONSTRAINT mistake_records_c4 CHECK (wrong_count > 0 AND consecutive_correct_count >= 0),
    CONSTRAINT mistake_records_c5 CHECK (status <> 'OPEN' OR consecutive_correct_count = 0)
);

ALTER TABLE mistake_records
    ADD CONSTRAINT fk_mistake_records_user_id_users
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_mistake_records_question_id_questions
        FOREIGN KEY (question_id) REFERENCES questions (id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_mistake_records_user_id_source_attempt_id_attempts
        FOREIGN KEY (user_id, source_attempt_id) REFERENCES attempts (user_id, id) ON DELETE RESTRICT;

-- One row per attempt already applied; makes at-least-once redelivery a no-op.
CREATE TABLE mistake_processed_attempts (
    attempt_id   UUID        NOT NULL,
    user_id      UUID        NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT mistake_processed_attempts_c1 PRIMARY KEY (attempt_id),
    CONSTRAINT fk_mistake_processed_attempts_user_id_attempt_id_attempts
        FOREIGN KEY (user_id, attempt_id) REFERENCES attempts (user_id, id) ON DELETE RESTRICT
);

COMMENT ON TABLE mistake_records IS 'Lỗi theo user/câu (learning, S3). MVP chỉ ghi OPEN từ ResultsEvents.AttemptSubmitted.';
COMMENT ON COLUMN mistake_records.source_attempt_id IS 'Lượt sai gần nhất theo (last_wrong_at, attempt_id)';
COMMENT ON COLUMN mistake_records.last_processed_attempt_id IS 'Lượt được xử lý gần nhất đã chạm dòng này';
COMMENT ON COLUMN mistake_records.last_wrong_at IS 'effective_finished_at của lượt sai gần nhất';
COMMENT ON TABLE mistake_processed_attempts IS 'Sổ idempotent của listener learning.mistake-records, một dòng mỗi lượt';
