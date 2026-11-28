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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Three-tier pre-submit anti-leak verification across all 7 TOEIC parts and all statuses (T7
 * §3.M2).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeepAntiLeakTests {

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
                        "leak-" + UUID.randomUUID() + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Deep",
                        "Leak");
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
    void startResponseHasNoPrivateDataForAllSevenParts() throws Exception {
        MvcResult res = api.startPracticeSet(learner, S01, null, UUID.randomUUID());
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
        String body = res.getResponse().getContentAsString();
        JsonNode root = mapper.readTree(body);
        UUID attemptId = UUID.fromString(root.path("id").asText());

        Set<Integer> parts = new LinkedHashSet<>();
        for (JsonNode q : root.path("questions")) {
            parts.add(q.path("partNumber").asInt());
        }
        assertThat(parts).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7);

        Set<String> privateTexts = loadPrivateTexts(attemptId);
        assertThat(privateTexts).isNotEmpty();
        assertThat(JsonLeakScanner.scan(body, privateTexts)).isEmpty();
    }

    @Test
    void getResponseHasNoPrivateDataInEveryStatus() throws Exception {
        String startBody =
                api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                        .getResponse()
                        .getContentAsString();
        UUID inProgressId = UUID.fromString(mapper.readTree(startBody).path("id").asText());
        Set<String> privateTexts = loadPrivateTexts(inProgressId);

        String getInProgress =
                api.getAttempt(learner, inProgressId).getResponse().getContentAsString();
        assertThat(JsonLeakScanner.scan(getInProgress, privateTexts)).isEmpty();

        assertThat(api.submit(learner, inProgressId).getResponse().getStatus()).isEqualTo(200);
        String getSubmitted =
                api.getAttempt(learner, inProgressId).getResponse().getContentAsString();
        assertThat(mapper.readTree(getSubmitted).path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(JsonLeakScanner.scan(getSubmitted, privateTexts)).isEmpty();

        String abandonedStart =
                api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                        .getResponse()
                        .getContentAsString();
        UUID abandonedId = UUID.fromString(mapper.readTree(abandonedStart).path("id").asText());
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = NOW() WHERE id = ?",
                abandonedId);
        String getAbandoned =
                api.getAttempt(learner, abandonedId).getResponse().getContentAsString();
        assertThat(mapper.readTree(getAbandoned).path("status").asText()).isEqualTo("ABANDONED");
        assertThat(JsonLeakScanner.scan(getAbandoned, loadPrivateTexts(abandonedId))).isEmpty();
    }

    @Test
    void autosaveResponseHasNoPrivateData() throws Exception {
        JsonNode root =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(root.path("id").asText());
        JsonNode firstQ = root.path("questions").get(0);
        UUID snapId = UUID.fromString(firstQ.path("snapshotId").asText());
        UUID optId = UUID.fromString(firstQ.path("options").get(0).path("optionId").asText());

        MvcResult putRes = api.put(learner, attemptId, snapId, optId, 0, UUID.randomUUID());
        assertThat(putRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(
                        JsonLeakScanner.scan(
                                putRes.getResponse().getContentAsString(),
                                loadPrivateTexts(attemptId)))
                .isEmpty();
    }

    @Test
    void labelOnlyBodiesNull() throws Exception {
        JsonNode root =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(root.path("id").asText());

        for (JsonNode q : root.path("questions")) {
            int part = q.path("partNumber").asInt();
            if (part == 1 || part == 2) {
                assertThat(q.path("optionDisplay").asText()).isEqualTo("LABEL_ONLY");
                for (JsonNode o : q.path("options")) {
                    assertThat(o.has("body")).isTrue();
                    assertThat(o.get("body").isNull()).isTrue();
                }
            }
        }

        List<Map<String, Object>> dbRows =
                jdbc.queryForList(
                        "SELECT s.part_number AS part_number,"
                                + " count(*) FILTER (WHERE o.body IS NOT NULL) AS non_null_bodies,"
                                + " count(*) AS total_opts"
                                + " FROM attempt_snapshot_options o"
                                + " JOIN attempt_question_snapshots s ON s.id = o.snapshot_id"
                                + " WHERE s.attempt_id = ? AND s.part_number IN (1, 2)"
                                + " GROUP BY s.part_number, s.id",
                        attemptId);
        assertThat(dbRows).isNotEmpty();
        for (Map<String, Object> row : dbRows) {
            assertThat(((Number) row.get("non_null_bodies")).longValue()).isZero();
            int part = ((Number) row.get("part_number")).intValue();
            long total = ((Number) row.get("total_opts")).longValue();
            assertThat(total).isEqualTo(part == 1 ? 4L : 3L);
        }
    }

    @Test
    void isCorrectNullAfterAutosave() throws Exception {
        JsonNode root =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(root.path("id").asText());
        JsonNode q = root.path("questions").get(0);
        UUID snapId = UUID.fromString(q.path("snapshotId").asText());
        UUID opt1 = UUID.fromString(q.path("options").get(0).path("optionId").asText());
        UUID opt2 = UUID.fromString(q.path("options").get(1).path("optionId").asText());

        assertThat(
                        api.put(learner, attemptId, snapId, opt1, 0, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
        assertThat(
                        api.put(learner, attemptId, snapId, opt2, 1, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
        assertThat(
                        api.put(learner, attemptId, snapId, null, 2, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);

        Integer nonNull =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempt_answers WHERE attempt_id = ? AND is_correct"
                                + " IS NOT NULL",
                        Integer.class,
                        attemptId);
        assertThat(nonNull).isZero();
    }

    @Test
    void noTemplateStrings() throws Exception {
        String body =
                api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                        .getResponse()
                        .getContentAsString();
        assertThat(body).doesNotContain("{{");
    }

    private Set<String> loadPrivateTexts(UUID attemptId) {
        List<String> privGroups =
                jdbc.queryForList(
                        "SELECT private_snapshot::text FROM attempt_group_snapshots WHERE"
                                + " attempt_id = ? AND private_snapshot IS NOT NULL",
                        String.class,
                        attemptId);
        List<String> privQuestions =
                jdbc.queryForList(
                        "SELECT answer_key_snapshot::text FROM attempt_question_snapshots WHERE"
                                + " attempt_id = ?",
                        String.class,
                        attemptId);
        return JsonLeakScanner.extractPrivateStrings(privGroups, privQuestions);
    }
}
