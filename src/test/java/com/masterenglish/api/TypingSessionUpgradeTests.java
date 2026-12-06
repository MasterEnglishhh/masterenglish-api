package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

class TypingSessionUpgradeTests {

    @Test
    void upgradesV36InProgressSessionsWithoutLosingTheirProgress() {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var dataSource =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(dataSource);
            Flyway.configure().dataSource(dataSource).target("36").load().migrate();

            UUID userId = UUID.randomUUID();
            UUID deckId = UUID.randomUUID();
            UUID revisionId = UUID.randomUUID();
            UUID legacySessionId = UUID.randomUUID();
            UUID activeSessionId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO users (id,email,password_hash,first_name,last_name) VALUES (?, 'typing-upgrade@example.com', 'hash', 'Test', 'Learner')",
                    userId);
            jdbc.update(
                    "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'DECK', ?)",
                    deckId,
                    userId);
            jdbc.update(
                    """
                    INSERT INTO content_revisions
                        (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)
                    VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)
                    """,
                    revisionId,
                    deckId,
                    userId,
                    userId);
            jdbc.update(
                    "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                    revisionId);
            jdbc.update(
                    "UPDATE content_items SET published_revision_id = ? WHERE id = ?",
                    revisionId,
                    deckId);
            jdbc.update(
                    "INSERT INTO decks (id, published_revision_id, title) VALUES (?, ?, 'Upgrade deck')",
                    deckId,
                    revisionId);
            jdbc.update(
                    """
                    INSERT INTO vocab_typing_sessions
                        (id, user_id, deck_id, mode, difficulty, status, wave_reached, started_at)
                    VALUES (?, ?, ?, 'ENDLESS', 'HARD', 'IN_PROGRESS', 0, CURRENT_TIMESTAMP),
                           (?, ?, ?, 'RECALL_RAIN', 'RELAXED', 'IN_PROGRESS', 3, CURRENT_TIMESTAMP)
                    """,
                    legacySessionId,
                    userId,
                    deckId,
                    activeSessionId,
                    userId,
                    deckId);

            var flyway = Flyway.configure().dataSource(dataSource).load();
            flyway.migrate();
            flyway.validate();

            assertThat(
                            jdbc.queryForMap(
                                    "SELECT status, wave_reached FROM vocab_typing_sessions WHERE id = ?",
                                    legacySessionId))
                    .containsEntry("status", "IN_PROGRESS")
                    .containsEntry("wave_reached", 1);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT wave_reached FROM vocab_typing_sessions WHERE id = ?",
                                    Integer.class,
                                    activeSessionId))
                    .isEqualTo(3);
        }
    }
}
