-- V25: TOEIC practice schema, additive on top of V21-V24 (M08 + M05). V13 is not changed.
-- Snapshot-only columns stay nullable here; V28 makes them NOT NULL.

-- 1. Question types, groups, questions
CREATE TABLE question_types (
    code           VARCHAR(32) PRIMARY KEY,
    name           VARCHAR(100) NOT NULL,
    schema_version SMALLINT NOT NULL DEFAULT 1,
    enabled        BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT question_types_c1 CHECK (schema_version > 0 AND btrim(name) <> '')
);
INSERT INTO question_types (code, name, schema_version, enabled)
VALUES ('SINGLE_CHOICE', 'Single choice', 1, TRUE);

ALTER TABLE questions
    ADD CONSTRAINT fk_questions_question_type_code_question_types
        FOREIGN KEY (question_type_code) REFERENCES question_types (code) ON DELETE RESTRICT;

ALTER TABLE question_groups
    ADD CONSTRAINT question_groups_c6 CHECK (btrim(title) <> '');

ALTER TABLE questions
    ADD COLUMN option_order      VARCHAR(8) NOT NULL DEFAULT 'FIXED',
    ADD COLUMN question_kind     VARCHAR(24),
    ADD COLUMN insert_sentence   TEXT,
    ADD COLUMN prompt_speaker    VARCHAR(8),
    ADD COLUMN prompt_transcript TEXT,
    ADD COLUMN refs              JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN evidence          JSONB NOT NULL DEFAULT '[]'::jsonb,
    ALTER COLUMN prompt DROP NOT NULL;

ALTER TABLE questions
    DROP CONSTRAINT IF EXISTS questions_c2,
    DROP CONSTRAINT IF EXISTS questions_c4,
    DROP CONSTRAINT IF EXISTS questions_c6,
    DROP CONSTRAINT IF EXISTS questions_c7,
    DROP CONSTRAINT IF EXISTS questions_c8,
    DROP CONSTRAINT IF EXISTS questions_c9;

