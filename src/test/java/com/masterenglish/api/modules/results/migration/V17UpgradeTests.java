package com.masterenglish.api.modules.results.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/** Upgrades V13 + post-V15 legacy writes to V17 and verifies T3 finality/backfill invariants. */
@Testcontainers
class V17UpgradeTests {

    private static final UUID A1 = UUID.fromString("e5200000-0040-4000-8000-000000000001");
    private static final UUID A2 = UUID.fromString("e5200000-0040-4000-8000-000000000002");
    private static final UUID A3 = UUID.fromString("e5200000-0040-4000-8000-000000000003");
    private static final UUID A4 = UUID.fromString("e5200000-0040-4000-8000-000000000004");

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    private static Timestamp a4AnsweredAt;

    @BeforeAll
    static void upgradeV13ThroughV15ToV17() throws Exception {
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
                .target("15")
                .load()
                .migrate();

        try (Connection c = connect()) {
            simulateV13WritesBetweenV15AndV17(c);
        }

        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("17")
                .load()
                .migrate();
    }

    private static void simulateV13WritesBetweenV15AndV17(Connection c) throws SQLException {
        // Case 2 setup: A2 was IN_PROGRESS during V15 (snapshots backfilled, is_correct NULL), then
        // submitted by V13 code before V17. Simulate V13 answering position 2 wrongly, leaving
        // position 3 unanswered, and updating attempts to SUBMITTED without setting is_correct.
        UUID q2WrongOption =
                (UUID)
                        row(
                                        c,
                                        "SELECT o.id FROM attempt_snapshot_options o"
                                                + " WHERE o.attempt_id = '"
                                                + A2
                                                + "' AND o.question_position = 2 AND NOT o.is_correct"
                                                + " LIMIT 1")
                                .get("id");
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO attempt_answers (attempt_id, question_position, selected_option_id, answered_at)"
                                + " VALUES (?, 2, ?, NOW())"
                                + " ON CONFLICT (attempt_id, question_position) DO UPDATE"
                                + " SET selected_option_id = EXCLUDED.selected_option_id,"
                                + " answered_at = EXCLUDED.answered_at, is_correct = NULL")) {
            ps.setObject(1, A2);
            ps.setObject(2, q2WrongOption);
            ps.executeUpdate();
        }
        try (PreparedStatement ps =
                c.prepareStatement(
                        "UPDATE attempts SET status = 'SUBMITTED', submitted_at = NOW(), answered_count = 2,"
                                + " correct_count = 1, score = 33, duration_seconds = 45, updated_at = NOW()"
                                + " WHERE id = ?")) {
            ps.setObject(1, A2);
            ps.executeUpdate();
        }

        // Grab user, topic, questions and options from A1 to build post-V15 V13-style IN_PROGRESS
        // attempts (A3 and A4) using only V13 columns.
        Map<String, Object> sample =
                row(c, "SELECT user_id, source_topic_id FROM attempts WHERE id = '" + A1 + "'");
        UUID userId = (UUID) sample.get("user_id");
        UUID topicId = (UUID) sample.get("source_topic_id");

        UUID q1 =
                (UUID)
                        row(
                                        c,
                                        "SELECT question_id FROM attempt_question_snapshots"
                                                + " WHERE attempt_id = '"
                                                + A1
                                                + "' AND position = 1")
                                .get("question_id");
        UUID q2 =
                (UUID)
                        row(
                                        c,
                                        "SELECT question_id FROM attempt_question_snapshots"
                                                + " WHERE attempt_id = '"
                                                + A1
                                                + "' AND position = 2")
                                .get("question_id");

        // A3: brand new V13 IN_PROGRESS attempt created after V15, with only 1 of 2 answers saved.
        insertV13InProgressAttempt(
                c,
                A3,
                userId,
                topicId,
                q1,
                q2,
                Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS)));

        // A4: V13 IN_PROGRESS attempt started 9 days ago, answered after V15 (answered_at recent),
        // while attempts.last_active_at remained stale at started_at.
        Timestamp nineDaysAgo = Timestamp.from(Instant.now().minus(9, ChronoUnit.DAYS));
        a4AnsweredAt =
                Timestamp.from(
                        Instant.now().minus(2, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS));
        UUID a4Selected = insertV13InProgressAttempt(c, A4, userId, topicId, q1, q2, nineDaysAgo);
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO attempt_answers (attempt_id, question_position, selected_option_id, answered_at)"
                                + " VALUES (?, 1, ?, ?)")) {
            ps.setObject(1, A4);
            ps.setObject(2, a4Selected);
            ps.setTimestamp(3, a4AnsweredAt);
            ps.executeUpdate();
        }
    }

    private static UUID insertV13InProgressAttempt(
            Connection c,
            UUID attemptId,
            UUID userId,
            UUID topicId,
            UUID q1,
            UUID q2,
            Timestamp startedAt)
            throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO attempts (id, user_id, source_type, source_topic_id, request_id,"
                                + " request_hash, status, total_count, correct_count, score,"
                                + " started_at, updated_at, last_active_at)"
                                + " VALUES (?, ?, 'GRAMMAR_TOPIC', ?, ?, ?, 'IN_PROGRESS', 2, 0, 0, ?, ?, ?)")) {
            ps.setObject(1, attemptId);
            ps.setObject(2, userId);
            ps.setObject(3, topicId);
            ps.setObject(4, UUID.randomUUID());
            ps.setString(5, "b".repeat(64));
            ps.setTimestamp(6, startedAt);
            ps.setTimestamp(7, startedAt);
            ps.setTimestamp(8, startedAt);
            ps.executeUpdate();
        }
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO attempt_question_snapshots (attempt_id, position, question_id, topic_id,"
                                + " question_type_code, practice_mode, prompt, explanation)"
                                + " VALUES (?, ?, ?, ?, 'SINGLE_CHOICE', 'STANDARD', ?, ?)")) {
            ps.setObject(1, attemptId);
            ps.setInt(2, 1);
            ps.setObject(3, q1);
            ps.setObject(4, topicId);
            ps.setString(5, "legacy q1");
            ps.setString(6, "legacy exp1");
            ps.executeUpdate();

            ps.setObject(1, attemptId);
            ps.setInt(2, 2);
            ps.setObject(3, q2);
            ps.setObject(4, topicId);
            ps.setString(5, "legacy q2");
            ps.setString(6, "legacy exp2");
            ps.executeUpdate();
        }

        UUID opt1Correct = UUID.randomUUID();
        UUID opt1Wrong = UUID.randomUUID();
        UUID opt2Correct = UUID.randomUUID();
        UUID opt2Wrong = UUID.randomUUID();
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO attempt_snapshot_options (id, attempt_id, question_position, position,"
                                + " source_option_id, body, is_correct)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            insertOpt(ps, opt1Correct, attemptId, 1, 1, "right1", true);
            insertOpt(ps, opt1Wrong, attemptId, 1, 2, "wrong1", false);
            insertOpt(ps, opt2Correct, attemptId, 2, 1, "right2", true);
            insertOpt(ps, opt2Wrong, attemptId, 2, 2, "wrong2", false);
        }
        return opt1Correct;
    }

    private static void insertOpt(
            PreparedStatement ps,
            UUID optId,
            UUID attemptId,
            int qPos,
            int pos,
            String body,
            boolean correct)
            throws SQLException {
        ps.setObject(1, optId);
        ps.setObject(2, attemptId);
        ps.setInt(3, qPos);
        ps.setInt(4, pos);
        ps.setObject(5, UUID.randomUUID());
        ps.setString(6, body);
        ps.setBoolean(7, correct);
        ps.executeUpdate();
    }

    @Test
    void v13AttemptsFinalized() throws SQLException {
        try (Connection c = connect()) {
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_snapshot_options WHERE is_correct IS NOT NULL"))
                    .isZero();
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_question_snapshots s"
                                            + " WHERE NOT EXISTS (SELECT 1 FROM attempt_answers aa"
                                            + " WHERE aa.attempt_id = s.attempt_id AND aa.question_position = s.position)"))
                    .isZero();
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM attempt_answers WHERE attempt_id = '"
                                            + A3
                                            + "' AND snapshot_id IS NOT NULL"))
                    .isEqualTo(2);

            assertThatThrownBy(
                            () ->
                                    execute(
                                            c,
                                            "UPDATE attempt_question_snapshots SET prompt = 'tamper' WHERE attempt_id = '"
                                                    + A1
                                                    + "' AND position = 1"))
                    .isInstanceOf(SQLException.class)
                    .extracting(e -> ((SQLException) e).getSQLState())
                    .isEqualTo("23514");

            assertThatThrownBy(
                            () ->
                                    execute(
                                            c,
                                            "DELETE FROM attempt_snapshot_options WHERE attempt_id = '"
                                                    + A1
                                                    + "'"))
                    .isInstanceOf(SQLException.class)
                    .extracting(e -> ((SQLException) e).getSQLState())
                    .isEqualTo("23514");
        }
    }

    @Test
    void inProgressDuringV15ThenSubmittedByV13GetsIsCorrect() throws SQLException {
        try (Connection c = connect()) {
            // A2 q1 was correct in fixture (or check selected = answer_key), q2 set to wrong
            // option,
            // q3 left unanswered (slot created with is_correct = false).
            Map<String, Object> q2 =
                    row(
                            c,
                            "SELECT is_correct FROM attempt_answers WHERE attempt_id = '"
                                    + A2
                                    + "' AND question_position = 2");
            assertThat(q2.get("is_correct")).isEqualTo(false);

            Map<String, Object> q3 =
                    row(
                            c,
                            "SELECT selected_option_id, is_correct FROM attempt_answers WHERE attempt_id = '"
                                    + A2
                                    + "' AND question_position = 3");
            assertThat(q3.get("selected_option_id")).isNull();
            assertThat(q3.get("is_correct")).isEqualTo(false);
        }
    }

    @Test
    void inProgressAnsweredAfterV15RefreshesLastActiveAt() throws SQLException {
        try (Connection c = connect()) {
            Timestamp lastActive =
                    (Timestamp)
                            row(c, "SELECT last_active_at FROM attempts WHERE id = '" + A4 + "'")
                                    .get("last_active_at");
            assertThat(lastActive.toInstant()).isAfterOrEqualTo(a4AnsweredAt.toInstant());
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private static String resource(String path) throws Exception {
        return new ClassPathResource(path).getContentAsString(UTF_8);
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static Map<String, Object> row(Connection c, String sql) throws SQLException {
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

    private static long count(Connection c, String sql) throws SQLException {
        return ((Number) row(c, sql).values().iterator().next()).longValue();
    }
}
