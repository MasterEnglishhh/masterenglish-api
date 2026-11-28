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
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
import java.util.List;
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
class SubmitTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private ApplicationEvents applicationEvents;

    private final ObjectMapper mapper =
            new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private MockMvc mockMvc;
    private UserPrincipal learner;
    private UserPrincipal otherLearner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        learner = createUser(learnerRole, "sub");
        otherLearner = createUser(learnerRole, "other-sub");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        SqlRecorder.clear();
    }

    @AfterEach
    void tearDown() {
        SqlRecorder.disable();
    }

    @Test
    void firstSubmitThreeStatements() throws Exception {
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

        SqlRecorder.enable();
        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(
                        jsonPath("$.resultsUrl")
                                .value("/api/v1/attempts/" + attemptId + "/results"))
                .andExpect(jsonPath("$.result.totalCount").value(24))
                .andExpect(jsonPath("$.result.correctCount").value(1))
                .andExpect(jsonPath("$.result.wrongCount").value(0))
                .andExpect(jsonPath("$.result.unansweredCount").value(23))
                .andExpect(jsonPath("$.result.accuracyPercent").value(4))
                .andExpect(jsonPath("$.result.submitReason").value("MANUAL"));
        List<String> sqls = SqlRecorder.snapshot();
        SqlRecorder.disable();

        // 3 grading statements (T4) plus the publication row for the T5 listener (T5 §7.2).
        assertThat(sqls).hasSize(4);
        assertThat(sqls)
                .filteredOn(sql -> sql.toLowerCase().contains("event_publication"))
                .singleElement()
                .asString()
                .startsWithIgnoringCase("insert");
        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).hasSize(1);
    }

    @Test
    void secondSubmitReturnsStoredNoEvent() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());

        String first =
                mockMvc.perform(
                                post("/api/v1/attempts/{id}/submit", attemptId)
                                        .with(user(learner))
                                        .with(csrf()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        SqlRecorder.enable();
        String second =
                mockMvc.perform(
                                post("/api/v1/attempts/{id}/submit", attemptId)
                                        .with(user(learner))
                                        .with(csrf()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        List<String> replaySqls = SqlRecorder.snapshot();
        SqlRecorder.disable();

        assertThat(replaySqls.size()).isLessThanOrEqualTo(3);
        JsonNode firstJson = mapper.readTree(first);
        JsonNode secondJson = mapper.readTree(second);
        assertThat(secondJson).isEqualTo(firstJson);
        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).hasSize(1);
    }

    @Test
    void eventAndResponseMatchStoredTimestamps() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());

        String body =
                mockMvc.perform(
                                post("/api/v1/attempts/{id}/submit", attemptId)
                                        .with(user(learner))
                                        .with(csrf()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        Instant responseEffective =
                Instant.parse(
                        mapper.readTree(body).path("result").path("effectiveFinishedAt").asText());
        Instant eventEffective =
                applicationEvents.stream(AttemptSubmitted.class)
                        .toList()
                        .getFirst()
                        .effectiveFinishedAt();
        Instant storedEffective =
                jdbc.queryForObject(
                                "SELECT effective_finished_at FROM attempts WHERE id = ?",
                                Timestamp.class,
                                attemptId)
                        .toInstant();

        assertThat(eventEffective).isEqualTo(storedEffective);
        assertThat(responseEffective).isEqualTo(storedEffective);
    }

    @Test
    void abandoned409() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = NOW() WHERE id = ?",
                attemptId);

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_OPEN"))
                .andExpect(jsonPath("$.attemptStatus").value("ABANDONED"));

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(otherLearner))
                                .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void eventPayloadHasNoContent() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        List<AttemptSubmitted> events = applicationEvents.stream(AttemptSubmitted.class).toList();
        assertThat(events).hasSize(1);
        String json = mapper.writeValueAsString(events.getFirst());
        assertThat(json)
                .doesNotContain("\"prompt\"")
                .doesNotContain("\"explanation\"")
                .doesNotContain("\"body\"")
                .doesNotContain("\"snapshot\"");
        assertThat(events.getFirst().outcomes()).hasSize(24);
    }

    @Test
    void allUnansweredZeroPercent() throws Exception {
        JsonNode attempt = startS01();
        UUID attemptId = UUID.fromString(attempt.path("id").asText());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.correctCount").value(0))
                .andExpect(jsonPath("$.result.wrongCount").value(0))
                .andExpect(jsonPath("$.result.unansweredCount").value(24))
                .andExpect(jsonPath("$.result.accuracyPercent").value(0));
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
                        "Sub",
                        "Learner");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        return UserPrincipal.create(u);
    }
}
