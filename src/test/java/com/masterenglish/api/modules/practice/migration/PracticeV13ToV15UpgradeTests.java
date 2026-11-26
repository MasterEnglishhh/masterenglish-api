package com.masterenglish.api.modules.practice.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Upgrades a V13 database that holds GRAMMAR attempts to V15 (brief T1 §11.2). Runs once per class:
 * fixture at V13, then migrate to the latest version. V15 is re-run with Statement.execute because
 * ScriptUtils does not understand dollar-quoted DO blocks.
 */
@Testcontainers
class PracticeV13ToV15UpgradeTests {
    static final String A1 = "e5200000-0040-4000-8000-000000000001";
    static final String A2 = "e5200000-0040-4000-8000-000000000002";
    static final String TOPIC = "e5200000-0050-4000-8000-000000000001";

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @BeforeAll
    static void upgradeFixture() throws Exception {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("13")
                .load()
                .migrate();
        try (Connection c = connect()) {
            execute(c, resource("db/m05-upgrade/v13_grammar_fixture.sql"));
        }
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    static String resource(String path) throws Exception {
        return new ClassPathResource(path).getContentAsString(UTF_8);
    }

    static void execute(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement()) {
            st.execute(sql);
        }
    }

    static Map<String, Object> row(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertThat(rs.next()).as(sql).isTrue();
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                values.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
            }
            return values;
        }
    }

    static long count(Connection c, String sql) throws SQLException {
        return ((Number) row(c, sql).values().iterator().next()).longValue();
    }

    @Test
    void submittedAndInProgressGrammarAttemptsAreBackfilled() throws SQLException {
        try (Connection c = connect()) {
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_question_snapshots WHERE attempt_id IN ('"
                                            + A1
                                            + "', '"
                                            + A2
                                            + "') AND schema_version = 1 AND question_snapshot->>'legacy_backfill' = 'true'"))
                    .isEqualTo(6);
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_question_snapshots s"
                                            + " JOIN attempt_snapshot_options o ON o.attempt_id = s.attempt_id AND o.question_position = s.position"
                                            + " AND o.is_correct WHERE s.attempt_id IN ('"
                                            + A1
                                            + "', '"
                                            + A2
                                            + "')"
                                            + " AND (s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid = o.id"))
                    .isEqualTo(6);
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_snapshot_options WHERE attempt_id IN ('"
                                            + A1
                                            + "', '"
                                            + A2
                                            + "') AND (snapshot_id IS NULL OR label IS NULL OR label <> chr(64 + position))"))
                    .isZero();
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_answers WHERE attempt_id IN ('"
                                            + A1
                                            + "', '"
                                            + A2
                                            + "') AND snapshot_id IS NULL"))
                    .isZero();
            assertThat(
                            row(
                                            c,
                                            "SELECT is_correct FROM attempt_answers WHERE attempt_id = '"
                                                    + A1
                                                    + "' AND question_position = 1")
                                    .get("is_correct"))
                    .isEqualTo(true);
            assertThat(
                            row(
                                            c,
                                            "SELECT is_correct FROM attempt_answers WHERE attempt_id = '"
                                                    + A1
                                                    + "' AND question_position = 2")
                                    .get("is_correct"))
                    .isEqualTo(false);
            assertThat(
                            row(
                                    c,
                                    "SELECT answered_count, submit_reason, duration_seconds >= 0 AS ok FROM attempts"
                                            + " WHERE id = '"
                                            + A1
                                            + "'"))
                    .containsEntry("answered_count", 2)
                    .containsEntry("submit_reason", "MANUAL")
                    .containsEntry("ok", true);
            assertThat(
                            row(
                                            c,
                                            "SELECT is_correct FROM attempt_answers WHERE attempt_id = '"
                                                    + A2
                                                    + "' AND question_position = 1")
                                    .get("is_correct"))
                    .isNull();
            assertThat(
                            row(
                                    c,
                                    "SELECT prompt, explanation FROM attempt_question_snapshots WHERE attempt_id = '"
                                            + A1
                                            + "' AND position = 1"))
                    .containsEntry("prompt", "q1 prompt")
                    .containsEntry("explanation", "q1 because");
        }
    }

    @Test
    void legacyRowsKeepScoringVersion1() throws SQLException {
        try (Connection c = connect()) {
            assertThat(
                            row(
                                    c,
                                    "SELECT scoring_version, score FROM attempts WHERE id = '"
                                            + A1
                                            + "'"))
                    .containsEntry("scoring_version", 1)
                    .containsEntry("score", 33);
        }
    }

    /** xmin changes whenever a row is UPDATEd, so equal xmins mean the re-run touched no row. */
    @Test
    void backfillIsRerunnableWithoutTouchingRows() throws Exception {
        String ids = "'" + A1 + "', '" + A2 + "'";
        String[] queries = {
            "SELECT id::text, xmin::text FROM attempts WHERE id IN (" + ids + ")",
            "SELECT attempt_id || '#' || position, xmin::text FROM attempt_question_snapshots WHERE attempt_id IN ("
                    + ids
                    + ")",
            "SELECT id::text, xmin::text FROM attempt_snapshot_options WHERE attempt_id IN ("
                    + ids
                    + ")",
            "SELECT attempt_id || '#' || question_position, xmin::text FROM attempt_answers WHERE attempt_id IN ("
                    + ids
                    + ")"
        };
        try (Connection c = connect()) {
            var before = xmins(c, queries);
            execute(c, resource("db/migration/V15__practice_backfill_v13_attempts.sql"));
            assertThat(xmins(c, queries)).isEqualTo(before);
        }
    }

    static Map<String, String> xmins(Connection c, String[] queries) throws SQLException {
        Map<String, String> result = new LinkedHashMap<>();
        for (String query : queries) {
            try (var st = c.createStatement();
                    ResultSet rs = st.executeQuery(query)) {
                while (rs.next()) {
                    result.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        return result;
    }

    @Test
    void v13StyleWritesStillAccepted() throws SQLException {
        String attempt = UUID.randomUUID().toString();
        try (Connection c = connect()) {
            execute(
                    c,
                    "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id,"
                            + " request_hash, status, total_count) VALUES ('"
                            + attempt
                            + "', 'e5200000-0000-4000-8000-000000000001', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                            + TOPIC
                            + "', gen_random_uuid(), repeat('c', 64), 'IN_PROGRESS', 1)");
            execute(
                    c,
                    "INSERT INTO attempt_question_snapshots (attempt_id, position, question_id, topic_id,"
                            + " question_type_code, practice_mode, prompt, explanation) VALUES ('"
                            + attempt
                            + "', 1, 'e5200000-0010-4000-8000-000000000001', '"
                            + TOPIC
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'p', 'e')");
            execute(
                    c,
                    "INSERT INTO attempt_snapshot_options (id, attempt_id, question_position, position, body,"
                            + " is_correct) VALUES (gen_random_uuid(), '"
                            + attempt
                            + "', 1, 1, 'x', TRUE)");
            assertThat(
                            row(
                                    c,
                                    "SELECT schema_version FROM attempt_question_snapshots WHERE attempt_id = '"
                                            + attempt
                                            + "'"))
                    .containsEntry("schema_version", null);
        }
    }
}