ALTER TABLE questions
    ADD CONSTRAINT questions_c7  CHECK (category IN ('VOCABULARY','GRAMMAR','TOEIC')),
    ADD CONSTRAINT questions_c8  CHECK (practice_mode IN
        ('STANDARD','TRANSLATE_EN_VI','TRANSLATE_VI_EN','LISTEN_AND_CHOOSE','FILL_OPTION')),
    ADD CONSTRAINT questions_c9  CHECK (
        (prompt IS NULL OR (btrim(prompt) <> '' AND char_length(prompt) <= 10000))
        AND btrim(explanation) <> '' AND char_length(explanation) <= 20000),
    ADD CONSTRAINT questions_c10 CHECK (category = 'TOEIC' OR prompt IS NOT NULL OR practice_mode = 'LISTEN_AND_CHOOSE'),
    -- part_number IS NOT NULL: CHECK coi NULL là đạt, nên TOEIC phải khai báo part rõ ràng.
    ADD CONSTRAINT questions_c11 CHECK (
        (category = 'TOEIC' AND part_number IS NOT NULL AND part_number BETWEEN 1 AND 7)
        OR (category <> 'TOEIC' AND part_number IS NULL)),
    -- group_position IS NOT NULL: BETWEEN alone yields NULL, which CHECK accepts.
    ADD CONSTRAINT questions_c12 CHECK (
        (group_id IS NULL AND group_position IS NULL AND blank_key IS NULL)
        OR (group_id IS NOT NULL AND group_position IS NOT NULL AND group_position BETWEEN 1 AND 10)),
    ADD CONSTRAINT questions_c13 CHECK (group_id IS NULL OR category <> 'TOEIC' OR part_number IN (3,4,6,7)),
    ADD CONSTRAINT questions_c14 CHECK (
        (group_id IS NULL AND blank_key IS NULL)
        OR (group_id IS NOT NULL
            AND (blank_key IS NOT NULL) = (category = 'TOEIC' AND part_number = 6)
            AND (blank_key IS NULL OR blank_key ~ '^b[1-9]$'))),
    ADD CONSTRAINT questions_c15 CHECK (option_order IN ('FIXED','SHUFFLED') AND (category <> 'TOEIC' OR option_order = 'FIXED')),
    ADD CONSTRAINT questions_c16 CHECK (
        (question_kind IS NULL OR question_kind IN
            ('STANDARD','GRAPHIC','INTENT','SENTENCE_INSERTION','INSERTION_POSITION','NOT_EXCEPT'))
        AND (category <> 'TOEIC' OR question_kind IS NOT NULL)
        AND (category = 'TOEIC' OR question_kind IS NULL OR question_kind = 'STANDARD')
        AND (question_kind IS DISTINCT FROM 'SENTENCE_INSERTION' OR part_number = 6)
        AND (question_kind IS DISTINCT FROM 'INSERTION_POSITION' OR part_number = 7)
        AND (question_kind IS DISTINCT FROM 'GRAPHIC' OR part_number IN (3,4))
        AND ((question_kind IS NOT DISTINCT FROM 'INSERTION_POSITION') = (insert_sentence IS NOT NULL))
        AND (insert_sentence IS NULL OR (btrim(insert_sentence) <> '' AND char_length(insert_sentence) <= 1000))),
    ADD CONSTRAINT questions_c18 CHECK (
        ((part_number IS NOT DISTINCT FROM 2) = (prompt_transcript IS NOT NULL))
        AND ((prompt_transcript IS NULL) = (prompt_speaker IS NULL))
        AND (prompt_speaker IS NULL OR prompt_speaker ~ '^(N|[MW]-(Am|Br|Cn|Au))$')
        AND (prompt_transcript IS NULL OR (btrim(prompt_transcript) <> '' AND char_length(prompt_transcript) <= 1000))),
    ADD CONSTRAINT questions_c19 CHECK (part_number NOT IN (1,2) OR prompt IS NULL),
    ADD CONSTRAINT questions_c20 CHECK (jsonb_typeof(refs) = 'array' AND jsonb_typeof(evidence) = 'array'
        AND octet_length(refs::text) <= 8192 AND octet_length(evidence::text) <= 8192);

ALTER TABLE question_options
    ADD COLUMN speaker VARCHAR(8),
    ADD CONSTRAINT question_options_c4 CHECK (speaker IS NULL OR speaker ~ '^(N|[MW]-(Am|Br|Cn|Au))$');

-- 2. Group materials, question materials, practice sets, set items, question words
ALTER TABLE group_materials
    DROP CONSTRAINT IF EXISTS group_materials_c2,
    DROP CONSTRAINT IF EXISTS group_materials_c3,
    DROP CONSTRAINT IF EXISTS group_materials_c4,
    DROP CONSTRAINT IF EXISTS group_materials_c5,
    DROP CONSTRAINT IF EXISTS group_materials_c6;

ALTER TABLE group_materials
    ALTER COLUMN material_type TYPE VARCHAR(16),
    ALTER COLUMN body TYPE JSONB USING CASE WHEN body IS NULL THEN '{}'::jsonb ELSE to_jsonb(body) END,
    ALTER COLUMN body SET DEFAULT '{}'::jsonb,
    ADD COLUMN visibility VARCHAR(16) GENERATED ALWAYS AS
        (CASE WHEN usage_role = 'STIMULUS' THEN 'BEFORE_SUBMIT' ELSE 'AFTER_SUBMIT' END) STORED;

