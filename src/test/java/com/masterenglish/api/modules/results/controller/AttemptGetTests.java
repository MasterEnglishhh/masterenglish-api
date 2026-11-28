package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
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
@SpringBootTest
@RecordApplicationEvents
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttemptGetTests {

    private static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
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
        User primary =
                new User(
                        "get-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Primary",
                        "Learner");
        primary.addRole(learnerRole);
        primary.markEmailVerified(Instant.now());
        primary = userRepository.saveAndFlush(primary);
        learner = UserPrincipal.create(primary);

        User other =
                new User(
                        "other-get-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Other",
                        "Learner");
        other.addRole(learnerRole);
        other.markEmailVerified(Instant.now());
        other = userRepository.saveAndFlush(other);
        otherLearner = UserPrincipal.create(other);

        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void inProgressShape() throws Exception {
        UUID attemptId = startS01();

        String body =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.id").value(attemptId.toString()))
                        .andExpect(jsonPath("$.category").value("TOEIC"))
                        .andExpect(jsonPath("$.attemptMode").value("PRACTICE"))
                        .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                        .andExpect(jsonPath("$.source.type").value("PRACTICE_SET"))
                        .andExpect(jsonPath("$.source.practiceSetId").value(S01.toString()))
                        .andExpect(jsonPath("$.totalCount").value(24))
                        .andExpect(jsonPath("$.deadlineAt").doesNotExist())
                        .andExpect(jsonPath("$.groups.length()").value(5))
                        .andExpect(jsonPath("$.questions.length()").value(24))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode root = mapper.readTree(body);
        assertThat(root.path("deadlineAt").isNull()).isTrue();
        UUID firstQId = UUID.fromString(root.path("questions").get(0).path("snapshotId").asText());
        assertThat(root.path("savedAnswers").path(firstQId.toString()).path("version").asInt())
                .isZero();
        assertThat(
                        root.path("savedAnswers")
                                .path(firstQId.toString())
                                .path("selectedOptionId")
                                .isNull())
                .isTrue();
    }

    @Test
    void abandonedIsReadOnlyActiveShape() throws Exception {
        UUID attemptId = startS01();
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = NOW() WHERE id = ?",
                attemptId);

        mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ABANDONED"))
                .andExpect(jsonPath("$.questions.length()").value(24))
                .andExpect(jsonPath("$.savedAnswers").isMap());
    }

    @Test
    void submittedReturnsActiveShapeOnly() throws Exception {
        UUID attemptId = startS01();
        jdbc.update(
                "UPDATE attempts SET status = 'SUBMITTED', submitted_at = NOW(),"
                        + " effective_finished_at = NOW(), answered_count = 0,"
                        + " correct_count = 0, listening_correct = 0, reading_correct = 0,"
                        + " score = 0, duration_seconds = 10,"
                        + " submit_reason = 'MANUAL' WHERE id = ?",
                attemptId);

        String body =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SUBMITTED"))
                        .andExpect(jsonPath("$.questions.length()").value(24))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode root = mapper.readTree(body);
        assertThat(root.has("correctCount")).isFalse();
        assertThat(root.has("scorePercent")).isFalse();
        assertThat(body)
                .doesNotContain("\"review\"")
                .doesNotContain("\"reviewMaterials\"")
                .doesNotContain("\"correctOptionId\"")
                .doesNotContain("\"isCorrect\"");
        assertThat(root.path("questions").get(0).has("explanation")).isFalse();
        assertThat(root.path("questions").get(0).has("correctOptionSnapshotId")).isFalse();
    }

    @Test
    void overdueIsSubmittedOnGet() throws Exception {
        UUID attemptId = startS01();
        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attemptId);

        String body =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SUBMITTED"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertThat(body)
                .doesNotContain("\"review\"")
                .doesNotContain("\"reviewMaterials\"")
                .doesNotContain("\"correctOptionId\"")
                .doesNotContain("\"isCorrect\"");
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

    @Test
    void otherUser404() throws Exception {
        UUID attemptId = startS01();

        mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(otherLearner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void refsAreCamelCase() throws Exception {
        UUID attemptId = startS01();

        String body =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode root = mapper.readTree(body);
        JsonNode refWithContent = null;
        for (JsonNode q : root.path("questions")) {
            if (!q.path("refs").isEmpty()) {
                refWithContent = q.path("refs").get(0);
                break;
            }
        }
        assertThat(refWithContent).isNotNull();
        assertThat(refWithContent.has("materialKey")).isTrue();
        assertThat(refWithContent.has("material_key")).isFalse();
        assertThat(body).doesNotContain("\"material_key\"");
    }

    private UUID startS01() throws Exception {
        String response =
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
        return UUID.fromString(mapper.readTree(response).path("id").asText());
    }
}
