package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Material bodies must reach the client over HTTP exactly as they were sealed. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MaterialBodyContractTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User u = new User("body-" + UUID.randomUUID() + "@example.com", "x", "Body", "Test");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        learner = UserPrincipal.create(userRepository.saveAndFlush(u));
    }

    @AfterEach
    void waitForEventPublications() {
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
    void startGetAndResultsReturnSealedBodies() throws Exception {
        JsonNode started =
                read(
                        mockMvc.perform(
                                        post("/api/v1/attempts")
                                                .with(user(learner))
                                                .with(csrf())
                                                .header(
                                                        "Idempotency-Key",
                                                        UUID.randomUUID().toString())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"source\":{\"type\":\"PRACTICE_SET\","
                                                                + "\"practiceSetId\":\""
                                                                + S01
                                                                + "\"}}"))
                                .andExpect(status().isCreated()));
        UUID attemptId = UUID.fromString(started.path("id").asText());
        List<JsonNode> sealedPublic = sealedGroupBodies(attemptId, "public_snapshot");
        assertThat(sealedPublic).isNotEmpty();

        assertThat(bodies(started.path("groups"), "materials")).isEqualTo(sealedPublic);
        assertThat(bodies(started.path("questions"), "materials"))
                .isEqualTo(sealedQuestionBodies(attemptId));

        JsonNode active =
                read(
                        mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(bodies(active.path("groups"), "materials")).isEqualTo(sealedPublic);

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());
        JsonNode results =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/{id}/results", attemptId)
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(bodies(results.path("groups"), "materials")).isEqualTo(sealedPublic);
        assertThat(bodies(results.path("groups"), "reviewMaterials"))
                .isNotEmpty()
                .isEqualTo(sealedGroupBodies(attemptId, "private_snapshot"));
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    private static List<JsonNode> bodies(JsonNode owners, String field) {
        List<JsonNode> out = new ArrayList<>();
        owners.forEach(owner -> owner.path(field).forEach(m -> out.add(m.path("body"))));
        return out;
    }

    private List<JsonNode> sealedGroupBodies(UUID attemptId, String column) {
        return parse(
                jdbc.queryForList(
                        "SELECT (m.value->'body')::text FROM attempt_group_snapshots g,"
                                + " jsonb_array_elements(g."
                                + column
                                + "->'materials') WITH ORDINALITY m(value, n)"
                                + " WHERE g.attempt_id = ? ORDER BY g.ordinal, m.n",
                        String.class,
                        attemptId));
    }

    private List<JsonNode> sealedQuestionBodies(UUID attemptId) {
        return parse(
                jdbc.queryForList(
                        "SELECT (m.value->'body')::text FROM attempt_question_snapshots q,"
                                + " jsonb_array_elements(q.question_snapshot->'materials')"
                                + " WITH ORDINALITY m(value, n)"
                                + " WHERE q.attempt_id = ? ORDER BY q.position, m.n",
                        String.class,
                        attemptId));
    }

    private List<JsonNode> parse(List<String> json) {
        return json.stream()
                .map(
                        value -> {
                            try {
                                return mapper.readTree(value);
                            } catch (JsonProcessingException e) {
                                throw new IllegalStateException(e);
                            }
                        })
                .toList();
    }
}
