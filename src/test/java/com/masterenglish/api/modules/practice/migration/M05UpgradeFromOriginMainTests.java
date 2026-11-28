package com.masterenglish.api.modules.practice.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryView;
import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.QuestionResponse;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.StartResult;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Upgrades a database at exact {@code origin/main} (V17) with existing V13 grammar attempts,
 * study_sessions and notification_preferences to latest (V18..V23), validates Hibernate entities
 * and Dashboard mixed-scoring queries, and verifies fresh installation with {@code
 * outOfOrder(false)}.
 */
@Testcontainers
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class M05UpgradeFromOriginMainTests {

    private static final UUID V13_USER = UUID.fromString("e5200000-0000-4000-8000-000000000001");
    private static final UUID V13_TOPIC = UUID.fromString("e5200000-0050-4000-8000-000000000001");
    private static final UUID V13_SUBMITTED_ATTEMPT =
            UUID.fromString("e5200000-0040-4000-8000-000000000001");

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @DynamicPropertySource
    static void seedOriginMainV17Database(DynamicPropertyRegistry registry) throws Exception {
        postgres.start();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("24")
                .load()
                .migrate();
        try (Connection c =
                        DriverManager.getConnection(
                                postgres.getJdbcUrl(),
                                postgres.getUsername(),
                                postgres.getPassword());
                Statement st = c.createStatement()) {
            st.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(UTF_8));
            st.execute(
                    "INSERT INTO user_roles (user_id, role_id) VALUES ('"
                            + V13_USER
                            + "'::uuid, 1) ON CONFLICT DO NOTHING");
            st.execute(
                    "INSERT INTO study_sessions (id, user_id, source_type, attempt_id, timezone,"
                            + " local_day, credit_token, started_at, last_credited_at, closed_at,"
                            + " active_seconds)"
                            + " VALUES ('e5200000-0080-4000-8000-000000000001'::uuid,'"
                            + V13_USER
                            + "'::uuid,'PRACTICE','"
                            + V13_SUBMITTED_ATTEMPT
                            + "'::uuid,'Asia/Ho_Chi_Minh', CURRENT_DATE, gen_random_uuid(),"
                            + " NOW() - INTERVAL '10 minutes', NOW() - INTERVAL '5 minutes',"
                            + " NOW() - INTERVAL '5 minutes', 120.000)");
            st.execute(
                    "INSERT INTO notification_preferences (user_id, in_app_enabled,"
                            + " email_enabled, timezone, content_notifications_enabled)"
                            + " VALUES ('"
                            + V13_USER
                            + "'::uuid, TRUE, FALSE, 'Asia/Ho_Chi_Minh', TRUE)");
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flyway;
    @Autowired private AttemptService attemptService;
    @Autowired private ResultsEvents resultsEvents;

    @AfterEach
    void waitForEventPublications() {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " completion_date IS NULL AND status <>"
                                                        + " 'FAILED'",
                                                Integer.class)
                                        == 0);
    }

    @Test
    void upgradedV17PreservesConstraintsBackfillAndMixedDashboardStats() {
        List<String> versions =
                jdbc.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE success = TRUE"
                                + " AND installed_rank > 0 ORDER BY installed_rank",
                        String.class);
        assertThat(versions).contains("16", "17", "18", "19", "20", "21", "22", "23");

        // fk_study_sessions_user_id_attempt_id_attempts preserved and enforced
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM pg_constraint WHERE conname ="
                                        + " 'fk_study_sessions_user_id_attempt_id_attempts'",
                                Integer.class))
                .isEqualTo(1);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO study_sessions (id, user_id, source_type,"
                                                + " attempt_id, timezone, local_day, credit_token,"
                                                + " started_at, last_credited_at, active_seconds)"
                                                + " VALUES (?, ?, 'PRACTICE', ?, 'Asia/Ho_Chi_Minh',"
                                                + " CURRENT_DATE, gen_random_uuid(), NOW(), NOW(), 0)",
                                        UUID.randomUUID(),
                                        V13_USER,
                                        UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // V19 backfill idempotency: xmin stays unchanged when re-running Flyway migration
        String xminBefore =
                jdbc.queryForObject(
                        "SELECT xmin::text FROM attempt_question_snapshots"
                                + " WHERE attempt_id = ? AND position = 1",
                        String.class,
                        V13_SUBMITTED_ATTEMPT);
        var migrateResult = flyway.migrate();
        assertThat(migrateResult.migrationsExecuted).isZero();
        String xminAfter =
                jdbc.queryForObject(
                        "SELECT xmin::text FROM attempt_question_snapshots"
                                + " WHERE attempt_id = ? AND position = 1",
                        String.class,
                        V13_SUBMITTED_ATTEMPT);
        assertThat(xminAfter).isEqualTo(xminBefore);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_question_snapshots WHERE"
                                        + " question_snapshot->>'legacy_backfill' = 'true'",
                                Integer.class))
                .isEqualTo(6);

        // Mix V13 scoring_version=1 (33%) with new scoring_version=2 (1/2 correct = 50%)
        StartResult started =
                attemptService.start(
                        V13_USER,
                        UUID.randomUUID().toString(),
                        new StartAttemptRequest(
                                new SourceRequest("GRAMMAR_TOPIC", null, V13_TOPIC, null),
                                2,
                                "PRACTICE"));
        UUID v2AttemptId = started.attempt().id();
        QuestionResponse firstQ = started.attempt().questions().getFirst();
        UUID q1SourceId =
                jdbc.queryForObject(
                        "SELECT question_id FROM attempt_question_snapshots WHERE id = ?",
                        UUID.class,
                        firstQ.snapshotId());
        String correctBody =
                jdbc.queryForObject(
                        "SELECT body FROM question_options WHERE question_id = ? AND is_correct",
                        String.class,
                        q1SourceId);
        UUID correctSnapshotOptionId =
                firstQ.options().stream()
                        .filter(o -> correctBody.equals(o.body()))
                        .map(OptionResponse::optionId)
                        .findFirst()
                        .orElseThrow();
        attemptService.saveAnswer(
                V13_USER,
                v2AttemptId,
                firstQ.snapshotId(),
                UUID.randomUUID().toString(),
                new SaveAnswerRequest(correctSnapshotOptionId, 0));
        attemptService.submit(V13_USER, v2AttemptId);

        PracticeSummaryView summary =
                resultsEvents.getPracticeSummary(
                        V13_USER, Instant.now().minus(1, ChronoUnit.DAYS), "Asia/Ho_Chi_Minh");
        assertThat(summary.submittedAttemptCount()).isEqualTo(2);
        // Normalized average of V13 (33%) and V2 (50%): Math.round(41.5) == 42
        assertThat(summary.averageScorePercent()).isEqualTo(42);
        assertThat(summary.topicStatsSince()).hasSize(1);
        assertThat(summary.topicStatsSince().getFirst().attemptCount()).isEqualTo(2);
        assertThat(summary.topicStatsSince().getFirst().questionCount()).isEqualTo(5);
        assertThat(summary.topicStatsSince().getFirst().correctCount()).isEqualTo(2);
        assertThat(summary.activityLocalDays()).isNotEmpty();
    }

    @Test
    void freshInstallWithOutOfOrderFalseSucceeds() {
        try (PostgreSQLContainer fresh =
                new PostgreSQLContainer(DockerImageName.parse("postgres:17"))) {
            fresh.start();
            var result =
                    Flyway.configure()
                            .dataSource(
                                    fresh.getJdbcUrl(), fresh.getUsername(), fresh.getPassword())
                            .locations("classpath:db/migration")
                            .outOfOrder(false)
                            .load()
                            .migrate();
            assertThat(result.migrationsExecuted).isGreaterThanOrEqualTo(21);
        }
    }
}
