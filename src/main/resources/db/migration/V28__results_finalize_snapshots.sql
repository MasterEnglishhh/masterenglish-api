-- V21: Hoàn tất hợp đồng bàn giao T1 §3.M1. Chạy cùng đợt deploy với code T3.

-- 1. Chạy lại NGUYÊN VĂN khối 0–5 của V19 (sao chép từ V19__practice_backfill_v13_attempts.sql),
--    để bắt dòng do code V13 ghi trong cửa sổ T1→T3.
-- 0. Precheck: every V13 snapshot has exactly one correct option.
DO $$
DECLARE bad integer;
BEGIN
    SELECT count(*) INTO bad FROM (
        SELECT s.attempt_id, s.position
        FROM attempt_question_snapshots s
        LEFT JOIN attempt_snapshot_options o
               ON o.attempt_id = s.attempt_id AND o.question_position = s.position AND o.is_correct
        WHERE s.schema_version IS NULL
        GROUP BY s.attempt_id, s.position
        HAVING count(o.id) <> 1) x;
    IF bad > 0 THEN
        RAISE EXCEPTION 'V15: % snapshot V13 không có đúng một lựa chọn đúng', bad;
    END IF;
END $$;

-- 1. attempts
UPDATE attempts a
SET last_active_at     = COALESCE(a.submitted_at, a.updated_at),
    snapshot_sealed_at = a.started_at,
    source_config      = jsonb_build_object(
        'category', a.category,
        'questionCount', a.total_count,
        'topicIds', COALESCE(
            (SELECT jsonb_agg(t.topic_id::text ORDER BY t.topic_id::text)
             FROM attempt_source_topics t WHERE t.attempt_id = a.id),
            CASE WHEN a.source_topic_id IS NULL THEN '[]'::jsonb
                 ELSE jsonb_build_array(a.source_topic_id::text) END))
WHERE a.snapshot_sealed_at IS NULL;

UPDATE attempts a
SET answered_count        = (SELECT count(*) FROM attempt_answers aa
                             WHERE aa.attempt_id = a.id AND aa.selected_option_id IS NOT NULL),
    submit_reason         = 'MANUAL',
    effective_finished_at = a.submitted_at,
    duration_seconds      = GREATEST(0, floor(extract(epoch FROM a.submitted_at - a.started_at)))::int
WHERE a.status = 'SUBMITTED' AND a.scoring_version = 1 AND a.submit_reason IS NULL;

-- 2. attempt_question_snapshots
UPDATE attempt_question_snapshots s
SET schema_version         = 1,
    category               = 'GRAMMAR',
    display_number         = s.position,
    option_order           = 'FIXED',
    grading_policy_version = 'SINGLE_CHOICE_V1',
    question_snapshot      = jsonb_build_object(
        'schema_version', 1,
        'category', 'GRAMMAR',
        'part_number', 'null'::jsonb,
        'question_type_code', s.question_type_code,
        'practice_mode', s.practice_mode,
        'option_order', 'FIXED',
        'option_display', 'TEXT',
        'question_kind', 'STANDARD',
        'prompt', s.prompt,
        'refs', '[]'::jsonb,
        'materials', '[]'::jsonb,
        'meta', jsonb_build_object('topic_ids', jsonb_build_array(s.topic_id::text), 'word_sense_ids', '[]'::jsonb),
        'legacy_backfill', true),
    answer_key_snapshot    = (
        SELECT jsonb_build_object(
            'schema_version', 1,
            'correct_option_snapshot_id', o.id::text,
            'correct_option_ordinal', o.position,
            'explanation', s.explanation,
            'evidence', '[]'::jsonb)
        FROM attempt_snapshot_options o
        WHERE o.attempt_id = s.attempt_id AND o.question_position = s.position AND o.is_correct)
WHERE s.schema_version IS NULL;

-- 3. attempt_snapshot_options
UPDATE attempt_snapshot_options o
SET snapshot_id = s.id,
    label       = chr(64 + o.position)
FROM attempt_question_snapshots s
WHERE s.attempt_id = o.attempt_id AND s.position = o.question_position AND o.snapshot_id IS NULL;