ALTER TABLE group_materials
    ADD CONSTRAINT group_materials_c3 CHECK (position BETWEEN 1 AND 20),
    ADD CONSTRAINT group_materials_c5 CHECK (material_type IN ('TEXT','AUDIO','IMAGE','RICH_TEXT','CHAT','TABLE','TRANSCRIPT')),
    ADD CONSTRAINT group_materials_c6 CHECK (usage_role IN ('STIMULUS','TRANSCRIPT','EXPLANATION')),
    ADD CONSTRAINT group_materials_c7 CHECK ((material_type IN ('AUDIO','IMAGE')) = (media_id IS NOT NULL)),
    ADD CONSTRAINT group_materials_c8 CHECK ((material_type = 'TRANSCRIPT') = (usage_role = 'TRANSCRIPT')),
    ADD CONSTRAINT group_materials_c9 CHECK (material_type NOT IN ('AUDIO','IMAGE') OR usage_role = 'STIMULUS'),
    ADD CONSTRAINT group_materials_c10 CHECK (octet_length(body::text) <= 262144);

CREATE TABLE question_materials (
    id            UUID PRIMARY KEY,
    question_id   UUID NOT NULL CONSTRAINT fk_question_materials_question_id_questions
                       REFERENCES questions (id) ON DELETE RESTRICT,
    position      SMALLINT NOT NULL,
    document_key  VARCHAR(32) NOT NULL,
    material_type VARCHAR(16) NOT NULL,
    usage_role    VARCHAR(20) NOT NULL DEFAULT 'STIMULUS',
    visibility    VARCHAR(16) GENERATED ALWAYS AS
                  (CASE WHEN usage_role = 'STIMULUS' THEN 'BEFORE_SUBMIT' ELSE 'AFTER_SUBMIT' END) STORED,
    media_id      UUID CONSTRAINT fk_question_materials_media_id_media_assets
                       REFERENCES media_assets (id) ON DELETE RESTRICT,
    body          JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT question_materials_c1 UNIQUE (question_id, position),
    CONSTRAINT question_materials_c2 UNIQUE (question_id, document_key),
    CONSTRAINT question_materials_c3 CHECK (position BETWEEN 1 AND 20),
    CONSTRAINT question_materials_c4 CHECK (document_key ~ '^[a-z][a-z0-9_-]{0,31}$'),
    CONSTRAINT question_materials_c5 CHECK (material_type IN ('AUDIO','IMAGE','RICH_TEXT','CHAT','TABLE','TRANSCRIPT')),
    CONSTRAINT question_materials_c6 CHECK (usage_role IN ('STIMULUS','TRANSCRIPT','EXPLANATION')),
    CONSTRAINT question_materials_c7 CHECK ((material_type IN ('AUDIO','IMAGE')) = (media_id IS NOT NULL)),
    CONSTRAINT question_materials_c8 CHECK ((material_type = 'TRANSCRIPT') = (usage_role = 'TRANSCRIPT')),
    CONSTRAINT question_materials_c9 CHECK (material_type NOT IN ('AUDIO','IMAGE') OR usage_role = 'STIMULUS'),
    CONSTRAINT question_materials_c10 CHECK (jsonb_typeof(body) = 'object' AND octet_length(body::text) <= 262144)
);

ALTER TABLE practice_sets
    ADD CONSTRAINT practice_sets_c8 CHECK (btrim(title) <> ''),
    ADD CONSTRAINT practice_sets_c9 CHECK ((selection_mode = 'FIXED') = (selection_config = '{}'::jsonb));

ALTER TABLE set_items
    ADD CONSTRAINT set_items_c4 UNIQUE (set_id, question_id),
    ADD CONSTRAINT set_items_c5 UNIQUE (set_id, group_id);

CREATE INDEX ix_question_words_sense ON question_words (word_sense_id, question_id);

