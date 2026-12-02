-- Stop old OPEN-only listeners before this cutover. History and scores are never rewritten.
WITH facts AS (
    SELECT a.user_id, s.question_id, a.id AS attempt_id, s.id AS snapshot_id,
           COALESCE(a.effective_finished_at,a.submitted_at) AS finished_at,
           s.category, s.part_number, COALESCE(s.display_number,s.position) AS display_number,
           s.question_snapshot, (ans.is_correct IS TRUE) AS correct
    FROM attempts a
    JOIN attempt_question_snapshots s ON s.attempt_id=a.id
    LEFT JOIN attempt_answers ans ON ans.attempt_id=s.attempt_id AND ans.question_position=s.position
    WHERE a.status='SUBMITTED'
), ranked AS (
    SELECT *, row_number() OVER (PARTITION BY user_id,question_id ORDER BY finished_at,attempt_id) AS rn
    FROM facts
), totals AS (
    SELECT user_id,question_id,count(*) FILTER (WHERE NOT correct)::int AS wrong_count,
           max(rn) FILTER (WHERE NOT correct) AS wrong_rn,max(rn) AS last_rn
    FROM ranked GROUP BY user_id,question_id HAVING bool_or(NOT correct)
)
INSERT INTO mistake_records AS m
    (user_id,question_id,source_attempt_id,last_processed_attempt_id,status,wrong_count,
     consecutive_correct_count,last_wrong_at,source_snapshot_id,last_evaluated_at,
     last_evaluated_attempt_id,resolved_at,category,part_number,topic_ids,question_prompt,display_number)
SELECT t.user_id,t.question_id,w.attempt_id,e.attempt_id,
       CASE WHEN t.last_rn=t.wrong_rn THEN 'OPEN' WHEN t.last_rn=t.wrong_rn+1 THEN 'IMPROVING' ELSE 'RESOLVED' END,
       t.wrong_count,(t.last_rn-t.wrong_rn)::int,w.finished_at,w.snapshot_id,e.finished_at,e.attempt_id,
       r.finished_at,w.category,w.part_number,
       ARRAY(SELECT DISTINCT value::uuid FROM jsonb_array_elements_text(COALESCE(w.question_snapshot#>'{meta,topic_ids}','[]'::jsonb)) ORDER BY value::uuid),
       left(w.question_snapshot->>'prompt',500),w.display_number
FROM totals t
JOIN ranked w ON w.user_id=t.user_id AND w.question_id=t.question_id AND w.rn=t.wrong_rn
JOIN ranked e ON e.user_id=t.user_id AND e.question_id=t.question_id AND e.rn=t.last_rn
LEFT JOIN ranked r ON r.user_id=t.user_id AND r.question_id=t.question_id AND r.rn=t.wrong_rn+2 AND t.last_rn>=t.wrong_rn+2
ON CONFLICT (user_id,question_id) DO UPDATE SET
    source_attempt_id=EXCLUDED.source_attempt_id,last_processed_attempt_id=EXCLUDED.last_processed_attempt_id,
    status=EXCLUDED.status,wrong_count=EXCLUDED.wrong_count,consecutive_correct_count=EXCLUDED.consecutive_correct_count,
    last_wrong_at=EXCLUDED.last_wrong_at,source_snapshot_id=EXCLUDED.source_snapshot_id,
    last_evaluated_at=EXCLUDED.last_evaluated_at,last_evaluated_attempt_id=EXCLUDED.last_evaluated_attempt_id,
    resolved_at=EXCLUDED.resolved_at,category=EXCLUDED.category,part_number=EXCLUDED.part_number,
    topic_ids=EXCLUDED.topic_ids,question_prompt=EXCLUDED.question_prompt,display_number=EXCLUDED.display_number;

-- NOT NULL validation also rejects an orphan projection rather than silently deleting it.
ALTER TABLE mistake_records
    ALTER COLUMN source_snapshot_id SET NOT NULL,
    ALTER COLUMN last_evaluated_at SET NOT NULL,
    ALTER COLUMN last_evaluated_attempt_id SET NOT NULL,
    ALTER COLUMN category SET NOT NULL,
    ALTER COLUMN display_number SET NOT NULL,
    ADD CONSTRAINT mistake_lifecycle CHECK (
        (status='OPEN' AND consecutive_correct_count=0 AND resolved_at IS NULL)
        OR (status='IMPROVING' AND consecutive_correct_count=1 AND resolved_at IS NULL)
        OR (status='RESOLVED' AND consecutive_correct_count>=2 AND resolved_at IS NOT NULL)),
    ADD CONSTRAINT mistake_category_part CHECK (
        (category='TOEIC' AND part_number IS NOT NULL AND part_number BETWEEN 1 AND 7)
        OR (category IN ('GRAMMAR','VOCABULARY') AND part_number IS NULL)),
    ADD CONSTRAINT mistake_display_number CHECK (display_number BETWEEN 1 AND 200);

INSERT INTO mistake_processed_attempts (attempt_id,user_id,processed_at)
SELECT id,user_id,CURRENT_TIMESTAMP FROM attempts WHERE status='SUBMITTED'
ON CONFLICT (attempt_id) DO NOTHING;

COMMENT ON TABLE mistake_records IS 'M06 Learning projection of all submitted question outcomes in effective-time order';
