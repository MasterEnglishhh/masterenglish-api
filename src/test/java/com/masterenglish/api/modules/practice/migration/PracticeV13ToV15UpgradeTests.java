package com.masterenglish.api.modules.practice.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.modules.practice.service.PracticeService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Upgrades a V13 database that holds GRAMMAR attempts to V15 (brief T1 §11.2). Runs once per class:
 * fixture at V13, then migrate to the latest version before Spring starts. V15 is re-run with
 * Statement.execute because ScriptUtils does not understand dollar-quoted DO blocks.
 */
@SpringBootTest
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PracticeV13ToV15UpgradeTests {
    static final String USER = "e5200000-0000-4000-8000-000000000001";
    static final String A1 = "e5200000-0040-4000-8000-000000000001";
    static final String A2 = "e5200000-0040-4000-8000-000000000002";
    static final String TOPIC = "e5200000-0050-4000-8000-000000000001";

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    private static volatile boolean upgraded;

    @Autowired private PracticeService practiceService;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void upgradeAndConfigureDatasource(DynamicPropertyRegistry registry) {
        if (!postgres.isRunning()) {
            postgres.start();
        }
        if (!upgraded) {
            upgradeFixture();
            upgraded = true;
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    static void upgradeFixture() {
        try {
            Flyway.configure()
                    .dataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration")
                    .target("13")
                    .load()
                    .migrate();
            try (Connection c = connect()) {
                execute(c, resource("db/m05-upgrade/v13_grammar_fixture.sql"));
            }
            Flyway.configure()
                    .dataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to prepare V13->V15 upgrade fixture", e);
        }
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
    @Transactional
    void v13CodeStillWorksAfterUpgrade() {
        UUID userId = UUID.fromString(USER);
        UUID a2Id = UUID.fromString(A2);
        // Change existing answer on q1 to correct, answer q2 correctly, and submit backfilled A2.
        practiceService.saveAnswer(
                userId, a2Id, 1, UUID.fromString("e5200000-0061-4000-8000-000000000102"));
        practiceService.saveAnswer(
                userId, a2Id, 2, UUID.fromString("e5200000-0061-4000-8000-000000000203"));
        var submittedOld = practiceService.submit(userId, a2Id);
        assertThat(submittedOld.status()).isEqualTo("SUBMITTED");
        assertThat(submittedOld.correctCount()).isEqualTo(2);
        assertThat(submittedOld.score()).isEqualTo(67);

        // Start a brand-new attempt with V13 PracticeService, answer q1, and submit.
        var started =
                practiceService.startTopicAttempt(
                        userId, UUID.fromString(TOPIC), UUID.randomUUID(), 2);
        UUID newAttemptId = started.attempt().id();
        UUID firstOptionId = started.attempt().questions().getFirst().options().getFirst().id();
        practiceService.saveAnswer(userId, newAttemptId, 1, firstOptionId);
        var submittedNew = practiceService.submit(userId, newAttemptId);
        assertThat(submittedNew.status()).isEqualTo("SUBMITTED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_question_snapshots"
                                        + " WHERE attempt_id = ? AND schema_version IS NULL",
                                Long.class,
                                newAttemptId))
                .isEqualTo(2L);
    }
}