-- 3. attempts: TOEIC modes, scoring versions, lifecycle. Cột ước tính 990 không có (AD-1).
ALTER TABLE attempts
    ADD COLUMN attempt_mode              VARCHAR(16) NOT NULL DEFAULT 'PRACTICE',
    ADD COLUMN source_set_id             UUID CONSTRAINT fk_attempts_source_set_id_practice_sets
                                              REFERENCES practice_sets (id) ON DELETE RESTRICT,
    ADD COLUMN source_revision_id        UUID,
    ADD COLUMN source_config             JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN scoring_version           SMALLINT NOT NULL DEFAULT 1,
    ADD COLUMN answered_count            INTEGER,
    ADD COLUMN listening_correct         INTEGER,
    ADD COLUMN reading_correct           INTEGER,
    ADD COLUMN snapshot_sealed_at        TIMESTAMPTZ,
    ADD COLUMN last_active_at            TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN deadline_at               TIMESTAMPTZ,
    ADD COLUMN time_limit_seconds        INTEGER,
    ADD COLUMN submit_reason             VARCHAR(16),
    ADD COLUMN effective_finished_at     TIMESTAMPTZ,
    ADD COLUMN abandoned_at              TIMESTAMPTZ,
    ADD COLUMN duration_seconds          INTEGER;

ALTER TABLE attempts
    DROP CONSTRAINT attempts_c3,    -- category = 'GRAMMAR'
    DROP CONSTRAINT attempts_c4,    -- source_type
    DROP CONSTRAINT attempts_c6,    -- status
    DROP CONSTRAINT attempts_c7,    -- total_count 1..50
    DROP CONSTRAINT attempts_c10;   -- score 0..100

ALTER TABLE attempts
    ADD CONSTRAINT attempts_c13 CHECK (category IN ('VOCABULARY','GRAMMAR','TOEIC')),
    ADD CONSTRAINT attempts_c14 CHECK (source_type IN ('GRAMMAR_TOPIC','MIXED_GRAMMAR','PRACTICE_SET')),
    ADD CONSTRAINT attempts_c15 CHECK ((source_type = 'PRACTICE_SET') = (source_set_id IS NOT NULL)),
    ADD CONSTRAINT attempts_c16 CHECK (status IN ('IN_PROGRESS','SUBMITTED','ABANDONED')),
    ADD CONSTRAINT attempts_c17 CHECK (total_count BETWEEN 1 AND 200),
    ADD CONSTRAINT attempts_c18 CHECK (attempt_mode IN ('PRACTICE','EXAM')),
    ADD CONSTRAINT attempts_c19 CHECK (attempt_mode <> 'EXAM' OR deadline_at IS NOT NULL),
    ADD CONSTRAINT attempts_c20 CHECK ((deadline_at IS NULL) = (time_limit_seconds IS NULL)),
    ADD CONSTRAINT attempts_c21 CHECK (time_limit_seconds IS NULL OR (time_limit_seconds > 0
        AND deadline_at = started_at + make_interval(secs => time_limit_seconds))),
    ADD CONSTRAINT attempts_c22 CHECK (scoring_version IN (1, 2)),
    ADD CONSTRAINT attempts_c23 CHECK (
        (scoring_version = 1 AND (score IS NULL OR score BETWEEN 0 AND 100))
        OR (scoring_version = 2 AND (score IS NULL OR score IS NOT DISTINCT FROM correct_count))),
    ADD CONSTRAINT attempts_c24 CHECK (submit_reason IS NULL OR submit_reason IN ('MANUAL','TIME_LIMIT')),
    ADD CONSTRAINT attempts_c25 CHECK (submit_reason IS DISTINCT FROM 'TIME_LIMIT'
        OR (deadline_at IS NOT NULL AND effective_finished_at IS NOT DISTINCT FROM deadline_at)),
    ADD CONSTRAINT attempts_c26 CHECK (scoring_version = 1 OR status <> 'SUBMITTED' OR (
        submit_reason IS NOT NULL AND answered_count IS NOT NULL AND effective_finished_at IS NOT NULL
        AND duration_seconds IS NOT NULL AND snapshot_sealed_at IS NOT NULL)),
    ADD CONSTRAINT attempts_c27 CHECK ((status = 'ABANDONED') = (abandoned_at IS NOT NULL)),
    ADD CONSTRAINT attempts_c28 CHECK (status <> 'IN_PROGRESS' OR num_nonnulls(
        submit_reason, answered_count, effective_finished_at, duration_seconds,
        listening_correct, reading_correct, abandoned_at) = 0),
    ADD CONSTRAINT attempts_c29 CHECK (category = 'TOEIC' OR (listening_correct IS NULL AND reading_correct IS NULL)),
    ADD CONSTRAINT attempts_c30 CHECK (category <> 'TOEIC' OR status <> 'SUBMITTED' OR (
        listening_correct IS NOT NULL AND reading_correct IS NOT NULL
        AND listening_correct + reading_correct = correct_count)),
    ADD CONSTRAINT attempts_c31 CHECK (answered_count IS NULL OR answered_count BETWEEN 0 AND total_count),
    ADD CONSTRAINT attempts_c32 CHECK (duration_seconds IS NULL OR duration_seconds >= 0),
    ADD CONSTRAINT attempts_c33 CHECK (jsonb_typeof(source_config) = 'object' AND octet_length(source_config::text) <= 16384);

