-- M06: additive lifecycle metadata and owned links; V1..V30 remain unchanged.
ALTER TABLE mistake_records
    ADD COLUMN source_snapshot_id UUID,
    ADD COLUMN last_evaluated_at TIMESTAMPTZ,
    ADD COLUMN last_evaluated_attempt_id UUID,
    ADD COLUMN resolved_at TIMESTAMPTZ,
    ADD COLUMN category VARCHAR(16),
    ADD COLUMN part_number SMALLINT,
    ADD COLUMN topic_ids UUID[] NOT NULL DEFAULT '{}',
    ADD COLUMN question_prompt VARCHAR(500),
    ADD COLUMN display_number INTEGER,
    ADD CONSTRAINT mistake_records_user_id_id UNIQUE (user_id, id);

ALTER TABLE attempt_question_snapshots
    ADD CONSTRAINT snapshots_attempt_id_question UNIQUE (attempt_id, id, question_id);
ALTER TABLE mistake_records
    ADD CONSTRAINT mistake_source_snapshot FOREIGN KEY
        (source_attempt_id, source_snapshot_id, question_id)
        REFERENCES attempt_question_snapshots (attempt_id, id, question_id) ON DELETE RESTRICT,
    ADD CONSTRAINT mistake_last_evaluated_owner FOREIGN KEY
        (user_id, last_evaluated_attempt_id) REFERENCES attempts (user_id, id) ON DELETE RESTRICT;

CREATE TABLE attempt_source_mistakes (
    attempt_id UUID NOT NULL,
    user_id UUID NOT NULL,
    mistake_id UUID NOT NULL,
    PRIMARY KEY (attempt_id, mistake_id),
    CONSTRAINT mistake_attempt_owner FOREIGN KEY (user_id, attempt_id)
        REFERENCES attempts (user_id, id) ON DELETE RESTRICT,
    CONSTRAINT mistake_link_owner FOREIGN KEY (user_id, mistake_id)
        REFERENCES mistake_records (user_id, id) ON DELETE RESTRICT
);
CREATE INDEX ix_mistake_link_owner ON attempt_source_mistakes (user_id, mistake_id);
CREATE INDEX ix_mistake_owner_status_time ON mistake_records (user_id, status, last_wrong_at DESC, id DESC);
CREATE INDEX ix_mistake_owner_category_part ON mistake_records (user_id, category, part_number);
CREATE INDEX ix_mistake_topics ON mistake_records USING GIN (topic_ids);
CREATE INDEX ix_mistake_source_snapshot ON mistake_records (source_attempt_id, source_snapshot_id, question_id);
CREATE INDEX ix_mistake_last_evaluated ON mistake_records (user_id, last_evaluated_attempt_id);

ALTER TABLE attempts DROP CONSTRAINT attempts_c14;
ALTER TABLE attempts ADD CONSTRAINT attempts_c14 CHECK
    (source_type IN ('GRAMMAR_TOPIC','MIXED_GRAMMAR','PRACTICE_SET','MISTAKES'));
