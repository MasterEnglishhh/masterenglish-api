package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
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
import java.util.Iterator;
import java.util.LinkedHashMap;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Cross-category regression tests for TOEIC, VOCABULARY, GRAMMAR, R5, S9, and ADR-11 (T7 §3.M2).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UnifiedEngineRegressionTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");
    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final Set<String> FORBIDDEN_SCORE_KEYS =
            Set.of("score", "scaledScore", "toeicScore", "listeningScore", "readingScore");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;
    @MockitoBean private PronunciationStorage storage;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private M05Api api;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        when(storage.bucket()).thenReturn("masterenglish-local-seed");
        when(storage.signGet(anyString()))
                .thenAnswer(inv -> URI.create("https://r2.example.test/" + inv.getArgument(0)));
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        api = new M05Api(mockMvc);
        User u = new User("reg-" + UUID.randomUUID() + "@example.com", "x", "Uni", "Reg");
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
    void toeicFullFlowSevenPartsAndNoScoreFields() throws Exception {
        JsonNode start =
                mapper.readTree(
                        api.startPracticeSet(learner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        for (JsonNode q : start.path("questions")) {
            UUID snapId = UUID.fromString(q.path("snapshotId").asText());
            UUID optId = UUID.fromString(q.path("options").get(0).path("optionId").asText());
            assertThat(
                            api.put(learner, attemptId, snapId, optId, 0, UUID.randomUUID())
                                    .getResponse()
                                    .getStatus())
                    .isEqualTo(200);
        }

        String submitBody = api.submit(learner, attemptId).getResponse().getContentAsString();
        String resultsBody = api.results(learner, attemptId).getResponse().getContentAsString();

        JsonNode submitJson = mapper.readTree(submitBody);
        JsonNode res = submitJson.path("result");
        int total = res.path("totalCount").asInt();
        int correct = res.path("correctCount").asInt();
        int listening = res.path("listeningCorrect").asInt();
        int reading = res.path("readingCorrect").asInt();
        assertThat(res.path("partBreakdown")).hasSize(7);
        assertThat(listening + reading).isEqualTo(correct);
        assertThat(res.path("accuracyPercent").asInt())
                .isEqualTo((int) Math.round((correct * 100.0) / total));

        assertNoForbiddenScoreKeys("$", submitJson);
        assertNoForbiddenScoreKeys("$", mapper.readTree(resultsBody));
    }

    @Test
    void multiPartSetHasNullPart() throws Exception {
        assertThat(
                        jdbc.queryForObject(
                                "SELECT part_number IS NULL FROM practice_sets WHERE id = ?",
                                Boolean.class,
                                S01))
                .isTrue();
        MvcResult catRes = api.catalog(learner, "TOEIC", 0);
        assertThat(catRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode content = mapper.readTree(catRes.getResponse().getContentAsString()).path("items");
        assertThat(content)
                .anySatisfy(item -> assertThat(item.path("id").asText()).isEqualTo(S01.toString()));
    }

    @Test
    void vocabularyWithAudio() throws Exception {
        JsonNode start =
                mapper.readTree(
                        api.startPracticeSet(learner, S02, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        String mediaUrl = null;
        for (JsonNode q : start.path("questions")) {
            for (JsonNode m : q.path("materials")) {
                if ("AUDIO".equals(m.path("materialType").asText())) {
                    mediaUrl = m.path("mediaUrl").asText();
                    break;
                }
            }
            if (mediaUrl != null) {
                break;
            }
        }
        assertThat(mediaUrl).matches("^/api/v1/attempts/" + attemptId + "/media/[0-9a-f-]{36}$");
        UUID mediaId = UUID.fromString(mediaUrl.substring(mediaUrl.lastIndexOf('/') + 1));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_media_refs WHERE attempt_id = ? AND"
                                        + " media_asset_id = ?",
                                Integer.class,
                                attemptId,
                                mediaId))
                .isEqualTo(1);
        assertThat(api.media(learner, attemptId, mediaId).getResponse().getStatus()).isEqualTo(302);

        String submitBody = api.submit(learner, attemptId).getResponse().getContentAsString();
        assertThat(mapper.readTree(submitBody).path("result").path("partBreakdown")).isEmpty();
    }

    @Test
    void mixedGrammarQuizAndLegacyEndpointsGone() throws Exception {
        UUID extraTopic = publishExtraGrammarTopic();
        JsonNode start =
                mapper.readTree(
                        api.start(
                                        learner,
                                        Map.of(
                                                "source",
                                                Map.of(
                                                        "type",
                                                        "MIXED_GRAMMAR",
                                                        "topicIds",
                                                        List.of(T01, extraTopic)),
                                                "questionCount",
                                                6),
                                        UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID attemptId = UUID.fromString(start.path("id").asText());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_source_topics WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(2);
        assertThat(api.submit(learner, attemptId).getResponse().getStatus()).isEqualTo(200);

        MvcResult stats = api.statisticsTopics(learner, "GRAMMAR", "allocation");
        assertThat(stats.getResponse().getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(stats.getResponse().getContentAsString())).hasSize(2);

        // R5: 3 legacy grammar attempt/stat endpoints gone; exercises still 200
        assertThat(
                        mockMvc.perform(
                                        post("/api/v1/grammar/topics/{id}/attempts", T01)
                                                .with(user(learner))
                                                .with(csrf())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{}"))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isIn(404, 405);
        assertThat(
                        mockMvc.perform(
                                        post("/api/v1/grammar/attempts/mixed")
                                                .with(user(learner))
                                                .with(csrf())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{}"))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isIn(404, 405);
        assertThat(
                        mockMvc.perform(
                                        get("/api/v1/grammar/statistics/topics")
                                                .with(user(learner)))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isIn(404, 405);
        assertThat(
                        mockMvc.perform(
                                        get("/api/v1/grammar/topics/{id}/exercises", T01)
                                                .with(user(learner)))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
    }

    private static void assertNoForbiddenScoreKeys(String path, JsonNode node) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                var e = fields.next();
                String k = e.getKey();
                assertThat(FORBIDDEN_SCORE_KEYS)
                        .as("Unexpected score field '%s' at %s", k, path)
                        .doesNotContain(k);
                assertThat(k)
                        .as("Unexpected estimated* key at %s", path)
                        .doesNotStartWith("estimated");
                assertNoForbiddenScoreKeys(path + "." + k, e.getValue());
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoForbiddenScoreKeys(path + "[" + i + "]", node.get(i));
            }
        }
    }

    private UUID publishExtraGrammarTopic() throws Exception {
        User admin = new User("reg-admin-" + UUID.randomUUID() + "@example.com", "x", "Ad", "Reg");
        admin.addRole(entityManager.find(Role.class, (short) 2));
        admin.markEmailVerified(Instant.now());
        admin = userRepository.saveAndFlush(admin);

        UUID src =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Reg Src",
                                "SELF_AUTHORED",
                                null,
                                "Author",
                                "SELF_AUTHORED",
                                null,
                                "Attr",
                                "Perm",
                                admin.getId())
                        .getId();
        UUID topic = UUID.randomUUID();
        publishItem(
                topic,
                "GRAMMAR_TOPIC",
                mapper.writeValueAsString(
                        Map.of(
                                "slug",
                                "reg-topic-" + UUID.randomUUID().toString().substring(0, 8),
                                "name",
                                "Reg Topic",
                                "description",
                                "Desc",
                                "difficulty",
                                "BASIC",
                                "sort_order",
                                3)),
                src,
                admin.getId());

        for (int i = 0; i < 3; i++) {
            UUID c = UUID.randomUUID();
            UUID w = UUID.randomUUID();
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("category", "GRAMMAR");
            q.put("part_number", null);
            q.put("question_type_code", "SINGLE_CHOICE");
            q.put("practice_mode", "STANDARD");
            q.put("difficulty", "EASY");
            q.put("prompt", "Mixed reg question " + UUID.randomUUID().toString().substring(0, 6));
            q.put("group", null);
            q.put(
                    "options",
                    List.of(
                            Map.of("id", c.toString(), "position", 1, "body", "yes"),
                            Map.of("id", w.toString(), "position", 2, "body", "no")));
            q.put("answer_key", Map.of("correctOptionId", c.toString()));
            q.put("explanation", "Exp");
            q.put("materials", List.of());
            q.put("topic_ids", List.of(topic.toString()));
            q.put("word_sense_ids", List.of());
            publishItem(
                    UUID.randomUUID(),
                    "QUESTION",
                    mapper.writeValueAsString(q),
                    src,
                    admin.getId());
        }
        return topic;
    }

    private void publishItem(UUID item, String type, String json, UUID src, UUID actor) {
        authoring.createItemWithDraft(item, type, actor, null, null, json, "seed", src);
        UUID rev = revisions.findByContentItemIdOrderByVersionNoDesc(item).get(0).getId();
        authoring.submitForReview(rev, actor);
        authoring.approve(rev, actor, "ok");
        authoring.publish(rev, actor);
    }
}
