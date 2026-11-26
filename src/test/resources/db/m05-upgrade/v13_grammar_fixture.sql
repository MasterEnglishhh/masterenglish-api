-- Fixture for the V13 -> V15 upgrade test (brief T1 §11.2, T7 §4.4).
-- Valid only against the V13 schema: run it after V13 and before V14.
-- Learner e5200000-0000-4000-8000-000000000001 owns:
--   attempt ...0040...0001  SUBMITTED  GRAMMAR_TOPIC, 3 questions, answered 2, correct 1, score 33
--   attempt ...0040...0002  IN_PROGRESS GRAMMAR_TOPIC, 3 questions, answered 1 (wrong)

INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)
VALUES ('e5200000-0000-4000-8000-000000000001', 'v13-upgrade@example.test', 'fixture-only',
        'Upgrade', 'Learner', 'ACTIVE', TIMESTAMPTZ '2026-11-26 00:00:00+00');

INSERT INTO content_items (id, content_type, created_by) VALUES
    ('e5200000-0050-4000-8000-000000000001', 'GRAMMAR_TOPIC', 'e5200000-0000-4000-8000-000000000001'),
    ('e5200000-0010-4000-8000-000000000001', 'QUESTION', 'e5200000-0000-4000-8000-000000000001'),
    ('e5200000-0010-4000-8000-000000000002', 'QUESTION', 'e5200000-0000-4000-8000-000000000001'),
    ('e5200000-0010-4000-8000-000000000003', 'QUESTION', 'e5200000-0000-4000-8000-000000000001');

INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status,
                               created_by, reviewed_by, reviewed_at, published_at)
VALUES
    ('e5200000-0051-4000-8000-000000000001', 'e5200000-0050-4000-8000-000000000001', 1, 1,
     '{"slug":"v13-fixture-topic"}', 'PUBLISHED', 'e5200000-0000-4000-8000-000000000001',
     'e5200000-0000-4000-8000-000000000001', TIMESTAMPTZ '2026-11-26 00:00:00+00', TIMESTAMPTZ '2026-11-26 00:00:00+00'),
    ('e5200000-0011-4000-8000-000000000001', 'e5200000-0010-4000-8000-000000000001', 1, 1,
     '{"prompt":"q1"}', 'PUBLISHED', 'e5200000-0000-4000-8000-000000000001',
     'e5200000-0000-4000-8000-000000000001', TIMESTAMPTZ '2026-11-26 00:00:00+00', TIMESTAMPTZ '2026-11-26 00:00:00+00'),
    ('e5200000-0011-4000-8000-000000000002', 'e5200000-0010-4000-8000-000000000002', 1, 1,
     '{"prompt":"q2"}', 'PUBLISHED', 'e5200000-0000-4000-8000-000000000001',
     'e5200000-0000-4000-8000-000000000001', TIMESTAMPTZ '2026-11-26 00:00:00+00', TIMESTAMPTZ '2026-11-26 00:00:00+00'),
    ('e5200000-0011-4000-8000-000000000003', 'e5200000-0010-4000-8000-000000000003', 1, 1,
     '{"prompt":"q3"}', 'PUBLISHED', 'e5200000-0000-4000-8000-000000000001',
     'e5200000-0000-4000-8000-000000000001', TIMESTAMPTZ '2026-11-26 00:00:00+00', TIMESTAMPTZ '2026-11-26 00:00:00+00');

UPDATE content_items SET published_revision_id = 'e5200000-0051-4000-8000-000000000001'
WHERE id = 'e5200000-0050-4000-8000-000000000001';
UPDATE content_items SET published_revision_id = 'e5200000-0011-4000-8000-000000000001' WHERE id = 'e5200000-0010-4000-8000-000000000001';
UPDATE content_items SET published_revision_id = 'e5200000-0011-4000-8000-000000000002' WHERE id = 'e5200000-0010-4000-8000-000000000002';
UPDATE content_items SET published_revision_id = 'e5200000-0011-4000-8000-000000000003' WHERE id = 'e5200000-0010-4000-8000-000000000003';

INSERT INTO grammar_topics (id, published_revision_id, slug, name, difficulty, sort_order)
VALUES ('e5200000-0050-4000-8000-000000000001', 'e5200000-0051-4000-8000-000000000001',
        'v13-fixture-topic', 'V13 fixture topic', 'BASIC', 0);

INSERT INTO questions (id, published_revision_id, category, prompt, explanation) VALUES
    ('e5200000-0010-4000-8000-000000000001', 'e5200000-0011-4000-8000-000000000001', 'GRAMMAR', 'q1 prompt', 'q1 because'),
    ('e5200000-0010-4000-8000-000000000002', 'e5200000-0011-4000-8000-000000000002', 'GRAMMAR', 'q2 prompt', 'q2 because'),
    ('e5200000-0010-4000-8000-000000000003', 'e5200000-0011-4000-8000-000000000003', 'GRAMMAR', 'q3 prompt', 'q3 because');

INSERT INTO question_topics (question_id, topic_id) VALUES
    ('e5200000-0010-4000-8000-000000000001', 'e5200000-0050-4000-8000-000000000001'),
    ('e5200000-0010-4000-8000-000000000002', 'e5200000-0050-4000-8000-000000000001'),
    ('e5200000-0010-4000-8000-000000000003', 'e5200000-0050-4000-8000-000000000001');