-- 4. attempt_answers
UPDATE attempt_answers aa
SET snapshot_id = s.id,
    is_correct  = CASE WHEN a.status = 'SUBMITTED'
                       THEN aa.selected_option_id = (s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid
                       ELSE NULL END
FROM attempt_question_snapshots s
JOIN attempts a ON a.id = s.attempt_id
WHERE s.attempt_id = aa.attempt_id AND s.position = aa.question_position AND aa.snapshot_id IS NULL;

-- 5. Post-check (does not block deploy)
DO $$
DECLARE mismatched integer;
BEGIN
    SELECT count(*) INTO mismatched FROM attempts a
    WHERE a.status = 'SUBMITTED' AND a.scoring_version = 1
      AND a.correct_count <> (SELECT count(*) FROM attempt_answers aa WHERE aa.attempt_id = a.id AND aa.is_correct);
    IF mismatched > 0 THEN
        RAISE NOTICE 'V15: % lượt SUBMITTED có correct_count khác số is_correct tính lại', mismatched;
    END IF;
END $$;

-- 2. Cập nhật bổ sung cho cửa sổ T1→T3 (chạy sau bước 1, trước khi xóa is_correct lựa chọn và tạo trigger):
-- 2a. Tính is_correct cho mọi dòng attempt_answers của lượt SUBMITTED còn is_correct IS NULL
--     (lượt IN_PROGRESS lúc chạy V15 đã có snapshot_id, sau đó được code V13 nộp bài). Câu bỏ trống là FALSE.
UPDATE attempt_answers aa
SET is_correct = COALESCE(
    aa.selected_option_id = (s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid,
    FALSE)
FROM attempt_question_snapshots s
JOIN attempts a ON a.id = s.attempt_id
WHERE s.attempt_id = aa.attempt_id
  AND s.position = aa.question_position
  AND a.status = 'SUBMITTED'
  AND aa.is_correct IS NULL;

-- 2b. Cập nhật last_active_at cho mọi lượt IN_PROGRESS (code V13 không ghi attempts.last_active_at
--     và chỉ cập nhật attempt_answers.answered_at khi lưu đáp án; không làm lùi last_active_at).
UPDATE attempts a
SET last_active_at = GREATEST(
    a.last_active_at,
    a.updated_at,
    COALESCE((SELECT max(aa.answered_at) FROM attempt_answers aa WHERE aa.attempt_id = a.id), a.last_active_at)
)
WHERE a.status = 'IN_PROGRESS';

-- 3. Slot rỗng cho câu V13 chưa có attempt_answers
INSERT INTO attempt_answers (attempt_id, question_position, snapshot_id, selected_option_id, answered_at,
                             version, is_correct, last_request_id, updated_at)
SELECT s.attempt_id, s.position, s.id, NULL, NULL, 0,
       CASE WHEN a.status = 'SUBMITTED' THEN FALSE ELSE NULL END, NULL, CURRENT_TIMESTAMP
FROM attempt_question_snapshots s
JOIN attempts a ON a.id = s.attempt_id
WHERE NOT EXISTS (SELECT 1 FROM attempt_answers aa
                  WHERE aa.attempt_id = s.attempt_id AND aa.question_position = s.position);

-- 4. Đáp án chỉ còn trong answer_key_snapshot
UPDATE attempt_snapshot_options SET is_correct = NULL WHERE is_correct IS NOT NULL;

-- 5. NOT NULL
ALTER TABLE attempt_question_snapshots
    ALTER COLUMN schema_version SET NOT NULL,
    ALTER COLUMN question_snapshot SET NOT NULL,
    ALTER COLUMN answer_key_snapshot SET NOT NULL,
    ALTER COLUMN display_number SET NOT NULL,
    ALTER COLUMN category SET NOT NULL,
    ALTER COLUMN grading_policy_version SET NOT NULL,
    ALTER COLUMN option_order SET NOT NULL;
ALTER TABLE attempt_snapshot_options
    ALTER COLUMN snapshot_id SET NOT NULL,
    ALTER COLUMN label SET NOT NULL;
ALTER TABLE attempt_answers
    ALTER COLUMN snapshot_id SET NOT NULL;

-- 6. Bỏ vế "dòng V13"; khóa is_correct của lựa chọn
ALTER TABLE attempt_question_snapshots
    DROP CONSTRAINT attempt_question_snapshots_c10,
    ADD CONSTRAINT attempt_question_snapshots_c14 CHECK (schema_version = 1
        AND ((prompt IS NULL AND explanation IS NULL AND source_revision_id IS NOT NULL)
             OR (question_snapshot->>'legacy_backfill') = 'true'));
ALTER TABLE attempt_snapshot_options
    ADD CONSTRAINT attempt_snapshot_options_c9 CHECK (is_correct IS NULL);

-- 7. Snapshot append-only (hàm của V7)
CREATE TRIGGER attempt_group_snapshots_append_only BEFORE UPDATE OR DELETE ON attempt_group_snapshots
    FOR EACH ROW EXECUTE FUNCTION me_history_append_only();
CREATE TRIGGER attempt_question_snapshots_append_only BEFORE UPDATE OR DELETE ON attempt_question_snapshots
    FOR EACH ROW EXECUTE FUNCTION me_history_append_only();
CREATE TRIGGER attempt_snapshot_options_append_only BEFORE UPDATE OR DELETE ON attempt_snapshot_options
    FOR EACH ROW EXECUTE FUNCTION me_history_append_only();
