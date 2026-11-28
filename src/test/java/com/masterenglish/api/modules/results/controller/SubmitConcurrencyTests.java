package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
class SubmitConcurrencyTests {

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

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        User u =
                new User(
                        "conc-sub-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Conc",
                        "Sub");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        learner = UserPrincipal.create(u);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void doubleSubmitOneEvent() throws Exception {
        JsonNode root = startS01();
        UUID attemptId = UUID.fromString(root.path("id").asText());
        UUID q1Snap = UUID.fromString(root.path("questions").get(0).path("snapshotId").asText());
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

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> c =
                    () -> {
                        ready.countDown();
                        go.await();
                        return mockMvc.perform(
                                        post("/api/v1/attempts/{id}/submit", attemptId)
                                                .with(user(learner))
                                                .with(csrf()))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Future<Integer> f1 = pool.submit(c);
            Future<Integer> f2 = pool.submit(c);
            ready.await();
            go.countDown();
            assertThat(List.of(f1.get(), f2.get())).containsExactly(200, 200);
        }

        assertThat(applicationEvents.stream(AttemptSubmitted.class).toList()).hasSize(1);
        Integer correctCount =
                jdbc.queryForObject(
                        "SELECT correct_count FROM attempts WHERE id = ?",
                        Integer.class,
                        attemptId);
        assertThat(correctCount).isEqualTo(1);
    }

    @Test
    void autosaveRacingSubmit() throws Exception {
        JsonNode root = startS01();
        UUID attemptId = UUID.fromString(root.path("id").asText());
        UUID q1Snap = UUID.fromString(root.path("questions").get(0).path("snapshotId").asText());
        UUID q1Opt =
                UUID.fromString(
                        root.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> saveFuture =
                    pool.submit(
                            () -> {
                                ready.countDown();
                                go.await();
                                return mockMvc.perform(
                                                put(
                                                                "/api/v1/attempts/{a}/answers/{s}",
                                                                attemptId,
                                                                q1Snap)
                                                        .with(user(learner))
                                                        .with(csrf())
                                                        .header(
                                                                "Idempotency-Key",
                                                                UUID.randomUUID().toString())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"selectedOptionId\":\""
                                                                        + q1Opt
                                                                        + "\",\"expectedVersion\":0}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            Future<Integer> submitFuture =
                    pool.submit(
                            () -> {
                                ready.countDown();
                                go.await();
                                return mockMvc.perform(
                                                post("/api/v1/attempts/{id}/submit", attemptId)
                                                        .with(user(learner))
                                                        .with(csrf()))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            ready.await();
            go.countDown();

            int saveStatus = saveFuture.get();
            int submitStatus = submitFuture.get();
            assertThat(submitStatus).isEqualTo(200);
            assertThat(saveStatus).isIn(200, 409);
        }

        Integer lateWrites =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempt_answers aa"
                                + " JOIN attempts a ON a.id = aa.attempt_id"
                                + " WHERE aa.attempt_id = ? AND aa.updated_at > a.submitted_at",
                        Integer.class,
                        attemptId);
        assertThat(lateWrites).isZero();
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
}
