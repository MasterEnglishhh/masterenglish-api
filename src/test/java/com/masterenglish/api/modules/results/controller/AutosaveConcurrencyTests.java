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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AutosaveConcurrencyTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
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
        User u =
                new User(
                        "conc-auto-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Conc",
                        "Auto");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        learner = UserPrincipal.create(u);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void sameVersionOneWins() throws Exception {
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
        JsonNode root = mapper.readTree(body);
        UUID attemptId = UUID.fromString(root.path("id").asText());
        UUID snapshotId =
                UUID.fromString(root.path("questions").get(0).path("snapshotId").asText());
        UUID opt1 =
                UUID.fromString(
                        root.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        UUID opt2 =
                UUID.fromString(
                        root.path("questions")
                                .get(0)
                                .path("options")
                                .get(1)
                                .path("optionId")
                                .asText());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> c1 = callSave(attemptId, snapshotId, opt1, ready, go);
            Callable<Integer> c2 = callSave(attemptId, snapshotId, opt2, ready, go);
            Future<Integer> f1 = pool.submit(c1);
            Future<Integer> f2 = pool.submit(c2);
            ready.await();
            go.countDown();
            assertThat(List.of(f1.get(), f2.get())).containsExactlyInAnyOrder(200, 409);
        }
    }

    private Callable<Integer> callSave(
            UUID attemptId,
            UUID snapshotId,
            UUID optionId,
            CountDownLatch ready,
            CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await();
            return mockMvc.perform(
                            put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                                    .with(user(learner))
                                    .with(csrf())
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"selectedOptionId\":\""
                                                    + optionId
                                                    + "\",\"expectedVersion\":0}"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };
    }
}
