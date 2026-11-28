package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.SnapshotWriterTests.SqlRecorder;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.Query;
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
class ResultsTests {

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
        learner = createUser(learnerRole, "res");
        otherLearner = createUser(learnerRole, "other-res");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        SqlRecorder.clear();
    }

    @AfterEach
    void tearDown() {
        SqlRecorder.disable();
    }

    @Test
    void inProgress409NotSubmitted() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());

        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_SUBMITTED"))
                .andExpect(jsonPath("$.attemptStatus").value("IN_PROGRESS"));
    }

    @Test
    void submittedReturnsReview() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID q1Snap = UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID q1Correct =
                UUID.fromString(
                        jdbc.queryForObject(
                                "SELECT answer_key_snapshot->>'correct_option_snapshot_id'"
                                        + " FROM attempt_question_snapshots WHERE attempt_id = ? AND position = 1",
                                String.class,
                                attemptId));

        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", attemptId, q1Snap)
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"selectedOptionId\":\""
                                                + q1Correct
                                                + "\",\"expectedVersion\":0}"))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        String body =
                mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.id").value(attemptId.toString()))
                        .andExpect(jsonPath("$.status").value("SUBMITTED"))
                        .andExpect(jsonPath("$.result.correctCount").value(1))
                        .andExpect(jsonPath("$.result.partBreakdown").isArray())
                        .andExpect(jsonPath("$.groups.length()").value(5))
                        .andExpect(jsonPath("$.questions.length()").value(24))
                        .andExpect(jsonPath("$.questions[0].answer.isCorrect").value(true))
                        .andExpect(
                                jsonPath("$.questions[0].review.correctOptionId")
                                        .value(q1Correct.toString()))
                        .andExpect(jsonPath("$.questions[0].review.explanation").isNotEmpty())
                        .andExpect(jsonPath("$.questions[0].review.optionTranscripts").isArray())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode root = mapper.readTree(body);
        boolean hasReviewMaterials = false;
        for (JsonNode g : root.path("groups")) {
            if (!g.path("reviewMaterials").isEmpty()) {
                hasReviewMaterials = true;
                break;
            }
        }
        assertThat(hasReviewMaterials).isTrue();
    }

    @Test
    void otherUser404() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(otherLearner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void fiveStatements() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        SqlRecorder.enable();
        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andExpect(status().isOk());
        List<String> sqls = SqlRecorder.snapshot();
        SqlRecorder.disable();

        assertThat(sqls).hasSize(5);
    }

    @Test
    void readsOnlyResultsTables() {
        Pattern forbiddenTables =
                Pattern.compile("\\b(questions|question_groups)\\b", Pattern.CASE_INSENSITIVE);
        List<String> resultQueryMethods =
                List.of(
                        "findHeaderForResult",
                        "findGroupsForResult",
                        "findQuestionsForResult",
                        "findOptionsForResult",
                        "findAnswersForResult");
        for (Method method : AttemptRepository.class.getDeclaredMethods()) {
            if (resultQueryMethods.contains(method.getName())) {
                Query query = method.getAnnotation(Query.class);
                assertThat(query).as(method.getName()).isNotNull();
                String sql = query.value();
                assertThat(sql)
                        .as("Query %s must read only results tables", method.getName())
                        .doesNotContainPattern(forbiddenTables)
                        .doesNotContain("question_options")
                        .doesNotContain("group_materials")
                        .doesNotContain("question_materials");
            }
        }
    }

    @Test
    void overdueGradedThen200() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attemptId);

        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.result.submitReason").value("TIME_LIMIT"));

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
                        "Res",
                        "Learner");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        return UserPrincipal.create(u);
    }
}
