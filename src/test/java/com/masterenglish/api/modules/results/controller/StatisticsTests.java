package com.masterenglish.api.modules.results.controller;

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
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StatisticsTests {

    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        User user =
                new User(
                        "stats-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Stats",
                        "Learner");
        user.addRole(learnerRole);
        user.markEmailVerified(Instant.now());
        user = userRepository.saveAndFlush(user);
        learner = UserPrincipal.create(user);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void allocationMatchesV13Semantics() throws Exception {
        // Submitted GRAMMAR attempt with 2 questions (1 correct, 1 wrong -> HALF_UP 50%)
        UUID grammarAttempt1 = startGrammarT01(2);
        jdbc.update(
                "UPDATE attempt_answers SET is_correct = true WHERE attempt_id = ? AND question_position = 1",
                grammarAttempt1);
        jdbc.update(
                "UPDATE attempt_answers SET is_correct = false WHERE attempt_id = ? AND question_position = 2",
                grammarAttempt1);
        markGrammarSubmitted(grammarAttempt1);

        // Submitted GRAMMAR attempt with 1 question (1 correct -> total across 2 attempts = 2/3 =
        // 67% HALF_UP)
        UUID grammarAttempt2 = startGrammarT01(1);
        jdbc.update(
                "UPDATE attempt_answers SET is_correct = true WHERE attempt_id = ? AND question_position = 1",
                grammarAttempt2);
        markGrammarSubmitted(grammarAttempt2);

        // Open GRAMMAR attempt and submitted TOEIC attempt must be ignored by topic stats.
        startGrammarT01(1);
        UUID toeicAttempt = startToeicS01();
        markToeicSubmitted(toeicAttempt);

        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("category", "GRAMMAR")
                                .param("view", "allocation")
                                .with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].topicId").value(T01.toString()))
                .andExpect(jsonPath("$[0].attemptCount").value(2))
                .andExpect(jsonPath("$[0].questionCount").value(3))
                .andExpect(jsonPath("$[0].correctCount").value(2))
                .andExpect(jsonPath("$[0].accuracyPercent").value(67))
                .andExpect(jsonPath("$[0].view").value("allocation"));

        // Zero-question defensive check using empty submitted grammar row (no answers -> excluded
        // by INNER JOIN,
        // while half-up rounding is verified by 2/3 -> 67 above). Also verify invalid view/category
        // -> 400.
        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("category", "TOEIC")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("view", "skill")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void invalidCategoryOrView400() throws Exception {
        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("category", "TOEIC")
                                .param("view", "allocation")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("category", "GRAMMAR")
                                .param("view", "summary")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(get("/api/v1/attempts/statistics/topics").with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private UUID startGrammarT01(int count) throws Exception {
        String response =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                        + T01
                                                        + "\"},\"questionCount\":"
                                                        + count
                                                        + "}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode root = mapper.readTree(response);
        return UUID.fromString(root.path("id").asText());
    }

    private UUID startToeicS01() throws Exception {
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

    private void markGrammarSubmitted(UUID attemptId) {
        jdbc.update(
                "UPDATE attempts SET status = 'SUBMITTED', submitted_at = NOW(),"
                        + " effective_finished_at = NOW(), answered_count = 0,"
                        + " correct_count = 0, score = 0, duration_seconds = 15,"
                        + " submit_reason = 'MANUAL' WHERE id = ?",
                attemptId);
    }

    private void markToeicSubmitted(UUID attemptId) {
        jdbc.update(
                "UPDATE attempts SET status = 'SUBMITTED', submitted_at = NOW(),"
                        + " effective_finished_at = NOW(), answered_count = 0,"
                        + " correct_count = 0, listening_correct = 0, reading_correct = 0,"
                        + " score = 0, duration_seconds = 15,"
                        + " submit_reason = 'MANUAL' WHERE id = ?",
                attemptId);
    }
}
