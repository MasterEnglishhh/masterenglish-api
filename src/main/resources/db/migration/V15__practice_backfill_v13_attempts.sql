-- V15: Backfill V13 attempts to snapshot JSON v1 (brief T1 §4.5). Blocks 1-4 are re-runnable;
-- T3 re-runs them verbatim to catch rows written by V13 code between T1 and T3 (brief T1 §3.M1).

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

ANALYZE attempts;
ANALYZE attempt_question_snapshots;
ANALYZE attempt_snapshot_options;
ANALYZE attempt_answers;
