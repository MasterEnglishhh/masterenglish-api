package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.learning.service.impl.MistakeRecordListener;
import com.masterenglish.api.support.ConcurrentRequests;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Verifies ADR-12 and S3: parallel submit grades once, idempotent listener replay, submit-vs-PUT
 * race.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SubmitConcurrencyAndListenerTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private ApplicationContext appContext;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private MistakeRecordListener listener;
    @MockitoSpyBean private MistakeRecordRepository mistakes;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private UserPrincipal learner;
    private UUID learnerId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        User u = new User("subrace-" + UUID.randomUUID() + "@example.com", "x", "Sub", "Race");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        learnerId = u.getId();
        learner = UserPrincipal.create(u);
    }

    @AfterEach
    void waitForListeners() {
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
    void parallelSubmitsListenerAndReplayIdempotencyHold() throws Exception {
        JsonNode attempt =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        JsonNode questions = attempt.path("questions");
        assertThat(questions).hasSize(24);

        // Answer 20/24: 6 wrong, 14 right, 4 blank => 10 wrong/unanswered mistakes
        for (int i = 0; i < 20; i++) {
            JsonNode q = questions.get(i);
            UUID snapId = UUID.fromString(q.path("snapshotId").asText());
            UUID correctId =
                    UUID.fromString(
                            jdbc.queryForObject(
                                    "SELECT answer_key_snapshot->>'correct_option_snapshot_id'"
                                            + " FROM attempt_question_snapshots WHERE id = ?",
                                    String.class,
                                    snapId));
            UUID choice = i < 6 ? firstWrong(q.path("options"), correctId) : correctId;
            assertThat(
                            api.put(learner, attemptId, snapId, choice, 0, UUID.randomUUID())
                                    .getResponse()
                                    .getStatus())
                    .isEqualTo(200);
        }

        List<MvcResult> submits =
                ConcurrentRequests.runAtOnce(5, () -> api.submit(learner, attemptId));
        assertThat(submits).allSatisfy(r -> assertThat(r.getResponse().getStatus()).isEqualTo(200));
        JsonNode firstResult =
                mapper.readTree(submits.get(0).getResponse().getContentAsString()).path("result");
        for (MvcResult r : submits) {
            assertThat(mapper.readTree(r.getResponse().getContentAsString()).path("result"))
                    .isEqualTo(firstResult);
        }
        assertThat(firstResult.path("correctCount").asInt()).isEqualTo(14);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM attempts WHERE id = ?",
                                String.class,
                                attemptId))
                .isEqualTo("SUBMITTED");

        List<Map<String, Object>> pubs =
                jdbc.queryForList(
                        "SELECT listener_id, serialized_event FROM event_publication WHERE"
                                + " event_type LIKE '%ResultsEvents$AttemptSubmitted' AND"
                                + " serialized_event LIKE ?",
                        "%" + attemptId + "%");
        assertThat(pubs).hasSize(1);
        assertThat(pubs.get(0).get("listener_id")).isEqualTo("learning.mistake-records");

        // listenerCompletesAndRecordsMistakes
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT status FROM event_publication WHERE"
                                                        + " serialized_event LIKE ?",
                                                String.class,
                                                "%" + attemptId + "%")
                                        .equals("COMPLETED"));
        List<Integer> wrongCounts =
                jdbc.queryForList(
                        "SELECT wrong_count FROM mistake_records WHERE user_id = ? AND status = 'OPEN'",
                        Integer.class,
                        learnerId);
        assertThat(wrongCounts).hasSize(10).containsOnly(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(1);

        // replayingListenerTwiceDoesNotDoubleCount
        List<Integer> spyReturnCounts = Collections.synchronizedList(new ArrayList<>());
        doAnswer(
                        inv -> {
                            int rows =
                                    (int)
                                            mockingDetails(inv.getMock())
                                                    .getMockCreationSettings()
                                                    .getDefaultAnswer()
                                                    .answer(inv);
                            spyReturnCounts.add(rows);
                            return rows;
                        })
                .when(mistakes)
                .recordSubmittedAttempt(any(), any(), any(), any(), any());

        AttemptSubmitted deserialized =
                deserialize((String) pubs.get(0).get("serialized_event"), AttemptSubmitted.class);
        listener.on(deserialized);
        listener.on(deserialized);

        await().atMost(Duration.ofSeconds(10)).until(() -> spyReturnCounts.size() >= 2);
        assertThat(spyReturnCounts).containsExactly(0, 0);
        assertThat(
                        jdbc.queryForList(
                                "SELECT wrong_count FROM mistake_records WHERE user_id = ?",
                                Integer.class,
                                learnerId))
                .hasSize(10)
                .containsOnly(1);
    }

    @Test
    void submitRacingAutosaveNeverProduces5xxAndMatchesStoredCount() throws Exception {
        JsonNode attempt =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        JsonNode questions = attempt.path("questions");

        AtomicInteger idx = new AtomicInteger(0);
        List<Callable<MvcResult>> tasks = new ArrayList<>();
        tasks.add(() -> api.submit(learner, attemptId));
        for (int i = 0; i < 4; i++) {
            final int qPos = idx.getAndIncrement();
            JsonNode q = questions.get(qPos);
            UUID snapId = UUID.fromString(q.path("snapshotId").asText());
            UUID optId = UUID.fromString(q.path("options").get(0).path("optionId").asText());
            tasks.add(() -> api.put(learner, attemptId, snapId, optId, 0, UUID.randomUUID()));
        }

        List<MvcResult> outcomes = new ArrayList<>();
        // Run all 5 calls concurrently via ConcurrentRequests wrapper using thread-safe counter
        AtomicInteger party = new AtomicInteger(0);
        outcomes = ConcurrentRequests.runAtOnce(5, () -> tasks.get(party.getAndIncrement()).call());

        for (MvcResult res : outcomes) {
            int st = res.getResponse().getStatus();
            assertThat(st).isLessThan(500);
            if (st == 409) {
                JsonNode err = mapper.readTree(res.getResponse().getContentAsString());
                assertThat(err.path("code").asText()).isEqualTo("ATTEMPT_NOT_OPEN");
                assertThat(err.path("attemptStatus").asText()).isEqualTo("SUBMITTED");
            } else {
                assertThat(st).isEqualTo(200);
            }
        }

        Integer answeredCount =
                jdbc.queryForObject(
                        "SELECT answered_count FROM attempts WHERE id = ?",
                        Integer.class,
                        attemptId);
        Integer actualSelected =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempt_answers WHERE attempt_id = ? AND"
                                + " selected_option_id IS NOT NULL",
                        Integer.class,
                        attemptId);
        assertThat(answeredCount).isEqualTo(actualSelected);
    }

    private static UUID firstWrong(JsonNode options, UUID correctId) {
        for (JsonNode o : options) {
            UUID id = UUID.fromString(o.path("optionId").asText());
            if (!id.equals(correctId)) {
                return id;
            }
        }
        throw new IllegalStateException("No wrong option found");
    }

    private <T> T deserialize(String json, Class<T> type) throws Exception {
        Class<?> serializerType =
                Class.forName("org.springframework.modulith.events.core.EventSerializer");
        Object bean = appContext.getBean(serializerType);
        Object res =
                serializerType
                        .getMethod("deserialize", Object.class, Class.class)
                        .invoke(bean, json, type);
        return type.cast(res);
    }
}
