package com.masterenglish.api.modules.practice.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V14 rules on the seeded database (brief T1 §11.2). Each rejection runs in a savepoint; nothing is
 * kept.
 */
@Testcontainers
class PracticeSchemaV14Tests {
    static final String USER = "e5000000-0001-4000-8000-000000000001";
    static final String TOPIC = "e5000000-0050-4000-8000-000000000001";
    static final String GROUP1 = "e5000000-0020-4000-8000-000000000001";
    static final String GROUP1_REV = "e5000000-0021-4000-8000-000000000001";
    static final String SET1 = "e5000000-0030-4000-8000-000000000001";
    static final String SET3 = "e5000000-0030-4000-8000-000000000003";
    static final String Q01 = "e5000000-0010-4000-8000-000000000001";
    static final String Q03 = "e5000000-0010-4000-8000-000000000003";
    static final String Q05 = "e5000000-0010-4000-8000-000000000005";
    static final String Q14 = "e5000000-0010-4000-8000-000000000014";
    static final String Q20 = "e5000000-0010-4000-8000-000000000020";
    static final String Q41 = "e5000000-0010-4000-8000-000000000041";

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @BeforeAll
    static void migrateAndSeed() {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("27")
                .load()
                .migrate();
        Flyway seedBase =
                Flyway.configure()
                        .dataSource(
                                postgres.getJdbcUrl(),
                                postgres.getUsername(),
                                postgres.getPassword())
                        .load();
        LocalM05SeedRunner.seedFlyway(seedBase).migrate();
    }

    static Connection connect() throws SQLException {
        Connection connection =
                DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        connection.setAutoCommit(false);
        return connection;
    }

    /**
     * Runs the statement in a savepoint and asserts it fails on the named constraint. SQLSTATE
     * alone is not enough: another rule could reject the same row for a different reason.
     */
    static void rejects(Connection c, String sql, String constraint) throws SQLException {
        Savepoint savepoint = c.setSavepoint();
        try (var st = c.createStatement()) {
            st.executeUpdate(sql);
        } catch (SQLException e) {
            c.rollback(savepoint);
            assertThat(e.getMessage()).as(sql).contains("\"" + constraint + "\"");
            return;
        }
        fail("Accepted but must be rejected: " + sql);
    }

