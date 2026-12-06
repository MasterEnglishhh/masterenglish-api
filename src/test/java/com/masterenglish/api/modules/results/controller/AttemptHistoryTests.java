package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestReviewers;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttemptHistoryTests {

    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;
    private UserPrincipal otherLearner;
    private UserPrincipal adminOnly;
    private UUID authorId;
    private UUID sourceId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        learner = createUser("hist-learner", (short) 1);
        otherLearner = createUser("hist-other", (short) 1);
        adminOnly = createUser("hist-admin", (short) 2);
        authorId = adminOnly.getId();
        sourceId =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "History source",
                                "SELF_AUTHORED",
                                null,
                                "History author",
                                "SELF_AUTHORED",
                                null,
                                "Attribution",
                                "Granted",
                                authorId)
                        .getId();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void waitForAsyncListeners() {
        await().atMost(Duration.ofSeconds(5))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication"
                                                        + " WHERE completion_date IS NULL AND status <> 'FAILED'",
                                                Integer.class)
                                        == 0);
    }

    @Test
    void m06TopicViewsUseFrozenLabelsAndVocabularyHasAnUnclassifiedBucket() throws Exception {
        UUID a = publishTopic(), b = publishTopic();
        UUID question = publishQuestion(List.of(a, b));
        JsonNode started = startGrammarTopic(learner, a, 1);
        UUID id = UUID.fromString(started.path("id").asText());
        submit(learner, id);
        JsonNode overview =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/overview")
                                                .param("category", "GRAMMAR")
                                                .param("topicId", b.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(overview.path("totals").path("questionCount").asInt()).isZero();
        JsonNode multi =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/topics")
                                                .param("category", "GRAMMAR")
                                                .param("view", "multi_label")
                                                .param("topicId", b.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(multi).hasSize(1);
        assertThat(multi.get(0).path("questionCount").asInt()).isEqualTo(1);
        JsonNode membershipHistory =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts")
                                                .param("topicId", b.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(membershipHistory.path("totalItems").asInt()).isEqualTo(1);
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                id)
                                        == 1);
        JsonNode membershipMistakes =
                read(
                        mockMvc.perform(
                                        get("/api/v1/learning/mistakes")
                                                .param("topicId", b.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(membershipMistakes.path("totalItems").asInt()).isEqualTo(1);
        jdbc.update("DELETE FROM question_topics WHERE question_id=? AND topic_id=?", question, b);
        JsonNode unchanged =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/topics")
                                                .param("category", "GRAMMAR")
                                                .param("view", "multi_label")
                                                .param("topicId", b.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(unchanged).isEqualTo(multi);
        JsonNode vocabulary = startPracticeSet(learner, S02);
        submit(learner, UUID.fromString(vocabulary.path("id").asText()));
        JsonNode unclassified =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/topics")
                                                .param("category", "VOCABULARY")
                                                .param("view", "allocation")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(unclassified).hasSize(1);
        assertThat(unclassified.get(0).path("topicId").isNull()).isTrue();
        assertThat(unclassified.get(0).path("unclassified").asBoolean()).isTrue();
    }

    @Test
    void m06LateTimeLimitUsesDeadlineForHistoryAndReports() throws Exception {
        JsonNode started = startPracticeSet(learner, S01);
        UUID id = UUID.fromString(started.path("id").asText());
        java.time.LocalDate day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(4);
        Instant deadline = day.atTime(12, 0).toInstant(java.time.ZoneOffset.UTC);
        jdbc.update(
                "UPDATE attempts SET started_at=?,deadline_at=?,time_limit_seconds=60 WHERE id=?",
                Timestamp.from(deadline.minusSeconds(60)),
                Timestamp.from(deadline),
                id);
        mockMvc.perform(get("/api/v1/attempts/" + id).with(user(learner)))
                .andExpect(status().isOk());
        JsonNode report =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/overview")
                                                .param("from", day.toString())
                                                .param("to", day.toString())
                                                .param("timezone", "UTC")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(report.path("totals").path("questionCount").asInt())
                .isEqualTo(started.path("totalCount").asInt());
        JsonNode history =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts")
                                                .param("from", day.toString())
                                                .param("to", day.toString())
                                                .param("timezone", "UTC")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(history.path("totalItems").asInt()).isEqualTo(1);
        assertThat(history.path("items").get(0).path("effectiveFinishedAt").asText())
                .isEqualTo(deadline.toString());
    }

    @Test
    void m06RejectsIncompleteDateRangeAndFiltersWholeAttemptsByPart() throws Exception {
        mockMvc.perform(get("/api/v1/attempts").param("from", "2026-11-01").with(user(learner)))
                .andExpect(status().isBadRequest());
        JsonNode started = startPracticeSet(learner, S01);
        UUID id = UUID.fromString(started.path("id").asText());
        submit(learner, id);
        JsonNode result =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts")
                                                .param("partNumber", "5")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(result.path("totalItems").asInt()).isEqualTo(1);
        assertThat(result.path("items").get(0).path("partNumbers").toString()).contains("5");
        JsonNode empty =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts")
                                                .param("topicId", UUID.randomUUID().toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(empty.path("totalItems").asInt()).isZero();
    }

    @Test
    void m06ReportsOnlyCommittedSubmittedSnapshots() throws Exception {
        JsonNode started = startPracticeSet(learner, S01);
        UUID id = UUID.fromString(started.path("id").asText());
        answerCorrect(learner, id, started.path("questions").get(0));
        submit(learner, id);
        JsonNode report =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/overview")
                                                .param("timezone", "UTC")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(report.path("totals").path("questionCount").asInt())
                .isEqualTo(started.path("totalCount").asInt());
        assertThat(report.path("totals").path("correctCount").asInt()).isEqualTo(1);
        assertThat(report.path("totals").path("wrongCount").asInt()).isZero();
        assertThat(report.path("totals").path("unansweredCount").asInt())
                .isEqualTo(started.path("totalCount").asInt() - 1);
        JsonNode parts =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/parts")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(parts.path("items")).hasSize(7);
        JsonNode trend =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts/statistics/trends")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(trend.path("points")).hasSize(30);
    }

    @Test
    void attemptHistorySupportsFilteringPaginationAndOwnershipIsolation() throws Exception {
        UUID topicB = publishTopic();
        publishQuestion(topicB);

        // Learner: 1 submitted GRAMMAR_TOPIC (2/3 -> 67%), 1 submitted TOEIC PRACTICE_SET (score =
        // null), 1 open MIXED_GRAMMAR
        JsonNode grammarStart = startGrammarTopic(learner, T01, 3);
        UUID grammarId = UUID.fromString(grammarStart.path("id").asText());
        answerCorrect(learner, grammarId, grammarStart.path("questions").get(0));
        answerCorrect(learner, grammarId, grammarStart.path("questions").get(1));
        submit(learner, grammarId);

        JsonNode toeicStart = startPracticeSet(learner, S01);
        UUID toeicId = UUID.fromString(toeicStart.path("id").asText());
        answerCorrect(learner, toeicId, toeicStart.path("questions").get(0));
        submit(learner, toeicId);

        JsonNode mixedStart = startMixed(learner, List.of(T01, topicB), 2);
        UUID mixedId = UUID.fromString(mixedStart.path("id").asText());

        // Other learner: 1 submitted VOCABULARY PRACTICE_SET (must stay isolated from learner)
        JsonNode otherStart = startPracticeSet(otherLearner, S02);
        UUID otherId = UUID.fromString(otherStart.path("id").asText());
        submit(otherLearner, otherId);

        mockMvc.perform(get("/api/v1/attempts")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/attempts").with(user(adminOnly)))
                .andExpect(status().isForbidden());

        String badStatusBody =
                mockMvc.perform(get("/api/v1/attempts?status=BAD_STATUS_INPUT").with(user(learner)))
                        .andExpect(status().isBadRequest())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(badStatusBody).doesNotContain("BAD_STATUS_INPUT");

        JsonNode page0 =
                read(
                        mockMvc.perform(get("/api/v1/attempts?page=0&size=2").with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(page0.path("totalItems").asLong()).isEqualTo(3L);
        assertThat(page0.path("hasNext").asBoolean()).isTrue();

        JsonNode page1 =
                read(
                        mockMvc.perform(get("/api/v1/attempts?page=1&size=2").with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(page1.path("totalItems").asLong()).isEqualTo(3L);
        assertThat(page1.path("hasNext").asBoolean()).isFalse();
        assertThat(
                        List.of(
                                page0.path("items").get(0).path("id").asText(),
                                page0.path("items").get(1).path("id").asText(),
                                page1.path("items").get(0).path("id").asText()))
                .containsExactlyInAnyOrder(
                        grammarId.toString(), toeicId.toString(), mixedId.toString());

        JsonNode toeicOnly =
                read(
                        mockMvc.perform(get("/api/v1/attempts?category=TOEIC").with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(toeicOnly.path("totalItems").asLong()).isEqualTo(1L);
        JsonNode toeicItem = toeicOnly.path("items").get(0);
        assertThat(toeicItem.path("id").asText()).isEqualTo(toeicId.toString());
        assertThat(toeicItem.path("sourceSetId").asText()).isEqualTo(S01.toString());
        assertThat(toeicItem.path("correctCount").asInt()).isEqualTo(1);
        assertThat(toeicItem.path("score").isNull()).isTrue();

        JsonNode submittedGrammar =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts?status=SUBMITTED&category=GRAMMAR")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(submittedGrammar.path("totalItems").asLong()).isEqualTo(1L);
        JsonNode grammarItem = submittedGrammar.path("items").get(0);
        assertThat(grammarItem.path("id").asText()).isEqualTo(grammarId.toString());
        assertThat(grammarItem.path("score").asInt()).isEqualTo(67);
        assertThat(grammarItem.path("topicIds").get(0).asText()).isEqualTo(T01.toString());

        JsonNode mixedOnly =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts?sourceType=MIXED_GRAMMAR")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(mixedOnly.path("totalItems").asLong()).isEqualTo(1L);
        assertThat(mixedOnly.path("items").get(0).path("topicIds")).hasSize(2);
    }

    @Test
    void attemptHistorySupportsMixedChronologicalOrderingAndCombinedFilters() throws Exception {
        UUID topicB = publishTopic();
        publishQuestion(topicB);

        UUID oldestOpen = UUID.fromString(startGrammarTopic(learner, T01, 1).path("id").asText());
        UUID middleSubmitted =
                UUID.fromString(startMixed(learner, List.of(T01, topicB), 2).path("id").asText());
        submit(learner, middleSubmitted);
        UUID newestOpen =
                UUID.fromString(startMixed(learner, List.of(T01, topicB), 2).path("id").asText());
        UUID abandonedVocab = UUID.fromString(startPracticeSet(learner, S02).path("id").asText());

        Instant now = Instant.now();
        jdbc.update(
                "UPDATE attempts SET started_at = ?, submitted_at = NULL WHERE id = ?",
                Timestamp.from(now.minusSeconds(300)),
                oldestOpen);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, submitted_at = ?, effective_finished_at = ? WHERE id = ?",
                Timestamp.from(now.minusSeconds(400)),
                Timestamp.from(now.minusSeconds(200)),
                Timestamp.from(now.minusSeconds(200)),
                middleSubmitted);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, submitted_at = NULL WHERE id = ?",
                Timestamp.from(now.minusSeconds(100)),
                newestOpen);
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = ?,"
                        + " started_at = ?, submitted_at = NULL WHERE id = ?",
                Timestamp.from(now.minusSeconds(50)),
                Timestamp.from(now.minusSeconds(500)),
                abandonedVocab);

        JsonNode all =
                read(
                        mockMvc.perform(get("/api/v1/attempts").with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(all.path("totalItems").asLong()).isEqualTo(4L);
        assertThat(
                        List.of(
                                all.path("items").get(0).path("id").asText(),
                                all.path("items").get(1).path("id").asText(),
                                all.path("items").get(2).path("id").asText(),
                                all.path("items").get(3).path("id").asText()))
                .containsExactly(
                        newestOpen.toString(),
                        middleSubmitted.toString(),
                        oldestOpen.toString(),
                        abandonedVocab.toString());

        JsonNode submittedMixed =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts?status=SUBMITTED&sourceType=MIXED_GRAMMAR")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(submittedMixed.path("totalItems").asLong()).isEqualTo(1L);
        assertThat(submittedMixed.path("items").get(0).path("id").asText())
                .isEqualTo(middleSubmitted.toString());

        JsonNode abandoned =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts?status=ABANDONED&category=VOCABULARY")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(abandoned.path("totalItems").asLong()).isEqualTo(1L);
        assertThat(abandoned.path("items").get(0).path("id").asText())
                .isEqualTo(abandonedVocab.toString());
        assertThat(abandoned.path("items").get(0).path("sourceSetId").asText())
                .isEqualTo(S02.toString());

        JsonNode submittedTopic =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts?status=SUBMITTED&sourceType=GRAMMAR_TOPIC")
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(submittedTopic.path("totalItems").asLong()).isEqualTo(0L);
        assertThat(submittedTopic.path("items")).isEmpty();
    }

    @Test
    void filtersStrictlyBySourceSetIdAndIncludesExamModeAndToeicSplitCounts() throws Exception {
        JsonNode examStart =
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
                                                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                                + S01
                                                                + "\"},\"mode\":\"EXAM\"}"))
                                .andExpect(status().isCreated()));
        UUID examAttemptId = UUID.fromString(examStart.path("id").asText());
        // Answer Part 1 (listening) and Part 5 (reading) correctly
        answerCorrect(learner, examAttemptId, examStart.path("questions").get(0));
        for (JsonNode q : examStart.path("questions")) {
            if (q.path("partNumber").asInt() == 5) {
                answerCorrect(learner, examAttemptId, q);
                break;
            }
        }
        submit(learner, examAttemptId);

        // Also start a different practice set (S02) to verify strict sourceSetId filtering
        startPracticeSet(learner, S02);

        JsonNode filtered =
                read(
                        mockMvc.perform(
                                        get("/api/v1/attempts")
                                                .param("sourceSetId", S01.toString())
                                                .with(user(learner)))
                                .andExpect(status().isOk()));
        assertThat(filtered.path("totalItems").asLong()).isEqualTo(1L);
        JsonNode item = filtered.path("items").get(0);
        assertThat(item.path("id").asText()).isEqualTo(examAttemptId.toString());
        assertThat(item.path("sourceSetId").asText()).isEqualTo(S01.toString());
        assertThat(item.path("attemptMode").asText()).isEqualTo("EXAM");
        assertThat(item.path("listeningCorrect").asInt()).isEqualTo(1);
        assertThat(item.path("readingCorrect").asInt()).isEqualTo(1);
        assertThat(item.path("partNumbers")).hasSize(7);
    }

    private JsonNode startGrammarTopic(UserPrincipal actor, UUID topicId, int count)
            throws Exception {
        return read(
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(actor))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                        + topicId
                                                        + "\"},\"questionCount\":"
                                                        + count
                                                        + "}"))
                        .andExpect(status().isCreated()));
    }

    private JsonNode startMixed(UserPrincipal actor, List<UUID> topicIds, int count)
            throws Exception {
        String payload =
                mapper.writeValueAsString(
                        Map.of(
                                "source",
                                Map.of(
                                        "type",
                                        "MIXED_GRAMMAR",
                                        "topicIds",
                                        topicIds.stream().map(UUID::toString).toList()),
                                "questionCount",
                                count));
        return read(
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(actor))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(payload))
                        .andExpect(status().isCreated()));
    }

    private JsonNode startPracticeSet(UserPrincipal actor, UUID practiceSetId) throws Exception {
        return read(
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(actor))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + practiceSetId
                                                        + "\"}}"))
                        .andExpect(status().isCreated()));
    }

    private void answerCorrect(UserPrincipal actor, UUID attemptId, JsonNode qNode)
            throws Exception {
        UUID snapId = UUID.fromString(qNode.path("snapshotId").asText());
        String correctOpt =
                jdbc.queryForObject(
                        "SELECT answer_key_snapshot->>'correct_option_snapshot_id'"
                                + " FROM attempt_question_snapshots WHERE id = ?",
                        String.class,
                        snapId);
        mockMvc.perform(
                        put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapId)
                                .with(user(actor))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"selectedOptionId\":\""
                                                + correctOpt
                                                + "\",\"expectedVersion\":0}"))
                .andExpect(status().isOk());
    }

    private void submit(UserPrincipal actor, UUID attemptId) throws Exception {
        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(actor))
                                .with(csrf()))
                .andExpect(status().isOk());
    }

    private UUID publishTopic() {
        UUID item = UUID.randomUUID();
        String json =
                "{\"slug\":\"hist-topic-"
                        + item.toString().substring(0, 8)
                        + "\",\"name\":\"History Topic\",\"description\":\"Desc\","
                        + "\"difficulty\":\"BASIC\",\"sort_order\":910}";
        authoring.createItemWithDraft(
                item, "GRAMMAR_TOPIC", authorId, null, null, json, "draft", sourceId);
        UUID revId = revisions.findByContentItemIdOrderByVersionNoDesc(item).get(0).getId();
        authoring.submitForReview(revId, authorId);
        authoring.approve(revId, TestReviewers.insert(jdbc), "ok");
        authoring.publish(revId, authorId);
        return item;
    }

    private UUID publishQuestion(UUID topicId) throws Exception {
        return publishQuestion(List.of(topicId));
    }

    private UUID publishQuestion(List<UUID> topicIds) throws Exception {
        UUID item = UUID.randomUUID();
        UUID right = UUID.randomUUID();
        UUID wrong = UUID.randomUUID();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "GRAMMAR");
        data.put("part_number", null);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "EASY");
        data.put("prompt", "Mixed history question");
        data.put("group", null);
        data.put(
                "options",
                List.of(
                        Map.of("id", right.toString(), "position", 1, "body", "right"),
                        Map.of("id", wrong.toString(), "position", 2, "body", "wrong")));
        data.put("answer_key", Map.of("correctOptionId", right.toString()));
        data.put("explanation", "Explanation.");
        data.put("materials", List.of());
        data.put("topic_ids", topicIds.stream().map(UUID::toString).toList());
        data.put("word_sense_ids", List.of());
        authoring.createItemWithDraft(
                item,
                "QUESTION",
                authorId,
                null,
                null,
                mapper.writeValueAsString(data),
                "draft",
                sourceId);
        UUID revId = revisions.findByContentItemIdOrderByVersionNoDesc(item).get(0).getId();
        authoring.submitForReview(revId, authorId);
        authoring.approve(revId, TestReviewers.insert(jdbc), "ok");
        authoring.publish(revId, authorId);
        return item;
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private UserPrincipal createUser(String prefix, short roleId) {
        User u =
                new User(
                        prefix
                                + "-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "History",
                        "User");
        u.addRole(entityManager.find(Role.class, roleId));
        u.markEmailVerified(Instant.now());
        return UserPrincipal.create(userRepository.saveAndFlush(u));
    }
}
