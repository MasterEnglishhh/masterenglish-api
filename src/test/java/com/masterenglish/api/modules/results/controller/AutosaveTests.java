package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.results.repository.SnapshotWriterTests.SqlRecorder;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties =
                "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                        + "com.masterenglish.api.modules.results.repository.SnapshotWriterTests$SqlRecorder")
@RecordApplicationEvents
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AutosaveTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private ApplicationEvents applicationEvents;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;
    private UserPrincipal otherLearner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        learner = createUser(learnerRole, "auto");
        otherLearner = createUser(learnerRole, "other-auto");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        SqlRecorder.clear();
    }

    @AfterEach
    void tearDown() {
        SqlRecorder.disable();
    }

    @Test
    void firstSelectFromZero() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(saveBody(opt1, 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotId").value(snapshotId.toString()))
                .andExpect(jsonPath("$.selectedOptionId").value(opt1.toString()))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.answeredAt").isNotEmpty());

        assertAllIsCorrectNull(attemptId);
    }

    @Test
    void deselect() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isOk());

        String body =
                putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), null, 1)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.version").value(2))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode root = mapper.readTree(body);
        assertThat(root.path("selectedOptionId").isNull()).isTrue();
        assertThat(root.path("answeredAt").isNull()).isTrue();
    }

    @Test
    void deselectEmpty() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());

        String body =
                putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), null, 0)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.version").value(1))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode root = mapper.readTree(body);
        assertThat(root.path("selectedOptionId").isNull()).isTrue();
        assertThat(root.path("answeredAt").isNull()).isTrue();
    }

    @Test
    void replaySameKeyNoWrite() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        String key = UUID.randomUUID().toString();

        String firstBody =
                putAnswer(attemptId, snapshotId, key, opt1, 0)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.version").value(1))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        Timestamp updatedBefore =
                jdbc.queryForObject(
                        "SELECT updated_at FROM attempt_answers WHERE attempt_id = ? AND snapshot_id = ?",
                        Timestamp.class,
                        attemptId,
                        snapshotId);

        SqlRecorder.enable();
        String replayBody =
                putAnswer(attemptId, snapshotId, key, opt1, 0)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.version").value(1))
                        .andExpect(jsonPath("$.selectedOptionId").value(opt1.toString()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        List<String> replaySql = SqlRecorder.snapshot();
        SqlRecorder.disable();

        assertThat(replaySql).hasSize(2);
        Instant firstAnsweredAt =
                Instant.parse(mapper.readTree(firstBody).path("answeredAt").asText());
        Instant replayAnsweredAt =
                Instant.parse(mapper.readTree(replayBody).path("answeredAt").asText());
        assertThat(replayAnsweredAt).isEqualTo(firstAnsweredAt);
        Timestamp updatedAfter =
                jdbc.queryForObject(
                        "SELECT updated_at FROM attempt_answers WHERE attempt_id = ? AND snapshot_id = ?",
                        Timestamp.class,
                        attemptId,
                        snapshotId);
        assertThat(updatedAfter).isEqualTo(updatedBefore);
    }

    @Test
    void reuseKeyDifferentState409() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        UUID opt2 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(1)
                                .path("optionId")
                                .asText());
        String key = UUID.randomUUID().toString();

        putAnswer(attemptId, snapshotId, key, opt1, 0).andExpect(status().isOk());

        putAnswer(attemptId, snapshotId, key, opt2, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void versionConflictCarriesNullSelection() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        // Advance version to 1 with selectedOptionId = null (deselect on empty)
        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), null, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        String errBody =
                putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                        .andExpect(jsonPath("$.currentVersion").value(1))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode err = mapper.readTree(errBody);
        assertThat(err.has("currentSelectedOptionId")).isTrue();
        assertThat(err.get("currentSelectedOptionId").isNull()).isTrue();
    }

    @Test
    void optionOfOtherSnapshot400() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID q1SnapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID q2Opt =
                UUID.fromString(
                        attempt.path("questions")
                                .get(1)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        putAnswer(attemptId, q1SnapshotId, UUID.randomUUID().toString(), q2Opt, 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OPTION_NOT_IN_SNAPSHOT"));
    }

    @Test
    void shortUuidIdempotencyKey400() throws Exception {
        putAnswer(UUID.randomUUID(), UUID.randomUUID(), "1-1-1-1-1", null, 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void isCorrectStaysNull() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isOk());
        assertAllIsCorrectNull(attemptId);

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), null, 1)
                .andExpect(status().isOk());
        assertAllIsCorrectNull(attemptId);
    }

    @Test
    void submittedAndAbandoned409() throws Exception {
        JsonNode submittedAttempt = startS01();
        UUID submittedId = UUID.fromString(submittedAttempt.path("id").asText());
        UUID submittedSnap =
                UUID.fromString(
                        submittedAttempt.path("questions").get(0).path("snapshotId").asText());
        UUID submittedOpt =
                UUID.fromString(
                        submittedAttempt
                                .path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        jdbc.update(
                "UPDATE attempts SET status = 'SUBMITTED', submitted_at = NOW(),"
                        + " effective_finished_at = NOW(), answered_count = 0,"
                        + " correct_count = 0, listening_correct = 0, reading_correct = 0,"
                        + " score = 0, duration_seconds = 10, submit_reason = 'MANUAL' WHERE id = ?",
                submittedId);

        putAnswer(submittedId, submittedSnap, UUID.randomUUID().toString(), submittedOpt, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("SUBMITTED"));

        JsonNode abandonedAttempt = startS01();
        UUID abandonedId = UUID.fromString(abandonedAttempt.path("id").asText());
        UUID abandonedSnap =
                UUID.fromString(
                        abandonedAttempt.path("questions").get(0).path("snapshotId").asText());
        UUID abandonedOpt =
                UUID.fromString(
                        abandonedAttempt
                                .path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = NOW() WHERE id = ?",
                abandonedId);

        putAnswer(abandonedId, abandonedSnap, UUID.randomUUID().toString(), abandonedOpt, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("ABANDONED"));

        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", abandonedId, abandonedSnap)
                                .with(user(otherLearner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(saveBody(abandonedOpt, 0)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void fourStatements() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        SqlRecorder.enable();
        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isOk());
        List<String> executed = SqlRecorder.snapshot();
        SqlRecorder.disable();

        assertThat(executed).hasSize(4);
    }

    @Test
    void overdueAutosaveSubmitsThen409() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attemptId);

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("SUBMITTED"));

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT status, submit_reason, effective_finished_at FROM attempts WHERE id = ?",
                        attemptId);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("submit_reason")).isEqualTo("TIME_LIMIT");
        assertThat(((Timestamp) row.get("effective_finished_at")).toInstant())
                .isEqualTo(deadlineAt);
        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).hasSize(1);
    }

    /**
     * B18: an untimed attempt idle for seven days is abandoned by the next autosave. The refusal is
     * a 409, the abandonment is committed with it, and no answer is written.
     */
    @Test
    void autosaveAfterSevenIdleDaysAbandonsAndCommits() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        idleFor(attemptId, 8);

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("ABANDONED"));

        assertThat(statusOf(attemptId)).isEqualTo("ABANDONED");
        assertAllIsCorrectNull(attemptId);
    }

    /** Six idle days is still inside the window: the autosave is saved as usual. */
    @Test
    void autosaveWithinSevenIdleDaysStillSaves() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        idleFor(attemptId, 6);

        putAnswer(attemptId, snapshotId, UUID.randomUUID().toString(), opt1, 0)
                .andExpect(status().isOk());

        assertThat(statusOf(attemptId)).isEqualTo("IN_PROGRESS");
    }

    /** A submit after seven idle days is refused and scores nothing. */
    @Test
    void submitAfterSevenIdleDaysAbandonsWithoutScore() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        idleFor(attemptId, 8);

        mockMvc.perform(
                        post("/api/v1/attempts/{a}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("ABANDONED"));

        assertThat(statusOf(attemptId)).isEqualTo("ABANDONED");
        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).isEmpty();
    }

    /** Moves an untimed attempt's last activity back by whole days, as if the learner went away. */
    private void idleFor(UUID attemptId, int days) {
        Instant idleSince =
                Instant.now().minus(days, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, last_active_at = ? WHERE id = ?",
                Timestamp.from(idleSince.minus(1, ChronoUnit.HOURS)),
                Timestamp.from(idleSince),
                attemptId);
    }

    private String statusOf(UUID attemptId) {
        return jdbc.queryForObject(
                "SELECT status FROM attempts WHERE id = ?", String.class, attemptId);
    }

    private org.springframework.test.web.servlet.ResultActions putAnswer(
            UUID attemptId, UUID snapshotId, String key, UUID optionId, int expectedVersion)
            throws Exception {
        return mockMvc.perform(
                put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                        .with(user(learner))
                        .with(csrf())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveBody(optionId, expectedVersion)));
    }

    private void assertAllIsCorrectNull(UUID attemptId) {
        Integer nonNullCount =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempt_answers WHERE attempt_id = ? AND is_correct IS NOT NULL",
                        Integer.class,
                        attemptId);
        assertThat(nonNullCount).isZero();
    }

    private JsonNode startS01() throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\"}}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return mapper.readTree(body);
    }

    private UserPrincipal createUser(Role learnerRole, String prefix) {
        User u =
                new User(
                        prefix
                                + "-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Auto",
                        "Learner");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        return UserPrincipal.create(u);
    }

    private static String saveBody(UUID selectedOptionId, int expectedVersion) {
        String opt = selectedOptionId == null ? "null" : "\"" + selectedOptionId + "\"";
        return "{\"selectedOptionId\":" + opt + ",\"expectedVersion\":" + expectedVersion + "}";
    }

    @Test
    void missingSelectedOptionIdKeyIsRejected() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapshotId =
                UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());

        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"expectedVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
