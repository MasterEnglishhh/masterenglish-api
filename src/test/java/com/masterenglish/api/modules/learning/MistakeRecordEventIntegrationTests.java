package com.masterenglish.api.modules.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.common.events.ResultsEvents.QuestionOutcome;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.learning.service.impl.MistakeRecordListener;
import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.support.ConcurrentRequests;
import java.lang.reflect.InvocationTargetException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** T5 §11.2–§11.3. Not transactional: the listener only runs after a real commit. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "logging.level.com.masterenglish.api.modules.learning=DEBUG")
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MistakeRecordEventIntegrationTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;
    @Autowired private MistakeRecordListener listener;
    @Autowired private FailedEventPublications failedPublications;
    @Autowired private ApplicationContext context;
    @Autowired private PlatformTransactionManager transactionManager;

    @Autowired
    private com.masterenglish.api.modules.learning.service.impl.MistakeProjectionService projection;

    @MockitoSpyBean private MistakeRecordRepository mistakes;

    private UUID userId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        userId = insertUser();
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
    void correctAttemptsFromAnySourceResolveAnExistingMistake() {
        ActiveAttemptResponse wrong = startS01();
        attempts.submit(userId, wrong.id());
        awaitStatus(wrong.id(), "COMPLETED");
        for (int correct = 1; correct <= 2; correct++) {
            ActiveAttemptResponse retry = startS01();
            answerAllExceptWrong(retry, 0, -1);
            attempts.submit(userId, retry.id());
            awaitStatus(retry.id(), "COMPLETED");
            assertThat(
                            jdbc.queryForList(
                                    "SELECT status FROM mistake_records WHERE user_id = ?",
                                    String.class,
                                    userId))
                    .isNotEmpty()
                    .containsOnly(correct == 1 ? "IMPROVING" : "RESOLVED");
        }
    }

    @Test
    void submitCreatesOpenMistakes() {
        ActiveAttemptResponse attempt = startS01();
        // Questions 0 and 1 wrong, question 2 blank, everything else correct.
        answerAllExceptWrong(attempt, 2, 2);
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT status, wrong_count, source_attempt_id, last_processed_attempt_id"
                                + " FROM mistake_records WHERE user_id = ?",
                        userId);
        assertThat(rows)
                .hasSize(3)
                .allSatisfy(
                        row -> {
                            assertThat(row.get("status")).isEqualTo("OPEN");
                            assertThat(row.get("wrong_count")).isEqualTo(1);
                            assertThat(row.get("source_attempt_id")).isEqualTo(attempt.id());
                            assertThat(row.get("last_processed_attempt_id"))
                                    .isEqualTo(attempt.id());
                        });
        assertThat(guards(attempt.id())).isEqualTo(1);
        assertThat(publication(attempt.id()).get("listener_id"))
                .isEqualTo("learning.mistake-records");
    }

    @Test
    void redeliveryIsNoOp() {
        ActiveAttemptResponse attempt = startS01();
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");
        UUID[] wrong = questionIds(attempt.id());

        assertThat(record(attempt.id(), Instant.now(), wrong)).isZero();
        assertThat(record(attempt.id(), Instant.now(), wrong)).isZero();

        assertWrongCounts(1, wrong.length);
    }

    @Test
    void redeliveryThroughListenerIsNoOp() {
        ActiveAttemptResponse attempt = startS01();
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");
        AttemptSubmitted event = storedEvent(attempt.id());

        listener.on(event);
        listener.on(event);

        verify(mistakes, timeout(10_000).times(3)).claim(any(), any(), any());
        await().during(Duration.ofMillis(500))
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertWrongCounts(1, event.outcomes().size()));
    }

    @Test
    void concurrentRedeliveryIsNoOp() throws Exception {
        ActiveAttemptResponse attempt = startS01();
        UUID[] wrong = questionIds(attempt.id());
        Instant finishedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

        List<Integer> applied =
                ConcurrentRequests.runAtOnce(2, () -> record(attempt.id(), finishedAt, wrong));

        assertThat(applied).containsExactlyInAnyOrder(0, wrong.length);
        assertThat(guards(attempt.id())).isEqualTo(1);
        assertWrongCounts(1, wrong.length);
    }

    @Test
    void secondAttemptIncrementsAndMovesSource() {
        ActiveAttemptResponse first = startS01();
        attempts.submit(userId, first.id());
        awaitStatus(first.id(), "COMPLETED");
        ActiveAttemptResponse second = startS01();
        attempts.submit(userId, second.id());
        awaitStatus(second.id(), "COMPLETED");

        assertWrongCounts(2, first.questions().size());
        assertThat(
                        count(
                                "SELECT count(*) FROM mistake_records WHERE user_id = ?"
                                        + " AND source_attempt_id = ?",
                                userId,
                                second.id()))
                .isEqualTo(second.questions().size());
    }

    @Test
    void outOfOrderDeliveryKeepsLatestSource() {
        UUID older = startS01().id();
        UUID newer = startS01().id();
        UUID[] wrong = {questionIds(older)[0]};
        Instant olderAt = Instant.parse("2026-11-26T01:00:00Z");
        Instant newerAt = olderAt.plusSeconds(60);

        record(newer, newerAt, wrong);
        record(older, olderAt, wrong);

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT wrong_count, source_attempt_id, last_wrong_at,"
                                + " last_processed_attempt_id FROM mistake_records WHERE user_id = ?",
                        userId);
        assertThat(row.get("wrong_count")).isEqualTo(2);
        assertThat(row.get("source_attempt_id")).isEqualTo(newer);
        assertThat(((Timestamp) row.get("last_wrong_at")).toInstant()).isEqualTo(newerAt);
        assertThat(row.get("last_processed_attempt_id")).isEqualTo(older);
    }

    @Test
    void allCorrectWritesGuardOnly() {
        ActiveAttemptResponse attempt = startS01();
        answerAllExceptWrong(attempt, 0, -1);
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        assertThat(guards(attempt.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM mistake_records WHERE user_id = ?", userId))
                .isZero();
    }

    @Test
    void emptyWrongListStillWritesGuard() {
        UUID attemptId = startS01().id();

        assertThat(record(attemptId, Instant.now(), new UUID[0])).isZero();

        assertThat(guards(attemptId)).isEqualTo(1);
    }

    @Test
    void listenerFailureDoesNotRollbackSubmit() {
        ActiveAttemptResponse attempt = startS01();
        doThrow(new DataAccessResourceFailureException("simulated outage"))
                .when(mistakes)
                .claim(any(), any(), any());

        assertThat(attempts.submit(userId, attempt.id()).status()).isEqualTo("SUBMITTED");
        awaitStatus(attempt.id(), "FAILED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM attempts WHERE id = ?",
                                String.class,
                                attempt.id()))
                .isEqualTo("SUBMITTED");
        assertThat(guards(attempt.id())).isZero();

        reset(mistakes);
        failedPublications.resubmit(ResubmissionOptions.defaults());

        awaitStatus(attempt.id(), "COMPLETED");
        assertWrongCounts(1, attempt.questions().size());
    }

    @Test
    void runsOnModuleEventThread() {
        AtomicReference<String> thread = new AtomicReference<>();
        doAnswer(
                        invocation -> {
                            thread.set(Thread.currentThread().getName());
                            return delegate(invocation);
                        })
                .when(mistakes)
                .claim(any(), any(), any());
        ActiveAttemptResponse attempt = startS01();

        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        assertThat(thread.get()).startsWith("module-event-");
    }

    @Test
    void eventSerializationRoundTrip() {
        List<QuestionOutcome> outcomes =
                IntStream.range(0, 200)
                        .mapToObj(
                                i ->
                                        new QuestionOutcome(
                                                UUID.randomUUID(), 5, i % 2 == 0, i % 4 == 1))
                        .toList();
        AttemptSubmitted event =
                new AttemptSubmitted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        "PRACTICE_SET",
                        "MANUAL",
                        Instant.parse("2026-11-26T03:15:42.120Z"),
                        Instant.parse("2026-11-26T03:15:42.120Z"),
                        outcomes);

        String json = serialize(event);
        assertThat(deserialize(json, AttemptSubmitted.class)).isEqualTo(event);

        // Differs from T5 §5.3: Jackson 3 also rejects old JSON that lacks a primitive, so adding a
        // boolean or int field would strand every publication that is still incomplete.
        String withoutUnanswered = json.replaceAll(",\s*\"unanswered\":(true|false)", "");
        assertThat(withoutUnanswered).doesNotContain("unanswered");
        assertThatThrownBy(() -> deserialize(withoutUnanswered, AttemptSubmitted.class))
                .hasStackTraceContaining("FAIL_ON_NULL_FOR_PRIMITIVES");
        String withUnknownField = "{\"unknownField\":1," + json.substring(1);
        assertThatThrownBy(() -> deserialize(withUnknownField, AttemptSubmitted.class))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void timeLimitUsesDeadline() {
        ActiveAttemptResponse attempt = startS01();
        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plusSeconds(3600);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600"
                        + " WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attempt.id());

        attempts.get(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        List<Timestamp> lastWrongAt =
                jdbc.queryForList(
                        "SELECT DISTINCT last_wrong_at FROM mistake_records WHERE user_id = ?",
                        Timestamp.class,
                        userId);
        assertThat(lastWrongAt).containsExactly(Timestamp.from(deadlineAt));
    }

    @Test
    void serializedEventHasNoContent() {
        ActiveAttemptResponse attempt = startS01();
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        String json = (String) publication(attempt.id()).get("serialized_event");

        assertThat(json).doesNotContain("prompt", "transcript", "explanation", "body");
        attempt.questions().stream()
                .map(ActiveAttemptResponse.QuestionResponse::prompt)
                .filter(prompt -> prompt != null && !prompt.isBlank())
                .forEach(prompt -> assertThat(json).doesNotContain(prompt));
    }

    @Test
    void logsHaveNoUserId(CapturedOutput output) {
        ActiveAttemptResponse attempt = startS01();
        attempts.submit(userId, attempt.id());
        awaitStatus(attempt.id(), "COMPLETED");

        List<String> listenerLines =
                output.getAll().lines().filter(line -> line.contains("mistake records")).toList();
        assertThat(listenerLines).isNotEmpty().noneMatch(line -> line.contains(userId.toString()));
    }

    private ActiveAttemptResponse startS01() {
        return attempts.start(
                        userId,
                        UUID.randomUUID().toString(),
                        new StartAttemptRequest(
                                new SourceRequest("PRACTICE_SET", S01, null, null),
                                null,
                                "PRACTICE"))
                .attempt();
    }

    /**
     * Answers every question correctly, except the first {@code wrongCount} (answered wrongly) and
     * the one at {@code blankIndex} (left empty).
     */
    private void answerAllExceptWrong(
            ActiveAttemptResponse attempt, int wrongCount, int blankIndex) {
        List<ActiveAttemptResponse.QuestionResponse> questions =
                new ArrayList<>(attempt.questions());
        for (int i = 0; i < questions.size(); i++) {
            if (i == blankIndex) {
                continue;
            }
            ActiveAttemptResponse.QuestionResponse question = questions.get(i);
            UUID correct =
                    UUID.fromString(
                            jdbc.queryForObject(
                                    "SELECT answer_key_snapshot->>'correct_option_snapshot_id'"
                                            + " FROM attempt_question_snapshots"
                                            + " WHERE attempt_id = ? AND position = ?",
                                    String.class,
                                    attempt.id(),
                                    question.ordinal()));
            UUID selected =
                    i < wrongCount
                            ? question.options().stream()
                                    .map(ActiveAttemptResponse.OptionResponse::optionId)
                                    .filter(id -> !id.equals(correct))
                                    .findFirst()
                                    .orElseThrow()
                            : correct;
            attempts.saveAnswer(
                    userId,
                    attempt.id(),
                    question.snapshotId(),
                    UUID.randomUUID().toString(),
                    new SaveAnswerRequest(selected, 0));
        }
    }

    private int record(UUID attemptId, Instant finishedAt, UUID[] wrong) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> {
                            if ("IN_PROGRESS"
                                    .equals(
                                            jdbc.queryForObject(
                                                    "SELECT status FROM attempts WHERE id=?",
                                                    String.class,
                                                    attemptId))) {
                                jdbc.update(
                                        """
                    UPDATE attempt_answers aa SET selected_option_id = CASE WHEN s.question_id=ANY(CAST(? AS uuid[]))
                      THEN (SELECT o.id FROM attempt_snapshot_options o WHERE o.snapshot_id=s.id
                            AND o.id<>(s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid ORDER BY o.id LIMIT 1)
                      ELSE (s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid END,
                      is_correct=NOT(s.question_id=ANY(CAST(? AS uuid[]))),answered_at=now()
                    FROM attempt_question_snapshots s WHERE s.attempt_id=aa.attempt_id
                      AND s.position=aa.question_position AND aa.attempt_id=?
                    """,
                                        wrong,
                                        wrong,
                                        attemptId);
                                jdbc.update(
                                        """
                    UPDATE attempts SET status='SUBMITTED',started_at=LEAST(started_at,?::timestamptz-interval '1 minute'),
                      submitted_at=now(),effective_finished_at=?,submit_reason='MANUAL',duration_seconds=60,
                      answered_count=total_count,correct_count=(SELECT count(*) FROM attempt_answers WHERE attempt_id=? AND is_correct),
                      score=(SELECT count(*) FROM attempt_answers WHERE attempt_id=? AND is_correct),
                      listening_correct=(SELECT count(*) FROM attempt_answers aa JOIN attempt_question_snapshots s
                        ON s.attempt_id=aa.attempt_id AND s.position=aa.question_position WHERE aa.attempt_id=? AND aa.is_correct AND s.part_number BETWEEN 1 AND 4),
                      reading_correct=(SELECT count(*) FROM attempt_answers aa JOIN attempt_question_snapshots s
                        ON s.attempt_id=aa.attempt_id AND s.position=aa.question_position WHERE aa.attempt_id=? AND aa.is_correct AND s.part_number BETWEEN 5 AND 7) WHERE id=?
                    """,
                                        Timestamp.from(finishedAt),
                                        Timestamp.from(finishedAt),
                                        attemptId,
                                        attemptId,
                                        attemptId,
                                        attemptId,
                                        attemptId);
                            }
                        });
        return projection.apply(
                new AttemptSubmitted(
                        UUID.randomUUID(),
                        attemptId,
                        userId,
                        "TOEIC",
                        "PRACTICE_SET",
                        "MANUAL",
                        finishedAt,
                        finishedAt,
                        java.util.Arrays.stream(questionIds(attemptId))
                                .map(
                                        q ->
                                                new QuestionOutcome(
                                                        q,
                                                        5,
                                                        !java.util.Arrays.asList(wrong).contains(q),
                                                        false))
                                .toList()));
    }

    private static Object delegate(InvocationOnMock invocation) throws Throwable {
        Object spy = invocation.getMock();
        return mockingDetails(spy).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    private UUID[] questionIds(UUID attemptId) {
        return jdbc.queryForList(
                        "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id = ?",
                        UUID.class,
                        attemptId)
                .toArray(UUID[]::new);
    }

    private void assertWrongCounts(int expectedCount, int expectedRows) {
        assertThat(
                        jdbc.queryForList(
                                "SELECT wrong_count FROM mistake_records WHERE user_id = ?",
                                Integer.class,
                                userId))
                .hasSize(expectedRows)
                .containsOnly(expectedCount);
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

    private Map<String, Object> publication(UUID attemptId) {
        return jdbc.queryForMap(
                "SELECT listener_id, serialized_event FROM event_publication"
                        + " WHERE serialized_event LIKE ?",
                "%" + attemptId + "%");
    }

    private AttemptSubmitted storedEvent(UUID attemptId) {
        return deserialize(
                (String) publication(attemptId).get("serialized_event"), AttemptSubmitted.class);
    }

    private int guards(UUID attemptId) {
        return count(
                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id = ?", attemptId);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** The EventSerializer bean; its type is only on the runtime classpath, hence reflection. */
    private Object eventSerializer(String method, Class<?>[] types, Object... args) {
        try {
            Class<?> type =
                    Class.forName("org.springframework.modulith.events.core.EventSerializer");
            return type.getMethod(method, types).invoke(context.getBean(type), args);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private String serialize(Object event) {
        return eventSerializer("serialize", new Class<?>[] {Object.class}, event).toString();
    }

    private <T> T deserialize(String json, Class<T> type) {
        return type.cast(
                eventSerializer(
                        "deserialize", new Class<?>[] {Object.class, Class.class}, json, type));
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status,"
                        + " email_verified_at) VALUES (?, ?, 'x', 'Mistake', 'Test', 'ACTIVE', NOW())",
                id,
                "mistake-" + id + "@example.com");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", id);
        return id;
    }
}
