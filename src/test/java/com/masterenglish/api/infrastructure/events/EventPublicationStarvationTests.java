package com.masterenglish.api.infrastructure.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.events.repository.DeadLetterPublicationRepository;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.service.AttemptService;
import java.time.Duration;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Exhausted publications must not block the retry of newer ones. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EventPublicationStarvationTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;
    @Autowired private EventPublicationMaintenance maintenance;
    @Autowired private DeadLetterPublicationRepository deadLetters;
    @MockitoSpyBean private MistakeRecordRepository mistakes;

    @BeforeEach
    void cleanPublications() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        jdbc.update("DELETE FROM event_publication_dead_letter");
        jdbc.update("DELETE FROM event_publication");
    }

    @AfterEach
    void waitForListeners() {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                count(
                                                "SELECT count(*) FROM event_publication WHERE completion_date"
                                                        + " IS NULL AND status <> 'FAILED'")
                                        == 0);
    }

    @Test
    void tenExhaustedPublicationsDoNotStarveANewFailure() {
        UUID userId = insertUser();
        UUID attemptId = submitWithSimulatedFailure(userId);
        // Old enough for the one-minute minimum age, and behind ten older exhausted rows.
        jdbc.update(
                "UPDATE event_publication SET publication_date = now() - interval '5 minutes'"
                        + " WHERE serialized_event LIKE ?",
                "%" + attemptId + "%");
        for (int i = 0; i < 10; i++) {
            insertExhaustedCopy(UUID.randomUUID(), attemptId, 10);
        }

        maintenance.resubmitFailed();

        awaitStatus(attemptId, "COMPLETED");
        // The exhausted rows are kept for investigation, outside the retry window.
        assertThat(count("SELECT count(*) FROM event_publication_dead_letter")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM event_publication WHERE completion_attempts >= 10"))
                .isZero();
    }

    @Test
    void reExhaustedDeadLetterIdDoesNotBlockResubmission() {
        UUID userId = insertUser();
        UUID attemptId = submitWithSimulatedFailure(userId);
        jdbc.update(
                "UPDATE event_publication SET publication_date = now() - interval '5 minutes'"
                        + " WHERE serialized_event LIKE ?",
                "%" + attemptId + "%");
        UUID replayedId = UUID.randomUUID();
        insertExhaustedCopy(replayedId, attemptId, 10);
        jdbc.update(
                "INSERT INTO event_publication_dead_letter"
                        + " (id, publication_date, listener_id, serialized_event, event_type,"
                        + " completion_date, last_resubmission_date, completion_attempts, status, moved_at)"
                        + " SELECT id, publication_date, listener_id, serialized_event, event_type,"
                        + " completion_date, last_resubmission_date, 9, status,"
                        + " now() - interval '1 hour'"
                        + " FROM event_publication WHERE id = ?",
                replayedId);

        maintenance.resubmitFailed();

        awaitStatus(attemptId, "COMPLETED");
        assertThat(
                        count(
                                "SELECT completion_attempts FROM event_publication_dead_letter WHERE id = ?",
                                replayedId))
                .isEqualTo(10);
        assertThat(count("SELECT count(*) FROM event_publication WHERE completion_attempts >= 10"))
                .isZero();
    }

    @Test
    void purgeDeletesDeadLettersOlderThanNinetyDaysAndRequeueRetries() {
        UUID userId = insertUser();
        UUID attemptId = submitWithSimulatedFailure(userId);
        jdbc.update(
                "UPDATE event_publication SET publication_date = now() - interval '5 minutes',"
                        + " completion_attempts = 10 WHERE serialized_event LIKE ?",
                "%" + attemptId + "%");
        UUID deadLetterId =
                jdbc.queryForObject(
                        "SELECT id FROM event_publication WHERE serialized_event LIKE ?",
                        UUID.class,
                        "%" + attemptId + "%");

        maintenance.resubmitFailed();
        assertThat(
                        count(
                                "SELECT count(*) FROM event_publication_dead_letter WHERE id = ?",
                                deadLetterId))
                .isEqualTo(1);

        UUID oldDeadLetterId = UUID.randomUUID();
        UUID recentDeadLetterId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO event_publication_dead_letter (id, publication_date, listener_id,"
                        + " serialized_event, event_type, completion_attempts, status, moved_at)"
                        + " SELECT ?, publication_date, listener_id, serialized_event, event_type,"
                        + " 10, 'FAILED', now() - interval '91 days'"
                        + " FROM event_publication_dead_letter WHERE id = ?",
                oldDeadLetterId,
                deadLetterId);
        jdbc.update(
                "INSERT INTO event_publication_dead_letter (id, publication_date, listener_id,"
                        + " serialized_event, event_type, completion_attempts, status, moved_at)"
                        + " SELECT ?, publication_date, listener_id, serialized_event, event_type,"
                        + " 10, 'FAILED', now() - interval '89 days'"
                        + " FROM event_publication_dead_letter WHERE id = ?",
                recentDeadLetterId,
                deadLetterId);

        maintenance.purgeCompleted();

        assertThat(
                        count(
                                "SELECT count(*) FROM event_publication_dead_letter WHERE id = ?",
                                oldDeadLetterId))
                .isZero();
        assertThat(
                        count(
                                "SELECT count(*) FROM event_publication_dead_letter WHERE id = ?",
                                recentDeadLetterId))
                .isEqualTo(1);

        int requeued = deadLetters.requeueById(deadLetterId);
        assertThat(requeued).isEqualTo(1);
        assertThat(
                        count(
                                "SELECT count(*) FROM event_publication_dead_letter WHERE id = ?",
                                deadLetterId))
                .isZero();

        maintenance.resubmitFailed();
        awaitStatus(attemptId, "COMPLETED");
    }

    private UUID submitWithSimulatedFailure(UUID userId) {
        UUID attemptId =
                attempts.start(
                                userId,
                                UUID.randomUUID().toString(),
                                new StartAttemptRequest(
                                        new SourceRequest("PRACTICE_SET", S01, null, null),
                                        null,
                                        "PRACTICE"))
                        .attempt()
                        .id();
        doThrow(new DataAccessResourceFailureException("simulated outage"))
                .when(mistakes)
                .recordSubmittedAttempt(any(), any(), any(), any(), any());
        attempts.submit(userId, attemptId);
        awaitStatus(attemptId, "FAILED");
        reset(mistakes);
        return attemptId;
    }

    private void insertExhaustedCopy(UUID rowId, UUID sourceAttemptId, int attemptsCount) {
        jdbc.update(
                "INSERT INTO event_publication (id, publication_date, listener_id,"
                        + " serialized_event, event_type, completion_attempts, status)"
                        + " SELECT ?, now() - interval '1 day', listener_id,"
                        + " replace(serialized_event, ?, ?), event_type, ?, 'FAILED'"
                        + " FROM event_publication WHERE serialized_event LIKE ?"
                        + " AND completion_attempts < 10",
                rowId,
                sourceAttemptId.toString(),
                UUID.randomUUID().toString(),
                attemptsCount,
                "%" + sourceAttemptId + "%");
    }

    private void awaitStatus(UUID attemptId, String status) {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                count(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " serialized_event LIKE ? AND status = ?",
                                                "%" + attemptId + "%",
                                                status)
                                        == 1);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status,"
                        + " email_verified_at) VALUES (?, ?, 'x', 'Dead', 'Letter', 'ACTIVE', NOW())",
                id,
                "dead-letter-" + id + "@example.com");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", id);
        return id;
    }
}
