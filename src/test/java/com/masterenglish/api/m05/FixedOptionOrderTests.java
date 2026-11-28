package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Verifies ADR-08: FIXED option ordering preserves source position and label consistency. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FixedOptionOrderTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        User u =
                new User(
                        "fixed-order-" + UUID.randomUUID() + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Fixed",
                        "Order");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        learner = UserPrincipal.create(userRepository.saveAndFlush(u));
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
    void twentyStartsKeepSourceOrder() throws Exception {
        Map<UUID, String> expectedCorrectLabelByQuestion = new LinkedHashMap<>();

        for (int round = 0; round < 20; round++) {
            var startRes = api.startPracticeSet(learner, S01, null, UUID.randomUUID());
            assertThat(startRes.getResponse().getStatus()).isEqualTo(201);
            JsonNode attempt = mapper.readTree(startRes.getResponse().getContentAsString());
            UUID attemptId = UUID.fromString(attempt.path("id").asText());

            for (JsonNode q : attempt.path("questions")) {
                int part = q.path("partNumber").asInt();
                if (part == 1 || part == 2) {
                    JsonNode opts = q.path("options");
                    for (int i = 0; i < opts.size(); i++) {
                        assertThat(opts.get(i).path("label").asText())
                                .isEqualTo(String.valueOf((char) ('A' + i)));
                    }
                }
            }

            List<Map<String, Object>> mismatchedPositions =
                    jdbc.queryForList(
                            "SELECT so.id FROM attempt_snapshot_options so"
                                    + " JOIN attempt_question_snapshots qs ON qs.id = so.snapshot_id"
                                    + " JOIN question_options qo ON qo.id = so.source_option_id"
                                    + " WHERE qs.attempt_id = ? AND so.position <> qo.position",
                            attemptId);
            assertThat(mismatchedPositions).isEmpty();

            // Submit before next round so the 5-open-attempt ceiling (T7-D11) does not block.
            assertThat(api.submit(learner, attemptId).getResponse().getStatus()).isEqualTo(200);
            JsonNode results =
                    mapper.readTree(
                            api.results(learner, attemptId).getResponse().getContentAsString());
            for (JsonNode q : results.path("questions")) {
                int part = q.path("partNumber").asInt();
                if (part == 1 || part == 2) {
                    UUID snapId = UUID.fromString(q.path("snapshotId").asText());
                    UUID questionId =
                            jdbc.queryForObject(
                                    "SELECT question_id FROM attempt_question_snapshots WHERE id = ?",
                                    UUID.class,
                                    snapId);
                    String label = q.path("review").path("correctOptionLabel").asText();
                    String prev = expectedCorrectLabelByQuestion.putIfAbsent(questionId, label);
                    if (prev != null) {
                        assertThat(label).isEqualTo(prev);
                    }
                }
            }
        }
        assertThat(expectedCorrectLabelByQuestion).hasSize(4);
    }
}
