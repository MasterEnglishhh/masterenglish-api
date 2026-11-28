package com.masterenglish.api.modules.results.service.impl;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.QuestionResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.GradedRow;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.GradingOutcome;
import com.masterenglish.api.modules.results.service.LockedAttempt;
import com.masterenglish.api.modules.results.service.StartResult;
import com.masterenglish.api.modules.results.service.SubmitReason;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@RecordApplicationEvents
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingEngineIntegrationTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;
    @Autowired private AttemptRepository repository;
    @Autowired private AttemptGradingEngine engine;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private ApplicationEvents applicationEvents;

    private TransactionTemplate tx;
    private UUID userId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        tx = new TransactionTemplate(txManager);
        userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)"
                        + " VALUES (?, ?, ?, 'Engine', 'Test', 'ACTIVE', NOW())",
                userId,
                "engine-" + userId.toString().substring(0, 8) + "@example.com",
                "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", userId);
    }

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
    void updateReturningWorks() {
        StartResult started = startToeicS01();
        UUID attemptId = started.attempt().id();
        Instant now = Instant.now();

        List<GradedRow> rows = tx.execute(status -> repository.gradeAndReturn(attemptId, now));
        assertThat(rows).hasSize(24);
        assertThat(rows).allSatisfy(r -> assertThat(r.getUnanswered()).isTrue());
    }

    @Test
    void toeicSectionsFromSeed() {
        StartResult started = startToeicS01();
        UUID attemptId = started.attempt().id();
        List<QuestionResponse> questions = started.attempt().questions();

        for (int i = 0; i < 10; i++) {
            QuestionResponse q = questions.get(i);
            UUID correctId = findCorrectOptionId(attemptId, q.ordinal());
            selectAnswerInDb(attemptId, q.snapshotId(), correctId);
        }
        QuestionResponse q11 = questions.get(10);
        UUID q11Correct = findCorrectOptionId(attemptId, q11.ordinal());
        UUID q11Wrong =
                q11.options().stream()
                        .map(OptionResponse::optionId)
                        .filter(id -> !id.equals(q11Correct))
                        .findFirst()
                        .orElseThrow();
        selectAnswerInDb(attemptId, q11.snapshotId(), q11Wrong);

        Instant now = Instant.now();
        GradingOutcome outcome = gradeInTx(attemptId, SubmitReason.MANUAL, now);

        assertThat(outcome.totalCount()).isEqualTo(24);
        assertThat(outcome.correctCount()).isEqualTo(10);
        assertThat(outcome.listeningCorrect()).isEqualTo(10);
        assertThat(outcome.readingCorrect()).isZero();
        assertThat(outcome.answeredCount()).isEqualTo(11);
        assertThat(outcome.parts()).isNotEmpty();

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT status, correct_count, answered_count, score, listening_correct, reading_correct,"
                                + " submit_reason FROM attempts WHERE id = ?",
                        attemptId);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("correct_count")).isEqualTo(10);
        assertThat(row.get("answered_count")).isEqualTo(11);
        assertThat(row.get("score")).isEqualTo(10);
        assertThat(row.get("listening_correct")).isEqualTo(10);
        assertThat(row.get("reading_correct")).isEqualTo(0);
        assertThat(row.get("submit_reason")).isEqualTo("MANUAL");
    }

    @Test
    void grammarHasNullSections() {
        StartResult started =
                attempts.start(
                        userId,
                        UUID.randomUUID().toString(),
                        new StartAttemptRequest(
                                new SourceRequest("GRAMMAR_TOPIC", null, T01, null),
                                3,
                                "PRACTICE"));
        UUID attemptId = started.attempt().id();
        QuestionResponse q1 = started.attempt().questions().getFirst();
        selectAnswerInDb(attemptId, q1.snapshotId(), findCorrectOptionId(attemptId, q1.ordinal()));

        GradingOutcome outcome = gradeInTx(attemptId, SubmitReason.MANUAL, Instant.now());
        assertThat(outcome.totalCount()).isEqualTo(3);
        assertThat(outcome.correctCount()).isEqualTo(1);
        assertThat(outcome.answeredCount()).isEqualTo(1);
        assertThat(outcome.listeningCorrect()).isNull();
        assertThat(outcome.readingCorrect()).isNull();
        assertThat(outcome.parts()).isEmpty();
    }

    @Test
    void legacyScoringVersion1KeepsPercent() throws Exception {
        DataSource ds = flyway.getConfiguration().getDataSource();
        Flyway.configure().dataSource(ds).cleanDisabled(false).load().clean();
        Flyway.configure()
                .dataSource(ds)
                .locations("classpath:db/migration")
                .target("17")
                .load()
                .migrate();
        try (Connection c = ds.getConnection();
                var st = c.createStatement()) {
            st.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(UTF_8));
        }
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        try {
            UUID legacyAttemptId = UUID.fromString("e5200000-0040-4000-8000-000000000002");
            UUID q1Correct = findCorrectOptionId(legacyAttemptId, 1);
            UUID q2Correct = findCorrectOptionId(legacyAttemptId, 2);
            jdbc.update(
                    "UPDATE attempt_answers SET selected_option_id = ?, answered_at = NOW(), version = 1"
                            + " WHERE attempt_id = ? AND question_position = 1",
                    q1Correct,
                    legacyAttemptId);
            jdbc.update(
                    "UPDATE attempt_answers SET selected_option_id = ?, answered_at = NOW(), version = 1"
                            + " WHERE attempt_id = ? AND question_position = 2",
                    q2Correct,
                    legacyAttemptId);

            gradeInTx(legacyAttemptId, SubmitReason.MANUAL, Instant.now());

            Map<String, Object> row =
                    jdbc.queryForMap(
                            "SELECT scoring_version, correct_count, score FROM attempts WHERE id = ?",
                            legacyAttemptId);
            assertThat(((Number) row.get("scoring_version")).intValue()).isEqualTo(1);
            assertThat(row.get("correct_count")).isEqualTo(2);
            assertThat(row.get("score")).isEqualTo(67);
        } finally {
            LocalM05SeedRunner.seedFlyway(flyway).migrate();
        }
    }

    @Test
    void timeLimitUsesDeadline() {
        StartResult started = startToeicS01();
        UUID attemptId = started.attempt().id();
        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attemptId);

        Instant now = deadlineAt.plus(300, ChronoUnit.SECONDS);
        GradingOutcome outcome = gradeInTx(attemptId, SubmitReason.TIME_LIMIT, now);

        assertThat(outcome.reason()).isEqualTo(SubmitReason.TIME_LIMIT);
        assertThat(outcome.effectiveFinishedAt()).isEqualTo(deadlineAt);
        assertThat(outcome.durationSeconds()).isEqualTo(3600);

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT effective_finished_at, submit_reason, duration_seconds FROM attempts WHERE id = ?",
                        attemptId);
        assertThat(((Timestamp) row.get("effective_finished_at")).toInstant())
                .isEqualTo(deadlineAt);
        assertThat(row.get("submit_reason")).isEqualTo("TIME_LIMIT");
        assertThat(row.get("duration_seconds")).isEqualTo(3600);
        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).hasSize(1);
    }

    private StartResult startToeicS01() {
        return attempts.start(
                userId,
                UUID.randomUUID().toString(),
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", S01, null, null), null, "PRACTICE"));
    }

    private UUID findCorrectOptionId(UUID attemptId, int position) {
        String id =
                jdbc.queryForObject(
                        "SELECT answer_key_snapshot->>'correct_option_snapshot_id'"
                                + " FROM attempt_question_snapshots"
                                + " WHERE attempt_id = ? AND position = ?",
                        String.class,
                        attemptId,
                        position);
        return UUID.fromString(id);
    }

    private void selectAnswerInDb(UUID attemptId, UUID snapshotId, UUID optionId) {
        jdbc.update(
                "UPDATE attempt_answers SET selected_option_id = ?, answered_at = NOW(), version = 1"
                        + " WHERE attempt_id = ? AND snapshot_id = ?",
                optionId,
                attemptId,
                snapshotId);
    }

    private GradingOutcome gradeInTx(UUID attemptId, SubmitReason reason, Instant now) {
        return tx.execute(
                status -> {
                    Map<String, Object> row =
                            jdbc.queryForMap(
                                    "SELECT id, user_id, category, source_type, scoring_version, total_count,"
                                            + " started_at, deadline_at"
                                            + " FROM attempts WHERE id = ? FOR UPDATE",
                                    attemptId);
                    Timestamp deadlineTs = (Timestamp) row.get("deadline_at");
                    LockedAttempt locked =
                            new LockedAttempt(
                                    (UUID) row.get("id"),
                                    (UUID) row.get("user_id"),
                                    (String) row.get("category"),
                                    (String) row.get("source_type"),
                                    ((Number) row.get("scoring_version")).intValue(),
                                    ((Number) row.get("total_count")).intValue(),
                                    ((Timestamp) row.get("started_at")).toInstant(),
                                    deadlineTs != null ? deadlineTs.toInstant() : null);
                    return engine.grade(locked, reason, now);
                });
    }
}