    static void execute(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    static String attemptInsert(String id, int total, String status) {
        return "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id,"
                + " request_hash, status, total_count) VALUES ('"
                + id
                + "', '"
                + USER
                + "', 'GRAMMAR',"
                + " 'GRAMMAR_TOPIC', '"
                + TOPIC
                + "', gen_random_uuid(), repeat('a', 64), '"
                + status
                + "', "
                + total
                + ")";
    }

    /**
     * SUBMITTED attempt with scoring_version 2 that passes every rule except the one under test.
     */
    static String submittedV2(String id, String score, String submitReason) {
        return "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id,"
                + " request_hash, status, total_count, correct_count, score, submitted_at,"
                + " scoring_version, submit_reason, answered_count, effective_finished_at,"
                + " duration_seconds, snapshot_sealed_at) VALUES ('"
                + id
                + "', '"
                + USER
                + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                + TOPIC
                + "', gen_random_uuid(), repeat('a', 64), 'SUBMITTED', 2, 1, "
                + score
                + ", now(), 2, "
                + submitReason
                + ", 1, now(), 5, now())";
    }

    /**
     * TIME_LIMIT attempt: deadline is 10:10 (600 s after start); effectiveFinished decides the
     * rule.
     */
    static String timedSubmit(String id, String effectiveFinished) {
        return "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id,"
                + " request_hash, status, total_count, correct_count, score, submitted_at, started_at,"
                + " time_limit_seconds, deadline_at, scoring_version, submit_reason, answered_count,"
                + " effective_finished_at, duration_seconds, snapshot_sealed_at) VALUES ('"
                + id
                + "', '"
                + USER
                + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                + TOPIC
                + "', gen_random_uuid(), repeat('a', 64), 'SUBMITTED', 2, 1, 1,"
                + " '2026-01-01 10:05:00+00', '2026-01-01 10:00:00+00', 600,"
                + " '2026-01-01 10:10:00+00', 2, 'TIME_LIMIT', 1, '"
                + effectiveFinished
                + "', 300, '2026-01-01 10:00:00+00')";
    }

    @Test
    void toeicQuestionMustUseFixedOptionOrder() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET option_order = 'SHUFFLED' WHERE id = '" + Q05 + "'",
                    "questions_c15");
        }
    }

    @Test
    void toeicQuestionMustHavePart() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET part_number = NULL WHERE id = '" + Q05 + "'",
                    "questions_c11");
        }
    }

    @Test
    void part6RequiresBlankKeyAndOthersForbidIt() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET blank_key = NULL WHERE id = '" + Q14 + "'",
                    "questions_c14");
            // Q05 (Part 3) has group_id so questions_c12 passes and questions_c14 rejects.
            rejects(
                    c,
                    "UPDATE questions SET blank_key = 'b1' WHERE id = '" + Q05 + "'",
                    "questions_c14");
        }
    }

    @Test
    void part1And2MustNotHavePrompt() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET prompt = 'x' WHERE id = '" + Q01 + "'",
                    "questions_c19");
        }
    }

    @Test
    void part2RequiresSpokenPrompt() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET prompt_transcript = NULL WHERE id = '" + Q03 + "'",
                    "questions_c18");
        }
    }

    @Test
    void insertionPositionRequiresSentence() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE questions SET insert_sentence = NULL WHERE id = '" + Q20 + "'",
                    "questions_c16");
        }
    }

    @Test
    void statusExpiredIsRejectedAndTotalCountIsCappedAt200() throws SQLException {
        try (Connection c = connect()) {
            rejects(c, attemptInsert(UUID.randomUUID().toString(), 3, "EXPIRED"), "attempts_c16");
            rejects(
                    c,
                    attemptInsert(UUID.randomUUID().toString(), 201, "IN_PROGRESS"),
                    "attempts_c17");
            execute(c, attemptInsert(UUID.randomUUID().toString(), 200, "IN_PROGRESS"));
        }
    }

    @Test
    void answerOptionMustBelongToAnswerSnapshot() throws SQLException {
        String attempt = UUID.randomUUID().toString();
        String snapshot = UUID.randomUUID().toString();
        String option = UUID.randomUUID().toString();
        try (Connection c = connect()) {
            execute(c, attemptInsert(attempt, 1, "IN_PROGRESS"));
            execute(
                    c,
                    "INSERT INTO attempt_question_snapshots (id, attempt_id, position, question_id, topic_id,"
                            + " question_type_code, practice_mode, prompt, explanation) VALUES ('"
                            + snapshot
                            + "', '"
                            + attempt
                            + "', 1, '"
                            + Q41
                            + "', '"
                            + TOPIC
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'p', 'e')");
            // Lựa chọn kiểu V13 (snapshot_id NULL) ở đúng vị trí: chỉ FK mới của V14 chặn được.
            execute(
                    c,
                    "INSERT INTO attempt_snapshot_options (id, attempt_id, question_position, position, body,"
                            + " is_correct) VALUES ('"
                            + option
                            + "', '"
                            + attempt
                            + "', 1, 1, 'x', TRUE)");
            rejects(
                    c,
                    "INSERT INTO attempt_answers (attempt_id, question_position, snapshot_id,"
                            + " selected_option_id, answered_at) VALUES ('"
                            + attempt
                            + "', 1, '"
                            + snapshot
                            + "', '"
                            + option
                            + "', now())",
                    "fk_attempt_answers_snapshot_option");
        }
    }

    @Test
    void answerKeyMustNameCorrectOption() throws SQLException {
        String attempt = UUID.randomUUID().toString();
        try (Connection c = connect()) {
            execute(c, attemptInsert(attempt, 1, "IN_PROGRESS"));
            rejects(
                    c,
                    "INSERT INTO attempt_question_snapshots (attempt_id, position, question_id, topic_id,"
                            + " question_type_code, practice_mode, prompt, explanation, schema_version,"
                            + " category, display_number, option_order, grading_policy_version,"
                            + " question_snapshot, answer_key_snapshot) VALUES ('"
                            + attempt
                            + "', 1, '"
                            + Q41
                            + "', '"
                            + TOPIC
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'p', 'e', 1, 'GRAMMAR', 1, 'FIXED',"
                            + " 'SINGLE_CHOICE_V1',"
                            + " '{\"schema_version\":1,\"category\":\"GRAMMAR\",\"part_number\":null,"
                            + "\"option_order\":\"FIXED\",\"legacy_backfill\":true}', '{}')",
                    "attempt_question_snapshots_c13");
        }
    }

    @Test
    void transcriptMaterialIsAlwaysAfterSubmit() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "INSERT INTO group_materials (id, group_id, position, document_key, material_type,"
                            + " usage_role, body) VALUES (gen_random_uuid(), '"
                            + GROUP1
                            + "', 9, 'tx-extra', 'TRANSCRIPT',"
                            + " 'STIMULUS', '{}')",
                    "group_materials_c8");
            execute(
                    c,
                    "INSERT INTO group_materials (id, group_id, position, document_key, material_type,"
                            + " usage_role, body) VALUES (gen_random_uuid(), '"
                            + GROUP1
                            + "', 9, 'tx-extra', 'TRANSCRIPT',"
                            + " 'TRANSCRIPT', '{}')");
            try (var st = c.createStatement();
                    ResultSet rs =
                            st.executeQuery(
                                    "SELECT visibility FROM group_materials WHERE document_key = 'tx-extra'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("AFTER_SUBMIT");
            }
        }
    }

    @Test
    void audioMaterialRequiresMedia() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "INSERT INTO group_materials (id, group_id, position, document_key, material_type,"
                            + " usage_role, body) VALUES (gen_random_uuid(), '"
                            + GROUP1
                            + "', 10, 'au-extra', 'AUDIO',"
                            + " 'STIMULUS', '{}')",
                    "group_materials_c7");
        }
    }

    @Test
    void fixedSetHasEmptyConfigAndDynamicHasConfig() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "UPDATE practice_sets SET selection_config = '{\"questionCount\":3}' WHERE id = '"
                            + SET1
                            + "'",
                    "practice_sets_c9");
            rejects(
                    c,
                    "UPDATE practice_sets SET selection_config = '{}' WHERE id = '" + SET3 + "'",
                    "practice_sets_c9");
        }
    }

    @Test
    void toeicSetMayHaveNullPartNumber() throws SQLException {
        try (Connection c = connect();
                var st = c.createStatement();
                ResultSet rs =
                        st.executeQuery(
                                "SELECT part_number FROM practice_sets WHERE id = '"
                                        + SET1
                                        + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject(1)).isNull();
        }
    }

    @Test
    void privateSnapshotMustBeNullWhenEmpty() throws SQLException {
        String attempt = UUID.randomUUID().toString();
        try (Connection c = connect()) {
            execute(c, attemptInsert(attempt, 1, "IN_PROGRESS"));
            rejects(
                    c,
                    "INSERT INTO attempt_group_snapshots (id, attempt_id, source_group_id, source_revision_id,"
                            + " ordinal, schema_version, category, part_number, expected_question_count, public_snapshot,"
                            + " private_snapshot) VALUES (gen_random_uuid(), '"
                            + attempt
                            + "', '"
                            + GROUP1
                            + "', '"
                            + GROUP1_REV
                            + "', 1, 1, 'TOEIC', 3, 3, '{\"schema_version\":1,\"part_number\":3}',"
                            + " '{\"schema_version\":1,\"materials\":[]}')",
                    "attempt_group_snapshots_c10");
        }
    }

    @Test
    void scoringVersion2SubmitRules() throws SQLException {
        try (Connection c = connect()) {
            rejects(c, submittedV2(UUID.randomUUID().toString(), "0", "'MANUAL'"), "attempts_c23");
            // IN_PROGRESS with score set and correct_count NULL must still fail c23.
            rejects(
                    c,
                    "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id,"
                            + " request_id, request_hash, status, total_count, scoring_version,"
                            + " score, correct_count) VALUES ('"
                            + UUID.randomUUID()
                            + "', '"
                            + USER
                            + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                            + TOPIC
                            + "', gen_random_uuid(), repeat('a', 64), 'IN_PROGRESS', 2, 2, 5,"
                            + " NULL)",
                    "attempts_c23");
            rejects(c, submittedV2(UUID.randomUUID().toString(), "1", "NULL"), "attempts_c26");
            execute(c, submittedV2(UUID.randomUUID().toString(), "1", "'MANUAL'"));
        }
    }

    @Test
    void timeLimitSubmitMustEndAtDeadline() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    timedSubmit(UUID.randomUUID().toString(), "2026-01-01 10:05:00+00"),
                    "attempts_c25");
            // scoring_version = 1 bypasses c26 so c25 alone must reject effective_finished_at NULL.
            rejects(
                    c,
                    "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id,"
                            + " request_id, request_hash, status, total_count, correct_count,"
                            + " score, submitted_at, started_at, time_limit_seconds, deadline_at,"
                            + " scoring_version, submit_reason, effective_finished_at) VALUES ('"
                            + UUID.randomUUID()
                            + "', '"
                            + USER
                            + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                            + TOPIC
                            + "', gen_random_uuid(), repeat('a', 64), 'SUBMITTED', 2, 1, 50,"
                            + " '2026-01-01 10:05:00+00', '2026-01-01 10:00:00+00', 600,"
                            + " '2026-01-01 10:10:00+00', 1, 'TIME_LIMIT', NULL)",
                    "attempts_c25");
            execute(c, timedSubmit(UUID.randomUUID().toString(), "2026-01-01 10:10:00+00"));
        }
    }

    @Test
    void examAttemptNeedsDeadline() throws SQLException {
        try (Connection c = connect()) {
            rejects(
                    c,
                    "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id,"
                            + " request_hash, status, total_count, attempt_mode) VALUES ('"
                            + UUID.randomUUID()
                            + "', '"
                            + USER
                            + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                            + TOPIC
                            + "', gen_random_uuid(), repeat('a', 64), 'IN_PROGRESS', 2, 'EXAM')",
                    "attempts_c19");
        }
    }

    @Test
    void noScoreEstimateColumns() throws SQLException {
        try (Connection c = connect();
                var st = c.createStatement();
                ResultSet rs =
                        st.executeQuery(
                                "SELECT count(*) FROM information_schema.columns"
                                        + " WHERE table_name = 'attempts' AND (column_name LIKE '%scaled_estimate%'"
                                        + " OR column_name LIKE '%conversion_table%')")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isZero();
        }
    }
}
