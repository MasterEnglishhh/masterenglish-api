-- Clone a real, sealed/graded 200-question attempt 499 times with new owned snapshot IDs.
-- Runs in a test-only transaction containing m06_template(id).
CREATE TEMP TABLE m06_clones ON COMMIT DROP AS SELECT gen_random_uuid() AS id FROM generate_series(1,499);
INSERT INTO attempts
SELECT (jsonb_populate_record(NULL::attempts,to_jsonb(a)||jsonb_build_object('id',c.id,'request_id',gen_random_uuid()))).*
FROM attempts a JOIN m06_template t ON t.id=a.id CROSS JOIN m06_clones c;

CREATE TEMP TABLE m06_groups ON COMMIT DROP AS
SELECT c.id AS attempt_id,g.id AS old_id,gen_random_uuid() AS id
FROM m06_clones c CROSS JOIN attempt_group_snapshots g JOIN m06_template t ON t.id=g.attempt_id;
INSERT INTO attempt_group_snapshots
SELECT (jsonb_populate_record(NULL::attempt_group_snapshots,to_jsonb(g)||jsonb_build_object('id',m.id,'attempt_id',m.attempt_id))).*
FROM m06_groups m JOIN attempt_group_snapshots g ON g.id=m.old_id;

CREATE TEMP TABLE m06_questions ON COMMIT DROP AS
SELECT c.id AS attempt_id,s.id AS old_id,gen_random_uuid() AS id
FROM m06_clones c CROSS JOIN attempt_question_snapshots s JOIN m06_template t ON t.id=s.attempt_id;
CREATE INDEX ON m06_questions(old_id,attempt_id);
CREATE TEMP TABLE m06_options ON COMMIT DROP AS
SELECT q.attempt_id,o.id AS old_id,gen_random_uuid() AS id,q.id AS snapshot_id
FROM m06_questions q JOIN attempt_snapshot_options o ON o.snapshot_id=q.old_id;
CREATE INDEX ON m06_options(attempt_id,old_id);

INSERT INTO attempt_question_snapshots
SELECT (jsonb_populate_record(NULL::attempt_question_snapshots,to_jsonb(s)||jsonb_build_object(
    'id',q.id,'attempt_id',q.attempt_id,'group_snapshot_id',g.id,
    'question_snapshot',jsonb_set(s.question_snapshot,'{meta,topic_ids}', '["00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000002"]'::jsonb,true),
    'answer_key_snapshot',s.answer_key_snapshot||jsonb_build_object('correct_option_snapshot_id',o.id::text)))).*
FROM m06_questions q JOIN attempt_question_snapshots s ON s.id=q.old_id
LEFT JOIN m06_groups g ON g.attempt_id=q.attempt_id AND g.old_id=s.group_snapshot_id
JOIN m06_options o ON o.attempt_id=q.attempt_id AND o.old_id=(s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid;

INSERT INTO attempt_snapshot_options
SELECT (jsonb_populate_record(NULL::attempt_snapshot_options,to_jsonb(o)||jsonb_build_object(
    'id',m.id,'attempt_id',m.attempt_id,'snapshot_id',m.snapshot_id))).*
FROM m06_options m JOIN attempt_snapshot_options o ON o.id=m.old_id;

INSERT INTO attempt_answers
SELECT (jsonb_populate_record(NULL::attempt_answers,to_jsonb(a)||jsonb_build_object(
    'attempt_id',q.attempt_id,'snapshot_id',q.id,'selected_option_id',o.id))).*
FROM m06_questions q JOIN attempt_answers a ON a.snapshot_id=q.old_id
LEFT JOIN m06_options o ON o.attempt_id=q.attempt_id AND o.old_id=a.selected_option_id;

INSERT INTO attempt_media_refs(attempt_id,media_asset_id)
SELECT c.id,m.media_asset_id FROM m06_clones c CROSS JOIN attempt_media_refs m JOIN m06_template t ON t.id=m.attempt_id;