-- 4. Snapshots, options, answers, media refs
CREATE TABLE attempt_group_snapshots (
    id                      UUID PRIMARY KEY,
    attempt_id              UUID NOT NULL CONSTRAINT fk_attempt_group_snapshots_attempt_id_attempts
                                 REFERENCES attempts (id) ON DELETE RESTRICT,
    source_group_id         UUID NOT NULL CONSTRAINT fk_attempt_group_snapshots_source_group_id_question_groups
                                 REFERENCES question_groups (id) ON DELETE RESTRICT,
    source_revision_id      UUID NOT NULL,
    ordinal                 SMALLINT NOT NULL,
    schema_version          SMALLINT NOT NULL DEFAULT 1,
    category                VARCHAR(16) NOT NULL,
    part_number             SMALLINT NOT NULL,
    expected_question_count SMALLINT NOT NULL,
    public_snapshot         JSONB NOT NULL,
    private_snapshot        JSONB,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT attempt_group_snapshots_c1 UNIQUE (attempt_id, id),
    CONSTRAINT attempt_group_snapshots_c2 UNIQUE (attempt_id, source_group_id),
    CONSTRAINT attempt_group_snapshots_c3 UNIQUE (attempt_id, ordinal),
    CONSTRAINT attempt_group_snapshots_c4 CHECK (ordinal BETWEEN 1 AND 200 AND schema_version = 1),
    CONSTRAINT attempt_group_snapshots_c5 CHECK (category = 'TOEIC' AND part_number IN (3,4,6,7)),
    CONSTRAINT attempt_group_snapshots_c6 CHECK (part_number NOT IN (3,4) OR expected_question_count = 3),
    CONSTRAINT attempt_group_snapshots_c7 CHECK (part_number <> 6 OR expected_question_count = 4),
    CONSTRAINT attempt_group_snapshots_c8 CHECK (part_number <> 7 OR expected_question_count BETWEEN 2 AND 5),
    CONSTRAINT attempt_group_snapshots_c9 CHECK (jsonb_typeof(public_snapshot) = 'object'
        AND octet_length(public_snapshot::text) <= 1048576
        AND (public_snapshot->>'schema_version')::int IS NOT DISTINCT FROM schema_version
        AND (public_snapshot->>'part_number')::int IS NOT DISTINCT FROM part_number),
    CONSTRAINT attempt_group_snapshots_c10 CHECK (private_snapshot IS NULL OR (
        jsonb_typeof(private_snapshot) = 'object' AND octet_length(private_snapshot::text) <= 1048576
        AND jsonb_typeof(private_snapshot->'materials') IS NOT DISTINCT FROM 'array'
        AND jsonb_array_length(private_snapshot->'materials') >= 1)),
    CONSTRAINT fk_attempt_group_snapshots_source_revision
        FOREIGN KEY (source_group_id, source_revision_id) REFERENCES content_revisions (content_item_id, id) ON DELETE RESTRICT
);

