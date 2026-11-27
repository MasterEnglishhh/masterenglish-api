-- V16: Trường catalog cho practice_sets (additive, D8 v2).
ALTER TABLE practice_sets
    ADD COLUMN difficulty  VARCHAR(8),
    ADD COLUMN description TEXT,
    ADD CONSTRAINT practice_sets_c10 CHECK (difficulty IS NULL OR difficulty IN ('EASY','MEDIUM','HARD')),
    ADD CONSTRAINT practice_sets_c11 CHECK (description IS NULL OR (btrim(description) <> '' AND char_length(description) <= 2000));
