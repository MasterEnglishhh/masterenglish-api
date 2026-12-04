package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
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
 * End-to-end CMS authoring & publication tests for TOEIC (QUESTION_GROUP, standalone & grouped
 * QUESTIONs, PRACTICE_SET), VOCABULARY LISTEN_AND_CHOOSE, revision_media_refs capture, and full
 * attempt lifecycle on newly published content.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ToeicContentPublicationIntegrationTests {

    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UUID authorId;
    private UserPrincipal learner;
    private UUID sourceId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User author = createUser("toeic-author", (short) 2);
        authorId = author.getId();
        learner = UserPrincipal.create(createUser("toeic-learner", (short) 1));
        sourceId =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "TOEIC CMS Test Source",
                                "SELF_AUTHORED",
                                null,
                                "Editorial Team",
                                "SELF_AUTHORED",
                                null,
                                "Self-authored",
                                "Permission granted",
                                authorId)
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
    void publishesToeicUnitsVocabularyAndPracticeSetAndCompletesAttemptOverHttp() throws Exception {
        UUID imgId = insertReadyMedia("IMAGE", "image/jpeg", 42_000L, null, 800, 600);
        UUID p1AudioId = insertReadyMedia("AUDIO", "audio/mpeg", 140_000L, 18_000, null, null);
        UUID p3AudioId = insertReadyMedia("AUDIO", "audio/mpeg", 240_000L, 42_000, null, null);
        UUID vocabAudioId = insertReadyMedia("AUDIO", "audio/mpeg", 32_000L, 2_500, null, null);

        // 1. Publish WORD so word_sense_id resolves
        UUID wordId = UUID.randomUUID();
        UUID senseId = UUID.randomUUID();
        publish(
                "WORD",
                wordId,
                Map.of(
                        "lemma",
                        "itinerary-" + shortHex(),
                        "language_code",
                        "en",
                        "ipa",
                        "/aɪˈtɪnəreri/",
                        "senses",
                        List.of(
                                Map.of(
                                        "id",
                                        senseId.toString(),
                                        "sense_no",
                                        1,
                                        "part_of_speech",
                                        "NOUN",
                                        "cefr_level",
                                        "B2",
                                        "meaning_vi",
                                        "lich trinh"))));

        // 2. Publish QUESTION_GROUP (Part 3 CONVERSATION)
        UUID groupId = UUID.randomUUID();
        UUID groupRevId =
                publish(
                        "QUESTION_GROUP",
                        groupId,
                        Map.of(
                                "category",
                                "TOEIC",
                                "part_number",
                                3,
                                "group_type",
                                "CONVERSATION",
                                "title",
                                "CMS P3 Room Reservation",
                                "materials",
                                List.of(
                                        Map.of(
                                                "material_key",
                                                "audio",
                                                "material_type",
                                                "AUDIO",
                                                "visibility",
                                                "BEFORE_SUBMIT",
                                                "position",
                                                1,
                                                "media_asset_id",
                                                p3AudioId.toString(),
                                                "body",
                                                Map.of("duration_seconds", 42)),
                                        Map.of(
                                                "material_key",
                                                "rooms",
                                                "material_type",
                                                "TABLE",
                                                "visibility",
                                                "BEFORE_SUBMIT",
                                                "position",
                                                2,
                                                "body",
                                                Map.of(
                                                        "title",
                                                        "Conference Rooms",
                                                        "headers",
                                                        List.of("Room", "Capacity"),
                                                        "rows",
                                                        List.of(
                                                                List.of("Room A", "12"),
                                                                List.of("Room B", "24")))),
                                        Map.of(
                                                "material_key",
                                                "transcript",
                                                "material_type",
                                                "TRANSCRIPT",
                                                "visibility",
                                                "AFTER_SUBMIT",
                                                "position",
                                                3,
                                                "body",
                                                Map.of(
                                                        "segments",
                                                        List.of(
                                                                Map.of(
                                                                        "type",
                                                                        "speech",
                                                                        "speaker",
                                                                        "W-Am",
                                                                        "text",
                                                                        "Can we book Room B?"),
                                                                Map.of(
                                                                        "type",
                                                                        "speech",
                                                                        "speaker",
                                                                        "M-Cn",
                                                                        "text",
                                                                        "Yes, it seats twenty-four.")))))));

        assertThat(count("question_groups", "id", groupId)).isEqualTo(1);
        assertThat(count("group_materials", "group_id", groupId)).isEqualTo(3);
        assertThat(count("revision_media_refs", "revision_id", groupRevId)).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT visibility FROM group_materials WHERE group_id = ? AND"
                                        + " document_key = 'transcript'",
                                String.class,
                                groupId))
                .isEqualTo("AFTER_SUBMIT");

        // 3. Publish 3 grouped Part 3 QUESTIONs
        for (int pos = 1; pos <= 3; pos++) {
            UUID qId = UUID.randomUUID();
            UUID optCorrect = UUID.randomUUID();
            Map<String, Object> qData = new LinkedHashMap<>();
            qData.put("category", "TOEIC");
            qData.put("part_number", 3);
            qData.put("question_type_code", "SINGLE_CHOICE");
            qData.put("practice_mode", "STANDARD");
            qData.put("difficulty", "MEDIUM");
            qData.put("question_kind", pos == 1 ? "GRAPHIC" : "STANDARD");
            qData.put("option_order", "FIXED");
            qData.put("prompt", "Part 3 question " + pos + "?");
            qData.put("group", Map.of("group_id", groupId.toString(), "group_position", pos));
            qData.put(
                    "options",
                    List.of(
                            opt(optCorrect, 1, "Room B", null),
                            opt(UUID.randomUUID(), 2, "Room A", null),
                            opt(UUID.randomUUID(), 3, "Lobby", null),
                            opt(UUID.randomUUID(), 4, "Cafe", null)));
            qData.put("answer_key", Map.of("correctOptionId", optCorrect.toString()));
            qData.put("explanation", "Room B seats 24 people.");
            qData.put("refs", pos == 1 ? List.of(Map.of("material_key", "rooms")) : List.of());
            qData.put("evidence", List.of(Map.of("material_key", "transcript")));
            qData.put("materials", List.of());
            qData.put("topic_ids", List.of());
            qData.put("word_sense_ids", List.of());
            publish("QUESTION", qId, qData);
        }

        // 4. Publish 1 standalone Part 1 QUESTION (IMAGE + AUDIO -> 2 revision_media_refs)
        UUID p1Id = UUID.randomUUID();
        UUID p1Correct = UUID.randomUUID();
        Map<String, Object> p1Data = new LinkedHashMap<>();
        p1Data.put("category", "TOEIC");
        p1Data.put("part_number", 1);
        p1Data.put("question_type_code", "SINGLE_CHOICE");
        p1Data.put("practice_mode", "STANDARD");
        p1Data.put("difficulty", "EASY");
        p1Data.put("question_kind", "STANDARD");
        p1Data.put("option_order", "FIXED");
        p1Data.put("prompt", null);
        p1Data.put("group", null);
        p1Data.put(
                "options",
                List.of(
                        opt(p1Correct, 1, "She is typing.", "W-Am"),
                        opt(UUID.randomUUID(), 2, "She is walking.", "W-Am"),
                        opt(UUID.randomUUID(), 3, "She is driving.", "W-Am"),
                        opt(UUID.randomUUID(), 4, "She is sleeping.", "W-Am")));
        p1Data.put("answer_key", Map.of("correctOptionId", p1Correct.toString()));
        p1Data.put("explanation", "Option A describes the photo.");
        p1Data.put(
                "materials",
                List.of(
                        Map.of(
                                "material_key",
                                "photo",
                                "material_type",
                                "IMAGE",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                1,
                                "media_asset_id",
                                imgId.toString(),
                                "body",
                                Map.of("alt_text", "Office desk")),
                        Map.of(
                                "material_key",
                                "audio",
                                "material_type",
                                "AUDIO",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                2,
                                "media_asset_id",
                                p1AudioId.toString(),
                                "body",
                                Map.of("duration_seconds", 18))));
        p1Data.put("topic_ids", List.of());
        p1Data.put("word_sense_ids", List.of());
        UUID p1RevId = publish("QUESTION", p1Id, p1Data);
        assertThat(count("question_materials", "question_id", p1Id)).isEqualTo(2);
        assertThat(count("revision_media_refs", "revision_id", p1RevId)).isEqualTo(2);

        // 5. Publish 1 standalone Part 5 QUESTION
        UUID p5Id = UUID.randomUUID();
        UUID p5Correct = UUID.randomUUID();
        Map<String, Object> p5Data = new LinkedHashMap<>();
        p5Data.put("category", "TOEIC");
        p5Data.put("part_number", 5);
        p5Data.put("question_type_code", "SINGLE_CHOICE");
        p5Data.put("practice_mode", "STANDARD");
        p5Data.put("difficulty", "MEDIUM");
        p5Data.put("question_kind", "STANDARD");
        p5Data.put("option_order", "FIXED");
        p5Data.put("prompt", "The revised schedule ___ approved yesterday.");
        p5Data.put("group", null);
        p5Data.put(
                "options",
                List.of(
                        opt(UUID.randomUUID(), 1, "are", null),
                        opt(p5Correct, 2, "was", null),
                        opt(UUID.randomUUID(), 3, "were", null),
                        opt(UUID.randomUUID(), 4, "be", null)));
        p5Data.put("answer_key", Map.of("correctOptionId", p5Correct.toString()));
        p5Data.put("explanation", "Singular subject takes singular past tense.");
        p5Data.put("materials", List.of());
        p5Data.put("topic_ids", List.of());
        p5Data.put("word_sense_ids", List.of());
        publish("QUESTION", p5Id, p5Data);

        // 6. Publish 1 VOCABULARY LISTEN_AND_CHOOSE QUESTION
        UUID vocabQId = UUID.randomUUID();
        UUID vocabCorrect = UUID.randomUUID();
        Map<String, Object> vocabData = new LinkedHashMap<>();
        vocabData.put("category", "VOCABULARY");
        vocabData.put("part_number", null);
        vocabData.put("question_type_code", "SINGLE_CHOICE");
        vocabData.put("practice_mode", "LISTEN_AND_CHOOSE");
        vocabData.put("difficulty", "EASY");
        vocabData.put("option_order", "SHUFFLED");
        vocabData.put("prompt", null);
        vocabData.put("group", null);
        vocabData.put(
                "options",
                List.of(
                        opt(vocabCorrect, 1, "itinerary", null),
                        opt(UUID.randomUUID(), 2, "inventory", null)));
        vocabData.put("answer_key", Map.of("correctOptionId", vocabCorrect.toString()));
        vocabData.put("explanation", "Pronunciation matches itinerary.");
        vocabData.put(
                "materials",
                List.of(
                        Map.of(
                                "material_key",
                                "audio",
                                "material_type",
                                "AUDIO",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                1,
                                "media_asset_id",
                                vocabAudioId.toString(),
                                "body",
                                Map.of("duration_seconds", 3))));
        vocabData.put("topic_ids", List.of());
        vocabData.put("word_sense_ids", List.of(senseId.toString()));
        UUID vocabRevId = publish("QUESTION", vocabQId, vocabData);
        assertThat(count("question_words", "question_id", vocabQId)).isEqualTo(1);
        assertThat(count("revision_media_refs", "revision_id", vocabRevId)).isEqualTo(1);

        // 7. Publish FIXED TOEIC PRACTICE_SET combining Part 1 + Part 3 group + Part 5
        UUID setId = UUID.randomUUID();
        publish(
                "PRACTICE_SET",
                setId,
                Map.of(
                        "category",
                        "TOEIC",
                        "title",
                        "CMS Published TOEIC Set",
                        "description",
                        "Mini TOEIC set published end-to-end via CMS",
                        "difficulty",
                        "MEDIUM",
                        "selection_mode",
                        "FIXED",
                        "selection_config",
                        Map.of(),
                        "time_limit_seconds",
                        600,
                        "items",
                        List.of(
                                Map.of("position", 1, "question_id", p1Id.toString()),
                                Map.of("position", 2, "group_id", groupId.toString()),
                                Map.of("position", 3, "question_id", p5Id.toString()))));

        assertThat(count("practice_sets", "id", setId)).isEqualTo(1);
        assertThat(count("set_items", "set_id", setId)).isEqualTo(3);

        // 8. Execute complete learner HTTP flow on the newly published PRACTICE_SET
        String startedBody =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\","
                                                        + "\"practiceSetId\":\""
                                                        + setId
                                                        + "\"}}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.category").value("TOEIC"))
                        .andExpect(jsonPath("$.totalCount").value(5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode started = mapper.readTree(startedBody);
        UUID attemptId = UUID.fromString(started.path("id").asText());
        // Answer every question with option[0] (guaranteed correct for Part 1 & Part 3)
        for (JsonNode q : started.path("questions")) {
            UUID snapId = UUID.fromString(q.path("snapshotId").asText());
            String firstOptionId = q.path("options").get(0).path("optionId").asText();
            mockMvc.perform(
                            put("/api/v1/attempts/{a}/answers/{s}", attemptId, snapId)
                                    .with(user(learner))
                                    .with(csrf())
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"selectedOptionId\":\""
                                                    + firstOptionId
                                                    + "\",\"expectedVersion\":0}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));
        }

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.result.correctCount").value(4))
                .andExpect(jsonPath("$.result.totalCount").value(5));

        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(5))
                .andExpect(jsonPath("$.groups[0].reviewMaterials.length()").value(1));
    }

    @Test
    void rejectsInvalidToeicAndIncompleteGroupPublications() throws Exception {
        // 1. TOEIC Part 5 without prompt
        UUID p5Id = UUID.randomUUID();
        UUID optA = UUID.randomUUID();
        Map<String, Object> badP5 = new LinkedHashMap<>();
        badP5.put("category", "TOEIC");
        badP5.put("part_number", 5);
        badP5.put("question_type_code", "SINGLE_CHOICE");
        badP5.put("practice_mode", "STANDARD");
        badP5.put("difficulty", "MEDIUM");
        badP5.put("question_kind", "STANDARD");
        badP5.put("option_order", "FIXED");
        badP5.put("prompt", null);
        badP5.put("group", null);
        badP5.put(
                "options",
                List.of(
                        opt(optA, 1, "a", null),
                        opt(UUID.randomUUID(), 2, "b", null),
                        opt(UUID.randomUUID(), 3, "c", null),
                        opt(UUID.randomUUID(), 4, "d", null)));
        badP5.put("answer_key", Map.of("correctOptionId", optA.toString()));
        badP5.put("explanation", "Missing prompt.");
        badP5.put("materials", List.of());
        badP5.put("topic_ids", List.of());
        badP5.put("word_sense_ids", List.of());
        UUID badP5Rev = approve("QUESTION", p5Id, badP5);
        assertValidationError(badP5Rev, "prompt là bắt buộc.");

        // 2. QUESTION_GROUP mismatched part_number=3 and group_type=TALK
        UUID badGroupRev =
                approve(
                        "QUESTION_GROUP",
                        UUID.randomUUID(),
                        Map.of(
                                "category",
                                "TOEIC",
                                "part_number",
                                3,
                                "group_type",
                                "TALK",
                                "title",
                                "Bad Group",
                                "materials",
                                List.of(
                                        Map.of(
                                                "material_key",
                                                "doc",
                                                "material_type",
                                                "RICH_TEXT",
                                                "visibility",
                                                "BEFORE_SUBMIT",
                                                "position",
                                                1,
                                                "body",
                                                Map.of(
                                                        "document_kind",
                                                        "NOTICE",
                                                        "blocks",
                                                        List.of())))));
        assertValidationError(badGroupRev, "group_type phải là CONVERSATION.");

        // 3. PRACTICE_SET referencing non-existent question
        UUID badSetRev =
                approve(
                        "PRACTICE_SET",
                        UUID.randomUUID(),
                        Map.of(
                                "category",
                                "TOEIC",
                                "title",
                                "Broken Set",
                                "selection_mode",
                                "FIXED",
                                "selection_config",
                                Map.of(),
                                "items",
                                List.of(
                                        Map.of(
                                                "position",
                                                1,
                                                "question_id",
                                                UUID.randomUUID().toString()))));
        assertValidationError(badSetRev, "question_id không tồn tại");
    }

    private void assertValidationError(UUID approvedRev, String messageSubstring) {
        assertThatThrownBy(() -> authoring.publish(approvedRev, authorId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).contains(messageSubstring);
                        });
    }

    private UUID publish(String type, UUID itemId, Map<String, Object> data) throws Exception {
        UUID revId = approve(type, itemId, data);
        return authoring.publish(revId, authorId).getId();
    }

    private UUID approve(String type, UUID itemId, Map<String, Object> data) throws Exception {
        authoring.createItemWithDraft(
                itemId,
                type,
                authorId,
                null,
                null,
                mapper.writeValueAsString(data),
                "test draft",
                sourceId);
        UUID revId = revisions.findByContentItemIdOrderByVersionNoDesc(itemId).get(0).getId();
        authoring.submitForReview(revId, authorId);
        authoring.approve(revId, TestReviewers.insert(jdbc), "Approved in test");
        return revId;
    }

    private UUID insertReadyMedia(
            String mediaType,
            String mimeType,
            long sizeBytes,
            Integer durationMs,
            Integer width,
            Integer height) {
        UUID id = UUID.randomUUID();
        String hex = id.toString().replace("-", "");
        String sha = hex + hex;
        String ext = "AUDIO".equals(mediaType) ? "mp3" : "jpg";
        jdbc.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key,"
                        + " original_filename, mime_type, file_size_bytes, duration_ms, width,"
                        + " height, checksum_sha256, uploaded_by, status) VALUES (?, ?,"
                        + " 'CONTENT', 'bench-test', ?, ?, ?, ?, ?, ?, ?, ?, ?, 'READY')",
                id,
                mediaType,
                "content/cms-test/" + id + "." + ext,
                "cms-test-" + id + "." + ext,
                mimeType,
                sizeBytes,
                durationMs,
                width,
                height,
                sha,
                authorId);
        return id;
    }

    private User createUser(String prefix, short roleId) {
        User u =
                new User(
                        prefix + "-" + shortHex() + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Test",
                        prefix);
        u.addRole(entityManager.find(Role.class, roleId));
        u.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(u);
    }

    private int count(String table, String column, UUID value) {
        Integer n =
                jdbc.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE " + column + " = ?",
                        Integer.class,
                        value);
        return n != null ? n : 0;
    }

    private static Map<String, Object> opt(UUID id, int pos, String body, String speaker) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id.toString());
        m.put("position", pos);
        m.put("body", body);
        if (speaker != null) {
            m.put("speaker", speaker);
        }
        return m;
    }

    private static String shortHex() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
