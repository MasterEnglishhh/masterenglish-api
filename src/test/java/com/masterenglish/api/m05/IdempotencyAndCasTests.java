package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.ConcurrentRequests;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Verifies ADR-09 (idempotent start), R3 (no EXAM mode), and R8 (CAS + composite FK guards). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class IdempotencyAndCasTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private M05Api api;
    private UserPrincipal learner;
    private UUID learnerId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        api = new M05Api(mockMvc);
        User u = new User("cas-" + UUID.randomUUID() + "@example.com", "x", "Cas", "Test");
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
    void parallelStartSameKeyCreatesOne() throws Exception {
        UUID key = UUID.randomUUID();
        List<MvcResult> results =
                ConcurrentRequests.runAtOnce(
                        2, () -> api.startPracticeSet(learner, S01, null, key));

        assertThat(results.stream().map(r -> r.getResponse().getStatus()).toList())
                .containsExactlyInAnyOrder(200, 201);
        JsonNode a = mapper.readTree(results.get(0).getResponse().getContentAsString());
        JsonNode b = mapper.readTree(results.get(1).getResponse().getContentAsString());
        assertThat(a.path("id").asText()).isEqualTo(b.path("id").asText());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempts WHERE user_id = ? AND request_id = ?",
                                Integer.class,
                                learnerId,
                                key))
                .isEqualTo(1);
    }

    @Test
    void sameKeyDifferentPayload409() throws Exception {
        UUID key = UUID.randomUUID();
        assertThat(api.startPracticeSet(learner, S01, null, key).getResponse().getStatus())
                .isEqualTo(201);

        MvcResult conflict = api.startPracticeSet(learner, S02, null, key);
        assertThat(conflict.getResponse().getStatus()).isEqualTo(409);
        assertThat(
                        mapper.readTree(conflict.getResponse().getContentAsString())
                                .path("code")
                                .asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void invalidModeRejected() throws Exception {
        MvcResult res = api.startPracticeSet(learner, S01, "TIMED", UUID.randomUUID());
        assertThat(res.getResponse().getStatus()).isEqualTo(400);
        JsonNode err = mapper.readTree(res.getResponse().getContentAsString());
        assertThat(err.path("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(err.path("errors").get(0).path("field").asText()).isEqualTo("mode");
    }

    @Test
    void casSequenceAndNullConflictMetadata() throws Exception {
        JsonNode start =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        JsonNode q = start.path("questions").get(0);
        UUID snapId = UUID.fromString(q.path("snapshotId").asText());
        UUID optX = UUID.fromString(q.path("options").get(0).path("optionId").asText());
        UUID optY = UUID.fromString(q.path("options").get(1).path("optionId").asText());

        // (1) K1, v=0, X -> 200 v=1
        UUID k1 = UUID.randomUUID();
        MvcResult r1 = api.put(learner, attemptId, snapId, optX, 0, k1);
        assertThat(r1.getResponse().getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(r1.getResponse().getContentAsString()).path("version").asInt())
                .isEqualTo(1);

        // (2) Replay K1 -> 200 v=1
        MvcResult r2 = api.put(learner, attemptId, snapId, optX, 0, k1);
        assertThat(r2.getResponse().getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(r2.getResponse().getContentAsString()).path("version").asInt())
                .isEqualTo(1);

        // (3) K2, v=0 -> 409 VERSION_CONFLICT (currentVersion=1, currentSelectedOptionId=X)
        MvcResult r3 = api.put(learner, attemptId, snapId, optX, 0, UUID.randomUUID());
        assertThat(r3.getResponse().getStatus()).isEqualTo(409);
        JsonNode r3Json = mapper.readTree(r3.getResponse().getContentAsString());
        assertThat(r3Json.path("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(r3Json.get("currentVersion").isInt()).isTrue();
        assertThat(r3Json.get("currentVersion").asInt()).isEqualTo(1);
        assertThat(r3Json.get("currentSelectedOptionId").asText()).isEqualTo(optX.toString());

        // (4) K3, v=1, null -> 200 v=2, key selectedOptionId present and null
        UUID k3 = UUID.randomUUID();
        MvcResult r4 = api.put(learner, attemptId, snapId, null, 1, k3);
        assertThat(r4.getResponse().getStatus()).isEqualTo(200);
        JsonNode r4Json = mapper.readTree(r4.getResponse().getContentAsString());
        assertThat(r4Json.path("version").asInt()).isEqualTo(2);
        assertThat(r4Json.has("selectedOptionId")).isTrue();
        assertThat(r4Json.get("selectedOptionId").isNull()).isTrue();

        // conflictMetadataNullIsJsonNull while currently null at v=2
        MvcResult staleOnNull = api.put(learner, attemptId, snapId, optX, 1, UUID.randomUUID());
        assertThat(staleOnNull.getResponse().getStatus()).isEqualTo(409);
        JsonNode staleNullJson = mapper.readTree(staleOnNull.getResponse().getContentAsString());
        assertThat(staleNullJson.path("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(staleNullJson.get("currentVersion").asInt()).isEqualTo(2);
        assertThat(staleNullJson.has("currentSelectedOptionId")).isTrue();
        assertThat(staleNullJson.get("currentSelectedOptionId").isNull()).isTrue();

        // (5) K3 with different payload -> 409 IDEMPOTENCY_CONFLICT
        MvcResult r5 = api.put(learner, attemptId, snapId, optY, 1, k3);
        assertThat(r5.getResponse().getStatus()).isEqualTo(409);
        assertThat(mapper.readTree(r5.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        // (6) K4, v=2, X -> 200 v=3; K5, v=2 -> 409 VERSION_CONFLICT with currentSelectedOptionId=X
        MvcResult r6 = api.put(learner, attemptId, snapId, optX, 2, UUID.randomUUID());
        assertThat(r6.getResponse().getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(r6.getResponse().getContentAsString()).path("version").asInt())
                .isEqualTo(3);

        MvcResult r7 = api.put(learner, attemptId, snapId, optY, 2, UUID.randomUUID());
        assertThat(r7.getResponse().getStatus()).isEqualTo(409);
        JsonNode r7Json = mapper.readTree(r7.getResponse().getContentAsString());
        assertThat(r7Json.path("code").asText()).isEqualTo("VERSION_CONFLICT");
        assertThat(r7Json.get("currentVersion").asInt()).isEqualTo(3);
        assertThat(r7Json.get("currentSelectedOptionId").asText()).isEqualTo(optX.toString());
    }

    @Test
    void optionOfOtherQuestionBlockedTwice() throws Exception {
        JsonNode start =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        JsonNode qA = start.path("questions").get(0);
        JsonNode qB = start.path("questions").get(1);
        UUID snapA = UUID.fromString(qA.path("snapshotId").asText());
        UUID optA = UUID.fromString(qA.path("options").get(0).path("optionId").asText());
        UUID optOfB = UUID.fromString(qB.path("options").get(0).path("optionId").asText());

        // Service level guard
        MvcResult badPut = api.put(learner, attemptId, snapA, optOfB, 0, UUID.randomUUID());
        assertThat(badPut.getResponse().getStatus()).isEqualTo(400);
        assertThat(mapper.readTree(badPut.getResponse().getContentAsString()).path("code").asText())
                .isEqualTo("OPTION_NOT_IN_SNAPSHOT");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_answers WHERE attempt_id = ? AND"
                                        + " selected_option_id IS NOT NULL",
                                Integer.class,
                                attemptId))
                .isZero();

        // Save valid answer first so DB row exists, then try composite FK breach directly
        assertThat(
                        api.put(learner, attemptId, snapA, optA, 0, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE attempt_answers SET selected_option_id = ? WHERE"
                                                + " attempt_id = ? AND question_position = 1",
                                        optOfB,
                                        attemptId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        ex -> {
                            Throwable cause =
                                    org.springframework.core.NestedExceptionUtils
                                            .getMostSpecificCause(ex);
                            assertThat(cause).isInstanceOf(SQLException.class);
                            assertThat(((SQLException) cause).getSQLState()).isEqualTo("23503");
                            assertThat(cause.getMessage()).contains("attempt_answers_c3");
                        });
    }

    @Test
    void missingOrBadIdempotencyKey400() throws Exception {
        String startPayload =
                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\"" + S01 + "\"}}";
        MvcResult missingStart =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(startPayload))
                        .andReturn();
        assertThat(missingStart.getResponse().getStatus()).isEqualTo(400);
        assertThat(
                        mapper.readTree(missingStart.getResponse().getContentAsString())
                                .path("code")
                                .asText())
                .isEqualTo("VALIDATION_ERROR");

        MvcResult badStart =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", "abc")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(startPayload))
                        .andReturn();
        assertThat(badStart.getResponse().getStatus()).isEqualTo(400);
        assertThat(
                        mapper.readTree(badStart.getResponse().getContentAsString())
                                .path("code")
                                .asText())
                .isEqualTo("VALIDATION_ERROR");

        JsonNode start =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        UUID snapId = UUID.fromString(start.path("questions").get(0).path("snapshotId").asText());
        UUID optId =
                UUID.fromString(
                        start.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        String putPayload =
                mapper.writeValueAsString(
                        Map.of("selectedOptionId", optId.toString(), "expectedVersion", 0));

        MvcResult missingPut =
                mockMvc.perform(
                                put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapId)
                                        .with(user(learner))
                                        .with(csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(putPayload))
                        .andReturn();
        assertThat(missingPut.getResponse().getStatus()).isEqualTo(400);

        MvcResult badPut =
                mockMvc.perform(
                                put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapId)
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", "abc")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(putPayload))
                        .andReturn();
        assertThat(badPut.getResponse().getStatus()).isEqualTo(400);
    }
}
