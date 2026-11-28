-- V23: holds module event publications that exhausted their retries (T5).
-- Spring Modulith reads only the oldest FAILED rows, up to a limit, and filters them afterwards,
-- so exhausted rows left in event_publication would stop every newer failure from being retried.
CREATE TABLE event_publication_dead_letter (
    LIKE event_publication INCLUDING DEFAULTS,
    moved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT event_publication_dead_letter_c1 PRIMARY KEY (id)
);

CREATE INDEX ix_event_publication_dead_letter_moved_at
    ON event_publication_dead_letter (moved_at);

COMMENT ON TABLE event_publication_dead_letter IS 'Publication đã hết lượt gửi lại, giữ để điều tra';