-- Source options: question q, option o. Correct: q1 option 2, q2 option 3, q3 option 1.
INSERT INTO question_options (id, question_id, position, body, is_correct) VALUES
    ('e5200000-0012-4000-8000-000000000101', 'e5200000-0010-4000-8000-000000000001', 1, 'a', FALSE),
    ('e5200000-0012-4000-8000-000000000102', 'e5200000-0010-4000-8000-000000000001', 2, 'b', TRUE),
    ('e5200000-0012-4000-8000-000000000103', 'e5200000-0010-4000-8000-000000000001', 3, 'c', FALSE),
    ('e5200000-0012-4000-8000-000000000104', 'e5200000-0010-4000-8000-000000000001', 4, 'd', FALSE),
    ('e5200000-0012-4000-8000-000000000201', 'e5200000-0010-4000-8000-000000000002', 1, 'a', FALSE),
    ('e5200000-0012-4000-8000-000000000202', 'e5200000-0010-4000-8000-000000000002', 2, 'b', FALSE),
    ('e5200000-0012-4000-8000-000000000203', 'e5200000-0010-4000-8000-000000000002', 3, 'c', TRUE),
    ('e5200000-0012-4000-8000-000000000204', 'e5200000-0010-4000-8000-000000000002', 4, 'd', FALSE),
    ('e5200000-0012-4000-8000-000000000301', 'e5200000-0010-4000-8000-000000000003', 1, 'a', TRUE),
    ('e5200000-0012-4000-8000-000000000302', 'e5200000-0010-4000-8000-000000000003', 2, 'b', FALSE),
    ('e5200000-0012-4000-8000-000000000303', 'e5200000-0010-4000-8000-000000000003', 3, 'c', FALSE),
    ('e5200000-0012-4000-8000-000000000304', 'e5200000-0010-4000-8000-000000000003', 4, 'd', FALSE);

INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id, request_hash,
                      status, total_count, correct_count, score, started_at, submitted_at)
VALUES
    ('e5200000-0040-4000-8000-000000000001', 'e5200000-0000-4000-8000-000000000001', 'GRAMMAR', 'GRAMMAR_TOPIC',
     'e5200000-0050-4000-8000-000000000001', 'e5200000-0070-4000-8000-000000000001', repeat('a', 64),
     'SUBMITTED', 3, 1, 33, now() - interval '10 minutes', now() - interval '5 minutes'),
    ('e5200000-0040-4000-8000-000000000002', 'e5200000-0000-4000-8000-000000000001', 'GRAMMAR', 'GRAMMAR_TOPIC',
     'e5200000-0050-4000-8000-000000000001', 'e5200000-0070-4000-8000-000000000002', repeat('b', 64),
     'IN_PROGRESS', 3, NULL, NULL, now() - interval '2 minutes', NULL);

-- Snapshots (questions 1..3) for both attempts.
INSERT INTO attempt_question_snapshots (attempt_id, position, question_id, topic_id, question_type_code,
                                        practice_mode, prompt, explanation)
SELECT a.id, p.pos, p.q, 'e5200000-0050-4000-8000-000000000001', 'SINGLE_CHOICE', 'STANDARD',
       'q' || p.pos || ' prompt', 'q' || p.pos || ' because'
FROM (VALUES ('e5200000-0040-4000-8000-000000000001'::uuid), ('e5200000-0040-4000-8000-000000000002'::uuid)) a(id)
CROSS JOIN (VALUES (1, 'e5200000-0010-4000-8000-000000000001'::uuid),
                   (2, 'e5200000-0010-4000-8000-000000000002'::uuid),
                   (3, 'e5200000-0010-4000-8000-000000000003'::uuid)) p(pos, q);

-- Snapshot options: copy of the source options, one set per attempt.
INSERT INTO attempt_snapshot_options (id, attempt_id, question_position, position, body, is_correct)
SELECT (regexp_replace(o.id::text, '^e5200000-0012',
               CASE WHEN a.id = 'e5200000-0040-4000-8000-000000000001' THEN 'e5200000-0060' ELSE 'e5200000-0061' END))::uuid,
       a.id, p.pos, o.position, o.body, o.is_correct
FROM (VALUES ('e5200000-0040-4000-8000-000000000001'::uuid), ('e5200000-0040-4000-8000-000000000002'::uuid)) a(id)
CROSS JOIN (VALUES (1, 'e5200000-0010-4000-8000-000000000001'::uuid),
                   (2, 'e5200000-0010-4000-8000-000000000002'::uuid),
                   (3, 'e5200000-0010-4000-8000-000000000003'::uuid)) p(pos, q)
JOIN question_options o ON o.question_id = p.q;

-- Answers: SUBMITTED attempt answers q1 (correct) and q2 (wrong), leaves q3 blank.
-- IN_PROGRESS attempt answers q1 with a wrong option only.
INSERT INTO attempt_answers (attempt_id, question_position, selected_option_id, answered_at) VALUES
    ('e5200000-0040-4000-8000-000000000001', 1, 'e5200000-0060-4000-8000-000000000102', now() - interval '6 minutes'),
    ('e5200000-0040-4000-8000-000000000001', 2, 'e5200000-0060-4000-8000-000000000201', now() - interval '6 minutes'),
    ('e5200000-0040-4000-8000-000000000002', 1, 'e5200000-0061-4000-8000-000000000101', now() - interval '1 minutes');
