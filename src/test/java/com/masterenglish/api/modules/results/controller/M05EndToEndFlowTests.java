package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Full HTTP + PostgreSQL + Spring Modulith async listener end-to-end verification across M05
 * (catalog, start/sealing, media redirect, autosave CAS, submit/grading, results, statistics, and
 * learning mistake_records). Not transactional so async listeners observe real committed state.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class M05EndToEndFlowTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final String SEED_BUCKET = "masterenglish-local-seed";

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @MockitoBean private PronunciationStorage storage;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;
    private UserPrincipal otherLearner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        learner = createUser(learnerRole, "m05-e2e");
        otherLearner = createUser(learnerRole, "m05-other");
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void waitForListeners() {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                count(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " completion_date IS NULL"
                                                        + " AND status <> 'FAILED'")
                                        == 0);
    }

    @Test
    void toeicFixedSetFullLifecycleFromCatalogToMistakeRecords() throws Exception {
        // 1. Catalog listing & detail
        JsonNode catalog =
                read(
                        mockMvc.perform(
                                        get("/api/v1/practice-sets")
                                                .param("category", "TOEIC")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        JsonNode s01Item = findById(catalog.path("items"), S01);
        assertThat(s01Item).isNotNull();
        assertThat(s01Item.path("questionCount").asInt()).isEqualTo(24);
        assertThat(s01Item.path("groupCount").asInt()).isEqualTo(5);

        JsonNode detail =
                read(
                        mockMvc.perform(get("/api/v1/practice-sets/{id}", S01).with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(detail.path("partBreakdown")).hasSize(7);

        // 2. Start & idempotent replay
        String startKey = UUID.randomUUID().toString();
        String startPayload =
                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\"" + S01 + "\"}}";
        String startJson =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", startKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(startPayload))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode started = mapper.readTree(startJson);
        UUID attemptId = UUID.fromString(started.path("id").asText());

        String replayJson =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", startKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(startPayload))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(mapper.readTree(replayJson).path("id").asText()).isEqualTo(attemptId.toString());

        // Verify material bodies, LABEL_ONLY P1/P2 masking, initial savedAnswers, and anti-leak
        assertThat(started.path("groups")).hasSize(5);
        assertThat(started.path("questions")).hasSize(24);
        assertThat(started.path("savedAnswers").size()).isEqualTo(24);
        assertThat(materialBodies(started.path("groups")))
                .isNotEmpty()
                .isEqualTo(sealedGroupPublicBodies(attemptId));
        assertThat(materialBodies(started.path("questions")))
                .isNotEmpty()
                .isEqualTo(sealedQuestionBodies(attemptId));
        started.path("questions")
                .forEach(
                        q -> {
                            int part = q.path("partNumber").asInt();
                            if (part == 1 || part == 2) {
                                assertThat(q.path("optionDisplay").asText())
                                        .isEqualTo("LABEL_ONLY");
                                q.path("options")
                                        .forEach(
                                                opt ->
                                                        assertThat(opt.path("body").isNull())
                                                                .isTrue());
                            }
                            String snapId = q.path("snapshotId").asText();
                            assertThat(
                                            started.path("savedAnswers")
                                                    .path(snapId)
                                                    .path("selectedOptionId")
                                                    .isNull())
                                    .isTrue();
                            assertThat(
                                            started.path("savedAnswers")
                                                    .path(snapId)
                                                    .path("version")
                                                    .asInt())
                                    .isZero();
                        });
        assertNoPrivateLeak(startJson);

        // 3. Media redirect from a real sealed material URL + cross-user 404
        String mediaUrl = firstMediaUrl(started);
        assertThat(mediaUrl).startsWith("/api/v1/attempts/" + attemptId + "/media/");
        URI signed = URI.create("https://r2.example.test/e2e-signed-media");
        when(storage.bucket()).thenReturn(SEED_BUCKET);
        when(storage.signGet(anyString())).thenReturn(signed);

        mockMvc.perform(get(mediaUrl).with(user(learner)))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", signed.toString()))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        mockMvc.perform(get(mediaUrl).with(user(otherLearner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // 4. Autosave CAS, idempotency replay, 409 conflict, null-clear, and missing key 400
        Map<UUID, UUID> correctBySnapshot = correctOptionsBySnapshot(attemptId);
        JsonNode p1Q = findFirstByPart(started.path("questions"), 1);
        JsonNode p5Q = findFirstByPart(started.path("questions"), 5);
        JsonNode wrongQ = findFirstByPart(started.path("questions"), 2);
        JsonNode clearedQ = findFirstByPart(started.path("questions"), 3);

        UUID p1Snap = UUID.fromString(p1Q.path("snapshotId").asText());
        UUID p5Snap = UUID.fromString(p5Q.path("snapshotId").asText());
        UUID wrongSnap = UUID.fromString(wrongQ.path("snapshotId").asText());
        UUID clearedSnap = UUID.fromString(clearedQ.path("snapshotId").asText());

        UUID p1Correct = correctBySnapshot.get(p1Snap);
        UUID p5Correct = correctBySnapshot.get(p5Snap);
        UUID wrongOpt = firstWrongOption(wrongQ, correctBySnapshot.get(wrongSnap));
        UUID clearedOpt =
                UUID.fromString(clearedQ.path("options").get(0).path("optionId").asText());

        putAnswer(attemptId, p1Snap, UUID.randomUUID().toString(), p1Correct, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        putAnswer(attemptId, p5Snap, UUID.randomUUID().toString(), p5Correct, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        String wrongKey = UUID.randomUUID().toString();
        putAnswer(attemptId, wrongSnap, wrongKey, wrongOpt, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        putAnswer(attemptId, wrongSnap, wrongKey, wrongOpt, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        putAnswer(attemptId, wrongSnap, UUID.randomUUID().toString(), wrongOpt, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
                .andExpect(jsonPath("$.currentVersion").value(1))
                .andExpect(jsonPath("$.currentSelectedOptionId").value(wrongOpt.toString()));

        putAnswer(attemptId, clearedSnap, UUID.randomUUID().toString(), clearedOpt, 0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        putAnswer(attemptId, clearedSnap, UUID.randomUUID().toString(), null, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.selectedOptionId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.answeredAt").value(org.hamcrest.Matchers.nullValue()));

        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", attemptId, clearedSnap)
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"expectedVersion\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 5. GET active attempt reflects saved answers & never leaks private fields
        String activeJson =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode active = mapper.readTree(activeJson);
        assertThat(
                        active.path("savedAnswers")
                                .path(p1Snap.toString())
                                .path("selectedOptionId")
                                .asText())
                .isEqualTo(p1Correct.toString());
        assertThat(active.path("savedAnswers").path(clearedSnap.toString()).path("version").asInt())
                .isEqualTo(2);
        assertThat(
                        active.path("savedAnswers")
                                .path(clearedSnap.toString())
                                .path("selectedOptionId")
                                .isNull())
                .isTrue();
        assertNoPrivateLeak(activeJson);

        // 6. Results blocked before submit
        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_NOT_SUBMITTED"))
                .andExpect(jsonPath("$.attemptStatus").value("IN_PROGRESS"));

        // 7. Submit & idempotent second submit
        String submitJson =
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
                        .andExpect(jsonPath("$.result.correctCount").value(2))
                        .andExpect(jsonPath("$.result.wrongCount").value(1))
                        .andExpect(jsonPath("$.result.unansweredCount").value(21))
                        .andExpect(jsonPath("$.result.accuracyPercent").value(8))
                        .andExpect(jsonPath("$.result.listeningCorrect").value(1))
                        .andExpect(jsonPath("$.result.readingCorrect").value(1))
                        .andExpect(jsonPath("$.result.submitReason").value("MANUAL"))
                        .andExpect(jsonPath("$.result.partBreakdown.length()").value(7))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String secondSubmitJson =
                mockMvc.perform(
                                post("/api/v1/attempts/{id}/submit", attemptId)
                                        .with(user(learner))
                                        .with(csrf()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(mapper.readTree(secondSubmitJson)).isEqualTo(mapper.readTree(submitJson));
        assertThat(
                        count(
                                "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ?"
                                        + " AND listener_id = 'learning.mistake-records'",
                                "%" + attemptId + "%"))
                .isEqualTo(1);

        // 8. GET after submit remains read-only active shape without review fields
        String postSubmitGet =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SUBMITTED"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertNoPrivateLeak(postSubmitGet);
        assertThat(postSubmitGet)
                .doesNotContain("\"review\"")
                .doesNotContain("\"reviewMaterials\"")
                .doesNotContain("\"result\"")
                .doesNotContain("\"isCorrect\"");

        // 9. GET /results returns sealed review, transcripts, and matching tally
        String resultsJson =
                mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("SUBMITTED"))
                        .andExpect(jsonPath("$.questions.length()").value(24))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode results = mapper.readTree(resultsJson);
        assertThat(results.path("result")).isEqualTo(mapper.readTree(submitJson).path("result"));
        assertThat(materialBodies(results.path("groups")))
                .isEqualTo(sealedGroupPublicBodies(attemptId));
        List<JsonNode> reviewMaterialBodies = new ArrayList<>();
        results.path("groups")
                .forEach(
                        g ->
                                g.path("reviewMaterials")
                                        .forEach(m -> reviewMaterialBodies.add(m.path("body"))));
        assertThat(reviewMaterialBodies)
                .isNotEmpty()
                .isEqualTo(sealedGroupPrivateBodies(attemptId));

        JsonNode p2Result = findFirstByPart(results.path("questions"), 2);
        assertThat(p2Result.path("review").path("optionTranscripts")).hasSize(3);
        assertThat(p2Result.path("review").path("promptTranscript").isObject()).isTrue();
        assertThat(
                        findBySnapshotId(results.path("questions"), p1Snap)
                                .path("answer")
                                .path("isCorrect")
                                .asBoolean())
                .isTrue();
        assertThat(
                        findBySnapshotId(results.path("questions"), wrongSnap)
                                .path("answer")
                                .path("isCorrect")
                                .asBoolean())
                .isFalse();
        assertThat(
                        findBySnapshotId(results.path("questions"), clearedSnap)
                                .path("answer")
                                .path("selectedOptionId")
                                .isNull())
                .isTrue();

        // 10. Async learning listener populates mistake_records for the 1 wrong + 21 unanswered
        awaitPublicationCompleted(attemptId);
        assertThat(
                        count(
                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id = ?",
                                attemptId))
                .isEqualTo(1);
        List<Map<String, Object>> mistakes =
                jdbc.queryForList(
                        "SELECT question_id, status, wrong_count, source_attempt_id,"
                                + " last_processed_attempt_id FROM mistake_records WHERE user_id = ?",
                        learner.getId());
        UUID p1QuestionId = sourceQuestionId(attemptId, p1Snap);
        UUID p5QuestionId = sourceQuestionId(attemptId, p5Snap);
        assertThat(mistakes)
                .hasSize(22)
                .allSatisfy(
                        row -> {
                            assertThat(row.get("status")).isEqualTo("OPEN");
                            assertThat(row.get("wrong_count")).isEqualTo(1);
                            assertThat(row.get("source_attempt_id")).isEqualTo(attemptId);
                            assertThat(row.get("last_processed_attempt_id")).isEqualTo(attemptId);
                            assertThat(row.get("question_id")).isNotIn(p1QuestionId, p5QuestionId);
                        });
    }

    @Test
    void grammarTopicLifecycleUpdatesStatisticsAndMistakeRecords() throws Exception {
        mockMvc.perform(get("/api/v1/grammar/topics/{id}/exercises", T01).with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topicId").value(T01.toString()))
                .andExpect(
                        jsonPath("$.availableQuestions")
                                .value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));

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
                                                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                                + T01
                                                                + "\"},\"questionCount\":2}"))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.category").value("GRAMMAR"))
                                .andExpect(jsonPath("$.source.type").value("GRAMMAR_TOPIC"))
                                .andExpect(jsonPath("$.source.topicIds[0]").value(T01.toString()))
                                .andExpect(jsonPath("$.totalCount").value(2)));
        UUID attemptId = UUID.fromString(started.path("id").asText());

        Map<UUID, UUID> correctBySnapshot = correctOptionsBySnapshot(attemptId);
        JsonNode q0 = started.path("questions").get(0);
        JsonNode q1 = started.path("questions").get(1);
        UUID q0Snap = UUID.fromString(q0.path("snapshotId").asText());
        UUID q1Snap = UUID.fromString(q1.path("snapshotId").asText());

        putAnswer(attemptId, q0Snap, UUID.randomUUID().toString(), correctBySnapshot.get(q0Snap), 0)
                .andExpect(status().isOk());
        putAnswer(
                        attemptId,
                        q1Snap,
                        UUID.randomUUID().toString(),
                        firstWrongOption(q1, correctBySnapshot.get(q1Snap)),
                        0)
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.totalCount").value(2))
                .andExpect(jsonPath("$.result.correctCount").value(1))
                .andExpect(jsonPath("$.result.wrongCount").value(1))
                .andExpect(jsonPath("$.result.unansweredCount").value(0))
                .andExpect(jsonPath("$.result.accuracyPercent").value(50))
                .andExpect(
                        jsonPath("$.result.listeningCorrect")
                                .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(
                        jsonPath("$.result.readingCorrect")
                                .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.result.partBreakdown").isEmpty());

        mockMvc.perform(
                        get("/api/v1/attempts/statistics/topics")
                                .param("category", "GRAMMAR")
                                .param("view", "allocation")
                                .with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].topicId").value(T01.toString()))
                .andExpect(jsonPath("$[0].attemptCount").value(1))
                .andExpect(jsonPath("$[0].questionCount").value(2))
                .andExpect(jsonPath("$[0].correctCount").value(1))
                .andExpect(jsonPath("$[0].accuracyPercent").value(50))
                .andExpect(jsonPath("$[0].view").value("allocation"));

        awaitPublicationCompleted(attemptId);
        UUID wrongQuestionId = sourceQuestionId(attemptId, q1Snap);
        List<Map<String, Object>> mistakes =
                jdbc.queryForList(
                        "SELECT question_id, status, wrong_count, source_attempt_id"
                                + " FROM mistake_records WHERE user_id = ?",
                        learner.getId());
        assertThat(mistakes).hasSize(1);
        assertThat(mistakes.get(0).get("question_id")).isEqualTo(wrongQuestionId);
        assertThat(mistakes.get(0).get("status")).isEqualTo("OPEN");
        assertThat(mistakes.get(0).get("wrong_count")).isEqualTo(1);
        assertThat(mistakes.get(0).get("source_attempt_id")).isEqualTo(attemptId);
    }

    private ResultActions putAnswer(
            UUID attemptId,
            UUID snapshotId,
            String idempotencyKey,
            UUID selectedOptionId,
            int expectedVersion)
            throws Exception {
        String opt = selectedOptionId == null ? "null" : "\"" + selectedOptionId + "\"";
        String body =
                "{\"selectedOptionId\":" + opt + ",\"expectedVersion\":" + expectedVersion + "}";
        return mockMvc.perform(
                put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                        .with(user(learner))
                        .with(csrf())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private void awaitPublicationCompleted(UUID attemptId) {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                count(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " serialized_event LIKE ?"
                                                        + " AND status = 'COMPLETED'",
                                                "%" + attemptId + "%")
                                        == 1);
    }

    private Map<UUID, UUID> correctOptionsBySnapshot(UUID attemptId) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT id, answer_key_snapshot->>'correct_option_snapshot_id' AS correct_id"
                                + " FROM attempt_question_snapshots WHERE attempt_id = ?",
                        attemptId);
        Map<UUID, UUID> out = new HashMap<>();
        for (Map<String, Object> row : rows) {
            out.put((UUID) row.get("id"), UUID.fromString((String) row.get("correct_id")));
        }
        return out;
    }

    private UUID sourceQuestionId(UUID attemptId, UUID snapshotId) {
        return jdbc.queryForObject(
                "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id = ? AND id = ?",
                UUID.class,
                attemptId,
                snapshotId);
    }

    private List<JsonNode> sealedGroupPublicBodies(UUID attemptId) {
        return parse(
                jdbc.queryForList(
                        "SELECT (m.value->'body')::text FROM attempt_group_snapshots g,"
                                + " jsonb_array_elements(g.public_snapshot->'materials')"
                                + " WITH ORDINALITY m(value, n)"
                                + " WHERE g.attempt_id = ? ORDER BY g.ordinal, m.n",
                        String.class,
                        attemptId));
    }

    private List<JsonNode> sealedGroupPrivateBodies(UUID attemptId) {
        return parse(
                jdbc.queryForList(
                        "SELECT (m.value->'body')::text FROM attempt_group_snapshots g,"
                                + " jsonb_array_elements(g.private_snapshot->'materials')"
                                + " WITH ORDINALITY m(value, n)"
                                + " WHERE g.attempt_id = ? AND g.private_snapshot IS NOT NULL"
                                + " ORDER BY g.ordinal, m.n",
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

    private static List<JsonNode> materialBodies(JsonNode owners) {
        List<JsonNode> out = new ArrayList<>();
        owners.forEach(owner -> owner.path("materials").forEach(m -> out.add(m.path("body"))));
        return out;
    }

    private static String firstMediaUrl(JsonNode attempt) {
        for (JsonNode q : attempt.path("questions")) {
            for (JsonNode m : q.path("materials")) {
                if (m.hasNonNull("mediaUrl")) {
                    return m.path("mediaUrl").asText();
                }
            }
        }
        for (JsonNode g : attempt.path("groups")) {
            for (JsonNode m : g.path("materials")) {
                if (m.hasNonNull("mediaUrl")) {
                    return m.path("mediaUrl").asText();
                }
            }
        }
        throw new AssertionError("No mediaUrl found in started attempt");
    }

    private static UUID firstWrongOption(JsonNode question, UUID correctOptionId) {
        for (JsonNode opt : question.path("options")) {
            UUID id = UUID.fromString(opt.path("optionId").asText());
            if (!id.equals(correctOptionId)) {
                return id;
            }
        }
        throw new AssertionError("No wrong option found");
    }

    private static JsonNode findFirstByPart(JsonNode questions, int partNumber) {
        for (JsonNode q : questions) {
            if (q.path("partNumber").asInt(-1) == partNumber) {
                return q;
            }
        }
        throw new AssertionError("Missing question for part " + partNumber);
    }

    private static JsonNode findBySnapshotId(JsonNode questions, UUID snapshotId) {
        for (JsonNode q : questions) {
            if (snapshotId.toString().equals(q.path("snapshotId").asText())) {
                return q;
            }
        }
        throw new AssertionError("Missing question snapshot " + snapshotId);
    }

    private static JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode item : items) {
            if (id.toString().equals(item.path("id").asText())) {
                return item;
            }
        }
        return null;
    }

    private static void assertNoPrivateLeak(String json) {
        assertThat(json)
                .doesNotContain("correctOptionId")
                .doesNotContain("correct_option_snapshot_id")
                .doesNotContain("correctOptionOrdinal")
                .doesNotContain("correct_option_ordinal")
                .doesNotContain("\"explanation\"")
                .doesNotContain("\"evidence\"")
                .doesNotContain("optionTranscripts")
                .doesNotContain("option_transcripts")
                .doesNotContain("promptTranscript")
                .doesNotContain("prompt_transcript")
                .doesNotContain("reviewMaterials")
                .doesNotContain("private_snapshot")
                .doesNotContain("answer_key_snapshot")
                .doesNotContain("\"meta\"")
                .doesNotContain("sourceOptionId")
                .doesNotContain("source_option_id");
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private UserPrincipal createUser(Role learnerRole, String prefix) {
        User u =
                new User(
                        prefix
                                + "-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Flow",
                        "Learner");
        u.addRole(learnerRole);
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        return UserPrincipal.create(u);
    }
}
