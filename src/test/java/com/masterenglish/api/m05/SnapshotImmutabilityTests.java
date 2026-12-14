package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.TestReviewers;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.net.URI;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Verifies ADR-07 and R1: republishing or mutating projections never affects open attempts. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SnapshotImmutabilityTests {

    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @MockitoBean private PronunciationStorage storage;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private UUID adminId;
    private UserPrincipal learner;
    private UUID sourceId;

    @BeforeEach
    void setUp() {
        when(storage.bucket()).thenReturn("snap-bucket");
        when(storage.signGet(anyString()))
                .thenAnswer(inv -> URI.create("https://r2.example.test/" + inv.getArgument(0)));

        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        adminId = createUser("snap-admin", (short) 2).getId();
        learner = UserPrincipal.create(createUser("snap-learner", (short) 1));
        sourceId =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Immutability Source",
                                "SELF_AUTHORED",
                                null,
                                "Author",
                                "SELF_AUTHORED",
                                null,
                                "Attr",
                                "Perm",
                                adminId)
                        .getId();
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
    void republishAndProjectionUpdatesDoNotMutateOpenAttemptAndNewAttemptSeesV2() throws Exception {
        UUID audioV1 = insertReadyAudio();
        UUID audioV2 = insertReadyAudio();

        // 1. Publish P3 group g3 with audioV1 + 3 questions
        UUID g3Id = UUID.randomUUID();
        publish("QUESTION_GROUP", g3Id, part3Group(audioV1, "Audio v1 line"));
        for (int pos = 1; pos <= 3; pos++) {
            publish("QUESTION", UUID.randomUUID(), part3Question(g3Id, pos));
        }

        // 2. Publish P5 question q5 (correct = optB) + FIXED practice set
        UUID q5Id = UUID.randomUUID();
        UUID q5OptA = UUID.randomUUID();
        UUID q5OptB = UUID.randomUUID();
        UUID q5OptC = UUID.randomUUID();
        UUID q5OptD = UUID.randomUUID();
        publish(
                "QUESTION",
                q5Id,
                part5Question(
                        "Prompt v1", q5OptA, q5OptB, q5OptC, q5OptD, q5OptB, "Explanation v1"));

        UUID setId = UUID.randomUUID();
        publish(
                "PRACTICE_SET",
                setId,
                Map.of(
                        "category",
                        "TOEIC",
                        "title",
                        "Immutability Set",
                        "selection_mode",
                        "FIXED",
                        "selection_config",
                        Map.of(),
                        "items",
                        List.of(
                                Map.of("position", 1, "group_id", g3Id.toString()),
                                Map.of("position", 2, "question_id", q5Id.toString()))));

        // 3. Publish GRAMMAR topic & question with 3 options (opt3 = correct, will be deleted in
        // v2)
        UUID grammarTopic = UUID.randomUUID();
        publish(
                "GRAMMAR_TOPIC",
                grammarTopic,
                Map.of(
                        "slug",
                        "snap-gram-" + shortHex(),
                        "name",
                        "Snap Topic",
                        "description",
                        "Desc",
                        "difficulty",
                        "BASIC",
                        "sort_order",
                        1));
        UUID gqId = UUID.randomUUID();
        UUID gOpt1 = UUID.randomUUID();
        UUID gOpt2 = UUID.randomUUID();
        UUID gOpt3 = UUID.randomUUID();
        publish(
                "QUESTION",
                gqId,
                grammarQuestion(
                        grammarTopic,
                        "Grammar v1",
                        List.of(opt(gOpt1, 1, "one"), opt(gOpt2, 2, "two"), opt(gOpt3, 3, "three")),
                        gOpt3,
                        "Gram v1 exp"));

        // Learner opens TOEIC attempt (A0) and answers q5 with option B (v1 correct)
        String startToeicJson =
                api.startPracticeSet(learner, setId, null, UUID.randomUUID())
                        .getResponse()
                        .getContentAsString();
        JsonNode startToeic = mapper.readTree(startToeicJson);
        UUID toeicAttemptId = UUID.fromString(startToeic.path("id").asText());
        String a0Canonical = canonicalAttemptJson(toeicAttemptId);

        JsonNode q5Node = startToeic.path("questions").get(3);
        UUID q5SnapId = UUID.fromString(q5Node.path("snapshotId").asText());
        UUID q5SnapOptB = UUID.fromString(q5Node.path("options").get(1).path("optionId").asText());
        assertThat(
                        api.put(learner, toeicAttemptId, q5SnapId, q5SnapOptB, 0, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);

        // Learner opens GRAMMAR attempt before option 3 is deleted in v2
        String startGramJson =
                api.start(
                                learner,
                                Map.of(
                                        "source",
                                        Map.of("type", "GRAMMAR_TOPIC", "topicId", grammarTopic),
                                        "questionCount",
                                        1),
                                UUID.randomUUID())
                        .getResponse()
                        .getContentAsString();
        JsonNode startGram = mapper.readTree(startGramJson);
        UUID gramAttemptId = UUID.fromString(startGram.path("id").asText());
        UUID gramSnapId =
                UUID.fromString(startGram.path("questions").get(0).path("snapshotId").asText());
        UUID gramSnapOpt3 =
                UUID.fromString(
                        startGram
                                .path("questions")
                                .get(0)
                                .path("options")
                                .get(2)
                                .path("optionId")
                                .asText());

        // 4. Republish via ContentAuthoringService: change P5 prompt + correct B->D, change g3
        // audioV1->audioV2, drop gOpt3 from grammar question
        publish("QUESTION_GROUP", g3Id, part3Group(audioV2, "Audio v2 line"));
        publish(
                "QUESTION",
                q5Id,
                part5Question(
                        "Prompt v2", q5OptA, q5OptB, q5OptC, q5OptD, q5OptD, "Explanation v2"));
        publish(
                "QUESTION",
                gqId,
                grammarQuestion(
                        grammarTopic,
                        "Grammar v2",
                        List.of(opt(gOpt1, 1, "one"), opt(gOpt2, 2, "two")),
                        gOpt1,
                        "Gram v2 exp"));

        // Direct JDBC mutation on projection table as well
        jdbc.update("UPDATE questions SET prompt = 'MUTATED' WHERE id = ?", q5Id);

        // Open attempt GET matches A0 byte-for-byte ignoring lastActiveAt & savedAnswers
        String a1Canonical = canonicalAttemptJson(toeicAttemptId);
        assertThat(a1Canonical).isEqualTo(a0Canonical);

        // Media URL on g3 still points to audioV1 and attempt_media_refs retains audioV1 only
        String mediaUrl =
                startToeic.path("groups").get(0).path("materials").get(0).path("mediaUrl").asText();
        assertThat(mediaUrl).isEqualTo("/api/v1/attempts/" + toeicAttemptId + "/media/" + audioV1);
        var redirect = api.media(learner, toeicAttemptId, audioV1);
        assertThat(redirect.getResponse().getStatus()).isEqualTo(302);
        assertThat(redirect.getResponse().getHeader("Location")).contains(audioV1.toString());
        assertThat(
                        jdbc.queryForList(
                                "SELECT media_asset_id FROM attempt_media_refs WHERE attempt_id = ?",
                                UUID.class,
                                toeicAttemptId))
                .containsExactly(audioV1);

        // Submit & results keep v1 grading (B) and v1 prompt (never MUTATED)
        assertThat(api.submit(learner, toeicAttemptId).getResponse().getStatus()).isEqualTo(200);
        String resultsBody =
                api.results(learner, toeicAttemptId).getResponse().getContentAsString();
        assertThat(resultsBody).doesNotContain("MUTATED");
        JsonNode results = mapper.readTree(resultsBody);
        JsonNode q5Result = results.path("questions").get(3);
        assertThat(q5Result.path("answer").path("isCorrect").asBoolean()).isTrue();
        assertThat(q5Result.path("review").path("correctOptionLabel").asText()).isEqualTo("B");

        // Deleted option gOpt3 from v2 is still preserved & selectable in the open GRAMMAR attempt
        assertThat(
                        api.put(
                                        learner,
                                        gramAttemptId,
                                        gramSnapId,
                                        gramSnapOpt3,
                                        0,
                                        UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
        assertThat(api.submit(learner, gramAttemptId).getResponse().getStatus()).isEqualTo(200);
        JsonNode gramResult =
                mapper.readTree(
                        api.results(learner, gramAttemptId).getResponse().getContentAsString());
        assertThat(gramResult.path("result").path("correctCount").asInt()).isEqualTo(1);

        // Control check: new TOEIC attempt started AFTER v2 publish sees updated projection
        // ("MUTATED" & audioV2 & correct D)
        JsonNode newAttempt =
                mapper.readTree(
                        api.startPracticeSet(learner, setId, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID newAttemptId = UUID.fromString(newAttempt.path("id").asText());
        assertThat(
                        newAttempt
                                .path("groups")
                                .get(0)
                                .path("materials")
                                .get(0)
                                .path("mediaUrl")
                                .asText())
                .contains(audioV2.toString());
        assertThat(newAttempt.path("questions").get(3).path("prompt").asText())
                .isEqualTo("MUTATED");
        assertThat(api.submit(learner, newAttemptId).getResponse().getStatus()).isEqualTo(200);
        JsonNode newResults =
                mapper.readTree(
                        api.results(learner, newAttemptId).getResponse().getContentAsString());
        assertThat(
                        newResults
                                .path("questions")
                                .get(3)
                                .path("review")
                                .path("correctOptionLabel")
                                .asText())
                .isEqualTo("D");
    }

    private String canonicalAttemptJson(UUID attemptId) throws Exception {
        ObjectNode node =
                (ObjectNode)
                        mapper.readTree(
                                api.getAttempt(learner, attemptId)
                                        .getResponse()
                                        .getContentAsString());
        node.remove("lastActiveAt");
        node.remove("savedAnswers");
        node.remove("serverNow");
        return mapper.writeValueAsString(node);
    }

    private void publish(String type, UUID itemId, Map<String, Object> data) throws Exception {
        authoring.createItemWithDraft(
                itemId,
                type,
                adminId,
                null,
                null,
                mapper.writeValueAsString(data),
                "republish",
                sourceId);
        UUID revId = revisions.findByContentItemIdOrderByVersionNoDesc(itemId).get(0).getId();
        authoring.submitForReview(revId, adminId);
        authoring.approve(revId, TestReviewers.insert(jdbc), "OK");
        authoring.publish(revId, adminId);
    }

    private Map<String, Object> part3Group(UUID audioId, String speechText) {
        return Map.of(
                "category",
                "TOEIC",
                "part_number",
                3,
                "group_type",
                "CONVERSATION",
                "title",
                "Snap P3",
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
                                audioId.toString(),
                                "body",
                                Map.of("duration_seconds", 40)),
                        Map.of(
                                "material_key",
                                "transcript",
                                "material_type",
                                "TRANSCRIPT",
                                "visibility",
                                "AFTER_SUBMIT",
                                "position",
                                2,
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
                                                        speechText),
                                                Map.of(
                                                        "type",
                                                        "speech",
                                                        "speaker",
                                                        "M-Cn",
                                                        "text",
                                                        "Confirmed."))))));
    }

    private Map<String, Object> part3Question(UUID gId, int pos) {
        UUID a = UUID.randomUUID();
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("category", "TOEIC");
        q.put("part_number", 3);
        q.put("question_type_code", "SINGLE_CHOICE");
        q.put("practice_mode", "STANDARD");
        q.put("difficulty", "MEDIUM");
        q.put("question_kind", "STANDARD");
        q.put("option_order", "FIXED");
        q.put("prompt", "P3 question " + pos + "?");
        q.put("group", Map.of("group_id", gId.toString(), "group_position", pos));
        q.put(
                "options",
                List.of(
                        opt(a, 1, "A"),
                        opt(UUID.randomUUID(), 2, "B"),
                        opt(UUID.randomUUID(), 3, "C"),
                        opt(UUID.randomUUID(), 4, "D")));
        q.put("answer_key", Map.of("correctOptionId", a.toString()));
        q.put("explanation", "Exp " + pos);
        q.put("materials", List.of());
        q.put("topic_ids", List.of());
        q.put("word_sense_ids", List.of());
        return q;
    }

    private Map<String, Object> part5Question(
            String prompt,
            UUID optA,
            UUID optB,
            UUID optC,
            UUID optD,
            UUID correctId,
            String explanation) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("category", "TOEIC");
        q.put("part_number", 5);
        q.put("question_type_code", "SINGLE_CHOICE");
        q.put("practice_mode", "STANDARD");
        q.put("difficulty", "MEDIUM");
        q.put("question_kind", "STANDARD");
        q.put("option_order", "FIXED");
        q.put("prompt", prompt);
        q.put("group", null);
        q.put(
                "options",
                List.of(
                        opt(optA, 1, "A-val"),
                        opt(optB, 2, "B-val"),
                        opt(optC, 3, "C-val"),
                        opt(optD, 4, "D-val")));
        q.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        q.put("explanation", explanation);
        q.put("materials", List.of());
        q.put("topic_ids", List.of());
        q.put("word_sense_ids", List.of());
        return q;
    }

    private Map<String, Object> grammarQuestion(
            UUID topicId,
            String prompt,
            List<Map<String, Object>> opts,
            UUID correctId,
            String explanation) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("category", "GRAMMAR");
        q.put("part_number", null);
        q.put("question_type_code", "SINGLE_CHOICE");
        q.put("practice_mode", "STANDARD");
        q.put("difficulty", "MEDIUM");
        q.put("prompt", prompt);
        q.put("group", null);
        q.put("options", opts);
        q.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        q.put("explanation", explanation);
        q.put("materials", List.of());
        q.put("topic_ids", List.of(topicId.toString()));
        q.put("word_sense_ids", List.of());
        return q;
    }

    private UUID insertReadyAudio() {
        UUID id = UUID.randomUUID();
        String hex = id.toString().replace("-", "");
        jdbc.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key,"
                        + " original_filename, mime_type, file_size_bytes, duration_ms, checksum_sha256,"
                        + " uploaded_by, status) VALUES (?, 'AUDIO', 'CONTENT', 'snap-bucket', ?, ?,"
                        + " 'audio/mpeg', 120000, 40000, ?, ?, 'READY')",
                id,
                "content/snap/" + id + ".mp3",
                id + ".mp3",
                hex + hex,
                adminId);
        return id;
    }

    private User createUser(String prefix, short roleId) {
        User u = new User(prefix + "-" + shortHex() + "@example.com", "x", "Snap", prefix);
        u.addRole(entityManager.find(Role.class, roleId));
        u.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(u);
    }

    private static Map<String, Object> opt(UUID id, int pos, String body) {
        return Map.of("id", id.toString(), "position", pos, "body", body);
    }

    private static String shortHex() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
