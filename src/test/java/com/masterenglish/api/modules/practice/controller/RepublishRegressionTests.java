package com.masterenglish.api.modules.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestReviewers;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Republishing content through ContentAuthoringService must not change sealed attempts or churn
 * option ids.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RepublishRegressionTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private User learner;
    private User admin;
    private UUID sourceId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        learner = account("republish-learner", (short) 1);
        admin = account("republish-admin", (short) 2);
        sourceId =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Republish test source",
                                "SELF_AUTHORED",
                                null,
                                "Author",
                                "SELF_AUTHORED",
                                null,
                                "Attribution",
                                "Permission",
                                admin.getId())
                        .getId();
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
    void republishingDoesNotChangeASealedAttempt() throws Exception {
        UUID topic = publishTopic();
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        publishViaAuthoring(
                item, "QUESTION", snapshot(topic, "Old prompt", opt1, opt2, opt1, "Why: v1"));

        String started =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(UserPrincipal.create(learner)))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"GRAMMAR_TOPIC\","
                                                        + "\"topicId\":\""
                                                        + topic
                                                        + "\"},\"questionCount\":1}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode startJson = mapper.readTree(started);
        String attemptId = startJson.path("id").asText();
        JsonNode firstQ = startJson.path("questions").get(0);
        String snapshotId = firstQ.path("snapshotId").asText();
        String v1RightSnapshotOptionId = findOptionIdByBody(firstQ.path("options"), "right");

        // Publish v2 via real ContentAuthoringService, changing both prompt and correct option
        publishViaAuthoring(
                item, "QUESTION", snapshot(topic, "New prompt", opt1, opt2, opt2, "Why: v2"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT prompt FROM questions WHERE id = ?", String.class, item))
                .isEqualTo("New prompt");

        mockMvc.perform(
                        get("/api/v1/attempts/{id}", attemptId)
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0].prompt").value("Old prompt"));

        mockMvc.perform(
                        put("/api/v1/attempts/{id}/answers/{sid}", attemptId, snapshotId)
                                .with(user(UserPrincipal.create(learner)))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"selectedOptionId\":\""
                                                + v1RightSnapshotOptionId
                                                + "\",\"expectedVersion\":0}"))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(UserPrincipal.create(learner)))
                                .with(csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        get("/api/v1/attempts/{id}/results", attemptId)
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.correctCount").value(1))
                .andExpect(
                        jsonPath("$.questions[0].review.correctOptionId")
                                .value(v1RightSnapshotOptionId))
                .andExpect(jsonPath("$.questions[0].review.explanation").value("Why: v1"));
    }

    @Test
    void republishingTheSameSnapshotKeepsOptionIds() {
        UUID topic = publishTopic();
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        String snapshot = snapshot(topic, "Stable option ids", opt1, opt2, opt1, "Why: stable");
        publishViaAuthoring(item, "QUESTION", snapshot);
        List<UUID> first = optionIds(item);
        assertThat(first).hasSize(2);

        publishViaAuthoring(item, "QUESTION", snapshot);

        assertThat(optionIds(item)).containsExactlyElementsOf(first);
    }

    @Test
    void fixedPracticeSetWarmStartReflectsRepublishAndArchive() throws Exception {
        UUID q1 = UUID.randomUUID();
        UUID q1OptA = UUID.randomUUID();
        UUID q1OptB = UUID.randomUUID();
        UUID q1OptC = UUID.randomUUID();
        UUID q1OptD = UUID.randomUUID();
        publishViaAuthoring(
                q1,
                "QUESTION",
                part5Snapshot("P5 warm v1", q1OptA, q1OptB, q1OptC, q1OptD, q1OptA, "Why v1"));

        UUID q2 = UUID.randomUUID();
        UUID q2OptA = UUID.randomUUID();
        UUID q2OptB = UUID.randomUUID();
        UUID q2OptC = UUID.randomUUID();
        UUID q2OptD = UUID.randomUUID();
        publishViaAuthoring(
                q2,
                "QUESTION",
                part5Snapshot("P5 warm q2", q2OptA, q2OptB, q2OptC, q2OptD, q2OptB, "Why q2"));

        UUID setId = UUID.randomUUID();
        String setSnapshot =
                mapper.writeValueAsString(
                        Map.of(
                                "category",
                                "TOEIC",
                                "title",
                                "Fixed Warm Cache Set",
                                "selection_mode",
                                "FIXED",
                                "selection_config",
                                Map.of(),
                                "items",
                                List.of(
                                        Map.of("position", 1, "question_id", q1.toString()),
                                        Map.of("position", 2, "question_id", q2.toString()))));
        publishViaAuthoring(setId, "PRACTICE_SET", setSnapshot);

        String setRequest =
                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\"" + setId + "\"}}";

        // 1. Warm start sees v1 content.
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(UserPrincipal.create(learner)))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(setRequest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.questions[0].prompt").value("P5 warm v1"))
                .andExpect(jsonPath("$.questions[1].prompt").value("P5 warm q2"));

        // 2. Republish q1 -> new start sees v2 prompt (never stale cached template/validation).
        publishViaAuthoring(
                q1,
                "QUESTION",
                part5Snapshot("P5 warm v2", q1OptA, q1OptB, q1OptC, q1OptD, q1OptB, "Why v2"));
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(UserPrincipal.create(learner)))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(setRequest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.questions[0].prompt").value("P5 warm v2"));

        // 3. Archive q2 -> new start sees q2 hidden and rejects FIXED set as insufficient.
        authoring.archiveItem(q2, "retired for regression test", admin.getId());
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(UserPrincipal.create(learner)))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(setRequest))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_QUESTIONS"))
                .andExpect(jsonPath("$.requestedCount").value(2))
                .andExpect(jsonPath("$.availableCount").value(1));
    }

    private UUID publishTopic() {
        UUID topic = UUID.randomUUID();
        String topicJson =
                String.format(
                        "{\"slug\":\"republish-%s\",\"name\":\"Republish topic\","
                                + "\"description\":\"Desc\",\"difficulty\":\"BASIC\",\"sort_order\":1}",
                        topic.toString().substring(0, 8));
        publishViaAuthoring(topic, "GRAMMAR_TOPIC", topicJson);
        return topic;
    }

    private void publishViaAuthoring(UUID item, String type, String snapshot) {
        authoring.createItemWithDraft(
                item, type, admin.getId(), null, null, snapshot, "republish", sourceId);
        UUID draftId = revisions.findByContentItemIdOrderByVersionNoDesc(item).getFirst().getId();
        UUID reviewId = authoring.submitForReview(draftId, admin.getId()).getId();
        UUID approvedId =
                authoring.approve(reviewId, TestReviewers.insert(jdbc), "Verified").getId();
        authoring.publish(approvedId, admin.getId());
    }

    private static String findOptionIdByBody(JsonNode options, String expectedBody) {
        for (JsonNode opt : options) {
            if (expectedBody.equals(opt.path("body").asText())) {
                return opt.path("optionId").asText();
            }
        }
        throw new IllegalStateException("Option not found: " + expectedBody);
    }

    private List<UUID> optionIds(UUID question) {
        return jdbc.queryForList(
                "SELECT id FROM question_options WHERE question_id = ? ORDER BY position",
                UUID.class,
                question);
    }

    /** Envelope as content stores a published QUESTION revision (SCHEMA section 4). */
    private String snapshot(
            UUID topic, String prompt, UUID opt1, UUID opt2, UUID correctId, String explanation) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "GRAMMAR");
        data.put("part_number", null);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("prompt", prompt);
        data.put("group", null);
        data.put(
                "options",
                List.of(
                        Map.of("id", opt1.toString(), "position", 1, "body", "right"),
                        Map.of("id", opt2.toString(), "position", 2, "body", "wrong")));
        data.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        data.put("explanation", explanation);
        data.put("materials", List.of());
        data.put("topic_ids", List.of(topic.toString()));
        data.put("word_sense_ids", List.of());
        try {
            return mapper.writeValueAsString(
                    Map.of("schema_version", 1, "content_type", "QUESTION", "data", data));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String part5Snapshot(
            String prompt,
            UUID optA,
            UUID optB,
            UUID optC,
            UUID optD,
            UUID correctId,
            String explanation) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "TOEIC");
        data.put("part_number", 5);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("question_kind", "STANDARD");
        data.put("option_order", "FIXED");
        data.put("prompt", prompt);
        data.put("group", null);
        data.put(
                "options",
                List.of(
                        Map.of("id", optA.toString(), "position", 1, "body", "optA"),
                        Map.of("id", optB.toString(), "position", 2, "body", "optB"),
                        Map.of("id", optC.toString(), "position", 3, "body", "optC"),
                        Map.of("id", optD.toString(), "position", 4, "body", "optD")));
        data.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        data.put("explanation", explanation);
        data.put("materials", List.of());
        data.put("topic_ids", List.of());
        data.put("word_sense_ids", List.of());
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private User account(String prefix, short roleId) {
        User account =
                new User(prefix + "-" + UUID.randomUUID() + "@example.com", "x", "Re", "Publish");
        account.addRole(entityManager.find(Role.class, roleId));
        account.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(account);
    }
}