ALTER TABLE attempt_question_snapshots
    ADD COLUMN id                     UUID NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN group_snapshot_id      UUID,
    ADD COLUMN source_revision_id     UUID,
    ADD COLUMN category               VARCHAR(16),
    ADD COLUMN part_number            SMALLINT,
    ADD COLUMN display_number         SMALLINT,
    ADD COLUMN option_order           VARCHAR(8),
    ADD COLUMN schema_version         SMALLINT,
    ADD COLUMN grading_policy_version VARCHAR(32),
    ADD COLUMN question_snapshot      JSONB,
    ADD COLUMN answer_key_snapshot    JSONB,
    ALTER COLUMN topic_id    DROP NOT NULL,
    ALTER COLUMN prompt      DROP NOT NULL,
    ALTER COLUMN explanation DROP NOT NULL,
    DROP CONSTRAINT attempt_question_snapshots_c3;   -- position 1..50

ALTER TABLE attempt_question_snapshots
    ADD CONSTRAINT attempt_question_snapshots_c4 UNIQUE (id),
    ADD CONSTRAINT attempt_question_snapshots_c5 UNIQUE (attempt_id, position, id),
    ADD CONSTRAINT attempt_question_snapshots_c6 CHECK (position BETWEEN 1 AND 200),
    ADD CONSTRAINT attempt_question_snapshots_c7 CHECK (display_number IS NULL OR display_number BETWEEN 1 AND 200),
    ADD CONSTRAINT attempt_question_snapshots_c8 CHECK (grading_policy_version IS NULL OR grading_policy_version = 'SINGLE_CHOICE_V1'),
    ADD CONSTRAINT attempt_question_snapshots_c9 CHECK (option_order IS NULL OR option_order IN ('FIXED','SHUFFLED')),
    ADD CONSTRAINT attempt_question_snapshots_c10 CHECK (
        (schema_version IS NULL                                   -- dòng V13 / code V13 trước T3
            AND prompt IS NOT NULL AND explanation IS NOT NULL AND topic_id IS NOT NULL
            AND question_snapshot IS NULL AND answer_key_snapshot IS NULL)
        OR (schema_version = 1
            AND question_snapshot IS NOT NULL AND answer_key_snapshot IS NOT NULL
            AND category IS NOT NULL AND display_number IS NOT NULL
            AND grading_policy_version IS NOT NULL AND option_order IS NOT NULL
            AND ((prompt IS NULL AND explanation IS NULL AND source_revision_id IS NOT NULL)
                 OR (question_snapshot->>'legacy_backfill') IS NOT DISTINCT FROM 'true'))),
    ADD CONSTRAINT attempt_question_snapshots_c11 CHECK (schema_version IS NULL OR (
        (category = 'TOEIC' AND part_number IS NOT NULL AND part_number BETWEEN 1 AND 7 AND topic_id IS NULL)
        OR (category = 'GRAMMAR' AND part_number IS NULL AND topic_id IS NOT NULL)
        OR (category = 'VOCABULARY' AND part_number IS NULL AND topic_id IS NULL))),
    ADD CONSTRAINT attempt_question_snapshots_c12 CHECK (question_snapshot IS NULL OR (
        jsonb_typeof(question_snapshot) = 'object' AND octet_length(question_snapshot::text) <= 1048576
        AND (question_snapshot->>'schema_version')::int IS NOT DISTINCT FROM schema_version
        AND question_snapshot->>'category' IS NOT DISTINCT FROM category
        AND (question_snapshot->>'part_number')::int IS NOT DISTINCT FROM part_number
        AND question_snapshot->>'option_order' IS NOT DISTINCT FROM option_order)),
    ADD CONSTRAINT attempt_question_snapshots_c13 CHECK (answer_key_snapshot IS NULL OR (
        jsonb_typeof(answer_key_snapshot) = 'object' AND octet_length(answer_key_snapshot::text) <= 1048576
        AND (answer_key_snapshot->>'schema_version')::int IS NOT DISTINCT FROM schema_version
        AND (answer_key_snapshot->>'correct_option_snapshot_id') IS NOT NULL)),
    ADD CONSTRAINT fk_attempt_question_snapshots_group
        FOREIGN KEY (attempt_id, group_snapshot_id) REFERENCES attempt_group_snapshots (attempt_id, id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_attempt_question_snapshots_source_revision
        FOREIGN KEY (question_id, source_revision_id) REFERENCES content_revisions (content_item_id, id) ON DELETE RESTRICT;

ALTER TABLE attempt_snapshot_options
    ADD COLUMN snapshot_id      UUID,
    ADD COLUMN label            CHAR(1),
    ADD COLUMN source_option_id UUID,
    ALTER COLUMN body       DROP NOT NULL,
    ALTER COLUMN is_correct DROP NOT NULL;

ALTER TABLE attempt_snapshot_options
    ADD CONSTRAINT attempt_snapshot_options_c5 CHECK (label IS NULL OR label = chr(64 + position)),
    ADD CONSTRAINT attempt_snapshot_options_c6 UNIQUE (snapshot_id, id),
    ADD CONSTRAINT attempt_snapshot_options_c7 CHECK ((label IS NULL) = (snapshot_id IS NULL)),
    ADD CONSTRAINT attempt_snapshot_options_c8 CHECK (body IS NULL OR btrim(body) <> ''),
    ADD CONSTRAINT fk_attempt_snapshot_options_snapshot
        FOREIGN KEY (attempt_id, question_position, snapshot_id)
        REFERENCES attempt_question_snapshots (attempt_id, position, id) ON DELETE RESTRICT;

ALTER TABLE attempt_answers
    ADD COLUMN snapshot_id     UUID,
    ADD COLUMN version         INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN is_correct      BOOLEAN,
    ADD COLUMN last_request_id UUID,
    ADD COLUMN updated_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN selected_option_id DROP NOT NULL,
    ALTER COLUMN answered_at DROP NOT NULL,
    ALTER COLUMN answered_at DROP DEFAULT;

ALTER TABLE attempt_answers
    ADD CONSTRAINT attempt_answers_c4 CHECK (version >= 0),
    ADD CONSTRAINT attempt_answers_c5 CHECK ((selected_option_id IS NULL) = (answered_at IS NULL)),
    ADD CONSTRAINT attempt_answers_c6 UNIQUE (attempt_id, snapshot_id),
    ADD CONSTRAINT fk_attempt_answers_snapshot
        FOREIGN KEY (attempt_id, question_position, snapshot_id)
        REFERENCES attempt_question_snapshots (attempt_id, position, id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_attempt_answers_snapshot_option
        FOREIGN KEY (snapshot_id, selected_option_id)
        REFERENCES attempt_snapshot_options (snapshot_id, id) ON DELETE RESTRICT;

ALTER TABLE attempt_answers SET (fillfactor = 90);

CREATE TABLE attempt_media_refs (
    attempt_id     UUID NOT NULL CONSTRAINT fk_attempt_media_refs_attempt_id_attempts
                        REFERENCES attempts (id) ON DELETE RESTRICT,
    media_asset_id UUID NOT NULL CONSTRAINT fk_attempt_media_refs_media_asset_id_media_assets
                        REFERENCES media_assets (id) ON DELETE RESTRICT,
    CONSTRAINT attempt_media_refs_c1 PRIMARY KEY (attempt_id, media_asset_id)
);
CREATE INDEX ix_attempt_media_refs_media ON attempt_media_refs (media_asset_id);
