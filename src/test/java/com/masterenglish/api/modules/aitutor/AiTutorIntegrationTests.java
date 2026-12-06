package com.masterenglish.api.modules.aitutor;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.*;
import com.masterenglish.api.TestReviewers;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.identity.entity.*;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.address=127.0.0.1",
            "app.security.cookie-secure=false",
            "app.security.allowed-origins=http://127.0.0.1:13807",
            "masterenglish.ai.enabled=true",
            "masterenglish.ai.allow-mock=true",
            "masterenglish.ai.provider=mock"
        })
class AiTutorIntegrationTests {
    @Autowired ContentAuthoringService authoring;
    @Autowired ContentRevisionRepository revisions;
    @Autowired UserRepository users;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate db;
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper mapper;
    @Autowired HikariDataSource pool;
    @Autowired org.springframework.security.web.csrf.CookieCsrfTokenRepository csrfRepository;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    private final String loginPassword = UUID.randomUUID() + "!Aa1";
    @MockitoSpyBean AiGeneration provider;
    MockMvc mvc;
    M05Api practice;
    UserPrincipal learner, other;
    UUID source, attempt, snapshot, topic, questionItem, publisher;
    Map<String, Object> questionData;

    @BeforeEach
    void setup() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        practice = new M05Api(mvc);
        learner = principal(1);
        other = principal(1);
        UUID admin = principal(2).getId();
        publisher = admin;
        source =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Synthetic AI Tutor fixture",
                                "SELF_AUTHORED",
                                null,
                                "Test",
                                "SELF_AUTHORED",
                                null,
                                "Test",
                                "Synthetic local evaluation only",
                                admin)
                        .getId();
        assertThat(aiAllowed()).isFalse();
        topic = UUID.randomUUID();
        publish(
                topic,
                "GRAMMAR_TOPIC",
                Map.of(
                        "slug",
                        "m07-" + topic,
                        "name",
                        "Prepositions",
                        "description",
                        "Fixture",
                        "difficulty",
                        "BASIC",
                        "sort_order",
                        1),
                admin);
        UUID correct = UUID.randomUUID();
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("category", "GRAMMAR");
        q.put("part_number", null);
        q.put("question_type_code", "SINGLE_CHOICE");
        q.put("practice_mode", "STANDARD");
        q.put("difficulty", "EASY");
        q.put("prompt", "We meet ___ Monday.");
        q.put("group", null);
        q.put(
                "options",
                List.of(
                        Map.of("id", correct, "position", 1, "body", "on"),
                        Map.of("id", UUID.randomUUID(), "position", 2, "body", "at")));
        q.put("answer_key", Map.of("correctOptionId", correct));
        q.put("explanation", "Use on with days.");
        q.put("materials", List.of());
        q.put("topic_ids", List.of(topic));
        q.put("word_sense_ids", List.of());
        questionItem = UUID.randomUUID();
        questionData = q;
        publish(questionItem, "QUESTION", q, admin);
        flag(true);
        license(true);
        startAttempt();
    }

    private void startAttempt() throws Exception {
        var start =
                practice.start(
                        learner,
                        Map.of(
                                "source",
                                Map.of("type", "GRAMMAR_TOPIC", "topicId", topic),
                                "questionCount",
                                1),
                        UUID.randomUUID());
        assertThat(start.getResponse().getStatus())
                .as(start.getResponse().getContentAsString())
                .isIn(200, 201);
        var active = body(start);
        attempt = UUID.fromString(active.path("id").asText());
        snapshot = UUID.fromString(active.at("/questions/0/snapshotId").asText());
    }

    UserPrincipal principal(int role) {
        var u =
                new User(
                        UUID.randomUUID() + "@example.invalid",
                        passwords.encode(loginPassword),
                        "M07",
                        "Fixture");
        u.addRole(em.find(Role.class, (short) role));
        u.markEmailVerified(Instant.now());
        return UserPrincipal.create(users.saveAndFlush(u));
    }

    void publish(UUID id, String type, Object data, UUID actor) throws Exception {
        authoring.createItemWithDraft(
                id,
                type,
                actor,
                null,
                null,
                mapper.writeValueAsString(data),
                "Test fixture",
                source);
        var revision = revisions.findByContentItemIdOrderByVersionNoDesc(id).getFirst().getId();
        authoring.submitForReview(revision, actor);
        authoring.approve(revision, TestReviewers.insert(db), "Fixture");
        authoring.publish(revision, actor);
    }

    void flag(boolean on) {
        db.update("UPDATE feature_flags SET enabled=? WHERE key='ai_tutor_chat'", on);
    }

    void license(boolean on) {
        db.update("UPDATE content_sources SET ai_processing_allowed=? WHERE id=?", on, source);
    }

    JsonNode body(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsByteArray());
    }

    MvcResult submit() throws Exception {
        var result = practice.submit(learner, attempt);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return result;
    }

    MvcResult explain(UserPrincipal who, UUID key, String intent, UUID question) throws Exception {
        return mvc.perform(
                        post("/api/v1/ai/explain-question")
                                .with(user(who))
                                .with(csrf())
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "attemptId",
                                                        attempt,
                                                        "snapshotId",
                                                        question,
                                                        "language",
                                                        "vi",
                                                        "intent",
                                                        intent))))
                .andReturn();
    }

    MvcResult ask(UUID key) throws Exception {
        return explain(learner, key, "EXPLAIN_MISTAKE", snapshot);
    }

    int feedback(UserPrincipal who, String id) throws Exception {
        return mvc.perform(
                        post("/api/v1/ai/feedback")
                                .with(user(who))
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of("requestId", id, "helpful", true))))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    @Test
    void securityAndReplay() throws Exception {
        UUID key = UUID.randomUUID();
        assertThat(body(ask(key)).path("code").asText()).isEqualTo("ATTEMPT_NOT_SUBMITTED");
        submit();
        assertThat(explain(other, key, "EXPLAIN_MISTAKE", snapshot).getResponse().getStatus())
                .isEqualTo(404);
        assertThat(
                        explain(learner, key, "EXPLAIN_MISTAKE", UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(404);
        flag(false);
        assertThat(body(ask(key)).path("code").asText()).isEqualTo("AI_DISABLED");
        flag(true);
        license(false);
        assertThat(body(ask(key)).path("code").asText()).isEqualTo("AI_CONTENT_NOT_ALLOWED");
        license(true);
        var result = body(ask(key));
        assertThat(result.path("status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        var id = result.path("id").asText();
        assertThat(result.path("answer").path("summary").asText()).isNotBlank();
        assertThat(body(ask(key))).isEqualTo(result);
        assertThat(body(explain(learner, key, "EXPLAIN_OPTIONS", snapshot)).path("code").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(feedback(other, id)).isEqualTo(404);
        assertThat(feedback(learner, id)).isEqualTo(204);
        assertThat(feedback(learner, id)).isEqualTo(204);
        license(false);
        assertThat(
                        mvc.perform(get("/api/v1/ai/requests/" + id).with(user(learner)))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);
        assertThat(feedback(learner, id)).isEqualTo(403);
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    void explainsSubmittedMistakeRetryWithoutChangingTheProjection() throws Exception {
        submit();
        UUID originalAttempt = attempt;
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .until(
                        () ->
                                db.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                originalAttempt)
                                        == 1);
        UUID mistake =
                db.queryForObject(
                        "SELECT id FROM mistake_records WHERE user_id=? AND question_id=?",
                        UUID.class,
                        learner.getId(),
                        questionItem);
        var started =
                practice.start(
                        learner,
                        Map.of(
                                "source",
                                Map.of("type", "MISTAKES", "mistakeIds", List.of(mistake)),
                                "mode",
                                "PRACTICE"),
                        UUID.randomUUID());
        assertThat(started.getResponse().getStatus())
                .as(started.getResponse().getContentAsString())
                .isEqualTo(201);
        var retry = body(started);
        attempt = UUID.fromString(retry.path("id").asText());
        snapshot = UUID.fromString(retry.at("/questions/0/snapshotId").asText());
        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("ATTEMPT_NOT_SUBMITTED");

        submit();
        UUID submittedRetry = attempt;
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .until(
                        () ->
                                db.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                submittedRetry)
                                        == 1);
        String projection = "SELECT to_jsonb(m)::text FROM mistake_records m WHERE id=?";
        String before = db.queryForObject(projection, String.class, mistake);
        var resultsBefore = body(practice.results(learner, attempt));
        var answer = body(ask(UUID.randomUUID()));
        assertThat(answer.path("status").asText()).as(answer.toString()).isEqualTo("SUCCEEDED");
        assertThat(body(practice.results(learner, attempt))).isEqualTo(resultsBefore);
        assertThat(db.queryForObject(projection, String.class, mistake)).isEqualTo(before);
        assertThat(feedback(learner, answer.path("id").asText())).isEqualTo(204);
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    void explainsSubmittedSelectableVocabularyWithoutChangingLearningData() throws Exception {
        UUID word = UUID.randomUUID();
        UUID sense = UUID.randomUUID();
        UUID otherSense = UUID.randomUUID();
        publish(
                word,
                "WORD",
                Map.of(
                        "lemma",
                        "recover-" + word.toString().substring(0, 8),
                        "language_code",
                        "en",
                        "senses",
                        List.of(
                                vocabularySense(sense, 1, "phục hồi"),
                                vocabularySense(otherSense, 2, "thu hồi"))),
                publisher);
        UUID wordRevision =
                revisions.findByContentItemIdOrderByVersionNoDesc(word).getFirst().getId();
        UUID deck = publishVocabularyDeck("Recover vocabulary", word, wordRevision, sense);
        UUID archivedDeck = publishVocabularyDeck("Archived vocabulary", word, wordRevision, sense);
        UUID revokedDeck = publishVocabularyDeck("Revoked vocabulary", word, wordRevision, sense);
        publishVocabularyDeck("Another sense of the same word", word, wordRevision, otherSense);
        authoring.archiveItem(archivedDeck, "Archive fixture", publisher);
        authoring.unpublishItem(revokedDeck, "Revoke fixture", publisher);

        UUID media = UUID.randomUUID();
        db.update(
                """
                INSERT INTO media_assets
                  (id,media_type,purpose,bucket,object_key,original_filename,mime_type,
                   file_size_bytes,duration_ms,checksum_sha256,source_id,uploaded_by,status)
                VALUES (?,'AUDIO','CONTENT','synthetic-media',?,'fixture.mp3','audio/mpeg',
                        1024,1200,?,?,?,'READY')
                """,
                media,
                media + ".mp3",
                "1".repeat(64),
                source,
                publisher);

        publishVocabularyQuestion(
                sense,
                "TRANSLATE_EN_VI",
                "recover",
                List.of("phục hồi", "phá vỡ", "lắng nghe", "tạm dừng"),
                null);
        publishVocabularyQuestion(
                sense,
                "TRANSLATE_VI_EN",
                "phục hồi",
                List.of("recover", "break", "listen", "pause"),
                null);
        publishVocabularyQuestion(
                sense,
                "STANDARD",
                "The system will ___ after the outage.",
                List.of("recover", "recovery", "recovering", "recovered"),
                null);
        publishVocabularyQuestion(
                sense,
                "LISTEN_AND_CHOOSE",
                null,
                List.of("recover", "record", "recount", "recur"),
                media);

        UUID set = UUID.randomUUID();
        publish(
                set,
                "PRACTICE_SET",
                Map.of(
                        "title",
                        "Vocabulary Tutor integration fixture",
                        "category",
                        "VOCABULARY",
                        "deck_id",
                        deck,
                        "selection_mode",
                        "DYNAMIC",
                        "selection_config",
                        Map.of("questionCount", 4, "learnerSelectsQuestionCount", true)),
                publisher);
        var availability = get("/api/v1/practice-sets/{id}/availability", set);
        assertThat(
                        body(mvc.perform(availability.with(user(learner))).andReturn())
                                .path("status")
                                .asText())
                .isEqualTo("DECK_NOT_STUDIED");
        var start = new LinkedHashMap<String, Object>();
        start.put("source", Map.of("type", "PRACTICE_SET", "practiceSetId", set));
        start.put("questionCount", 4);
        var locked = practice.start(learner, start, UUID.randomUUID());
        assertThat(locked.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(locked).path("code").asText()).isEqualTo("DECK_NOT_STUDIED");

        UUID deckRevision =
                revisions.findByContentItemIdOrderByVersionNoDesc(deck).getFirst().getId();
        var study =
                mvc.perform(
                                post("/api/v1/vocabulary/reviews")
                                        .with(user(learner))
                                        .with(csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "wordSenseId",
                                                                sense,
                                                                "sourceWordId",
                                                                word,
                                                                "sourceRevisionId",
                                                                wordRevision,
                                                                "deckId",
                                                                deck,
                                                                "deckRevisionId",
                                                                deckRevision,
                                                                "rating",
                                                                "GOOD",
                                                                "reviewRequestId",
                                                                UUID.randomUUID()))))
                        .andReturn();
        assertThat(study.getResponse().getStatus()).as(body(study).toString()).isEqualTo(201);
        var ready =
                body(
                        mvc.perform(
                                        get("/api/v1/practice-sets/{id}/availability", set)
                                                .with(user(learner)))
                                .andReturn());
        assertThat(ready.path("status").asText()).isEqualTo("READY");
        assertThat(ready.path("maxQuestionCount").asInt()).isEqualTo(4);

        UUID startKey = UUID.randomUUID();
        var created = practice.start(learner, start, startKey);
        assertThat(created.getResponse().getStatus()).as(body(created).toString()).isEqualTo(201);
        var active = body(created);
        attempt = UUID.fromString(active.path("id").asText());
        var questions = active.path("questions");
        assertThat(questions).hasSize(4);
        assertThat(questions.toString())
                .doesNotContain("correctOption", "explanation", "transcript");
        assertThat(active.path("totalCount").asInt()).isEqualTo(4);
        assertThat(body(practice.start(learner, start, startKey)).path("id"))
                .isEqualTo(active.path("id"));
        start.put("questionCount", 3);
        assertThat(body(practice.start(learner, start, startKey)).path("code").asText())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        snapshot = UUID.fromString(questions.get(0).path("snapshotId").asText());
        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("ATTEMPT_NOT_SUBMITTED");
        for (JsonNode question : questions) {
            UUID questionId = UUID.fromString(question.path("snapshotId").asText());
            UUID incorrect = UUID.fromString(question.at("/options/1/optionId").asText());
            var saved = practice.put(learner, attempt, questionId, incorrect, 0, UUID.randomUUID());
            assertThat(saved.getResponse().getStatus()).as(body(saved).toString()).isEqualTo(200);
        }
        submit();
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .untilAsserted(
                        () ->
                                assertThat(
                                                db.queryForObject(
                                                        "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                        Integer.class,
                                                        attempt))
                                        .isOne());
        verifyNoInteractions(provider);
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM ai_requests WHERE attempt_id=?",
                                Integer.class,
                                attempt))
                .isZero();
        var resultsBefore = body(practice.results(learner, attempt));
        var learningBefore = vocabularyLearningState();
        assertThat(
                        explain(other, UUID.randomUUID(), "EXPLAIN_MISTAKE", snapshot)
                                .getResponse()
                                .getStatus())
                .isEqualTo(404);
        license(false);
        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("AI_CONTENT_NOT_ALLOWED");
        verifyNoInteractions(provider);
        license(true);

        var listening =
                questions.findValues("materials").stream()
                        .filter(m -> !m.isEmpty())
                        .findFirst()
                        .orElseThrow();
        assertThat(listening.at("/0/mediaUrl").asText()).isNotBlank();
        var injected =
                mvc.perform(
                                post("/api/v1/ai/explain-question")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "attemptId",
                                                                attempt,
                                                                "snapshotId",
                                                                snapshot,
                                                                "intent",
                                                                "EXPLAIN_MISTAKE",
                                                                "language",
                                                                "vi",
                                                                "correctOptionLabel",
                                                                "SPOOFED_CLIENT_ANSWER"))))
                        .andReturn();
        assertThat(injected.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(injected).path("code").asText()).isEqualTo("VALIDATION_ERROR");
        verifyNoInteractions(provider);

        for (JsonNode question : questions) {
            UUID questionId = UUID.fromString(question.path("snapshotId").asText());
            var response = explain(learner, UUID.randomUUID(), "EXPLAIN_MISTAKE", questionId);
            JsonNode answer = body(response);
            assertThat(response.getResponse().getStatus()).as(answer.toString()).isEqualTo(200);
            assertThat(answer.path("status").asText()).as(answer.toString()).isEqualTo("SUCCEEDED");
            assertThat(answer.path("relatedDecks")).hasSize(1);
            assertThat(answer.at("/relatedDecks/0/id").asText()).isEqualTo(deck.toString());
            if (!question.path("materials").isEmpty()) {
                assertThat(answer.at("/answer/limitations").toString())
                        .contains("AI không nghe audio", "không có transcript");
            }
            assertThat(feedback(learner, answer.path("id").asText())).isEqualTo(204);
        }
        var prompts = org.mockito.ArgumentCaptor.forClass(JsonNode.class);
        verify(provider, times(4)).generate(prompts.capture(), any(), any());
        var modes = new HashSet<String>();
        for (JsonNode prompt : prompts.getAllValues()) {
            assertThat(prompt.toString())
                    .doesNotContain(
                            "SPOOFED_CLIENT_ANSWER",
                            sense.toString(),
                            media.toString(),
                            "mediaUrl",
                            "objectKey",
                            ".mp3");
            assertThat(prompt.at("/trustedContext/correctOptionLabel").asText()).isEqualTo("A");
            assertThat(prompt.at("/trustedContext/selectedOptionLabel").asText()).isEqualTo("B");
            modes.add(prompt.at("/trustedContext/practiceMode").asText());
        }
        assertThat(modes)
                .containsExactlyInAnyOrder(
                        "TRANSLATE_EN_VI", "TRANSLATE_VI_EN", "STANDARD", "LISTEN_AND_CHOOSE");
        assertThat(body(practice.results(learner, attempt))).isEqualTo(resultsBefore);
        assertThat(vocabularyLearningState()).isEqualTo(learningBefore);
    }

    private Map<String, List<String>> vocabularyLearningState() {
        return Map.of(
                "reviews",
                        db.queryForList(
                                "SELECT to_jsonb(r)::text FROM word_reviews r WHERE user_id=? ORDER BY id",
                                String.class,
                                learner.getId()),
                "srs",
                        db.queryForList(
                                "SELECT to_jsonb(p)::text FROM user_word_progress p WHERE user_id=? ORDER BY word_sense_id",
                                String.class,
                                learner.getId()),
                "mistakes",
                        db.queryForList(
                                "SELECT to_jsonb(m)::text FROM mistake_records m WHERE user_id=? ORDER BY id",
                                String.class,
                                learner.getId()),
                "snapshots",
                        db.queryForList(
                                "SELECT to_jsonb(s)::text FROM attempt_question_snapshots s WHERE attempt_id=? ORDER BY position",
                                String.class,
                                attempt));
    }

    private static Map<String, Object> vocabularySense(UUID id, int index, String meaning) {
        return Map.of(
                "id",
                id,
                "sense_no",
                index,
                "part_of_speech",
                "VERB",
                "cefr_level",
                "B1",
                "meaning_vi",
                meaning);
    }

    private UUID publishVocabularyDeck(String title, UUID word, UUID wordRevision, UUID sense)
            throws Exception {
        UUID deck = UUID.randomUUID();
        publish(
                deck,
                "DECK",
                Map.of(
                        "title",
                        title,
                        "level",
                        "B1",
                        "members",
                        List.of(
                                Map.of(
                                        "word_id",
                                        word,
                                        "pinned_word_revision_id",
                                        wordRevision,
                                        "word_sense_id",
                                        sense,
                                        "position",
                                        1))),
                publisher);
        return deck;
    }

    private void publishVocabularyQuestion(
            UUID sense, String mode, String prompt, List<String> options, UUID media)
            throws Exception {
        var data = new LinkedHashMap<String, Object>();
        data.put("category", "VOCABULARY");
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", mode);
        data.put("difficulty", "MEDIUM");
        data.put("option_order", "FIXED");
        data.put("prompt", prompt);
        data.put("explanation", "Recover describes returning to a normal condition.");
        data.put("word_sense_ids", List.of(sense));
        UUID correct = UUID.randomUUID();
        data.put("answer_key", Map.of("correctOptionId", correct));
        var choices = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < options.size(); i++) {
            choices.add(
                    Map.of(
                            "id",
                            i == 0 ? correct : UUID.randomUUID(),
                            "position",
                            i + 1,
                            "body",
                            options.get(i)));
        }
        data.put("options", choices);
        if (media != null) {
            data.put(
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
                                    "body",
                                    Map.of("duration_seconds", 1),
                                    "media_asset_id",
                                    media)));
        }
        publish(UUID.randomUUID(), "QUESTION", data, publisher);
    }

    @Test
    void usesSealedQuestionAfterRepublishWithoutChangingAttemptOrMistakes() throws Exception {
        assertThat(mvc.perform(get("/api/v1/ai/status")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        submit();
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(15))
                .untilAsserted(
                        () ->
                                assertThat(
                                                db.queryForObject(
                                                        "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                        Integer.class,
                                                        attempt))
                                        .isOne());

        var original = revisions.findByContentItemIdOrderByVersionNoDesc(questionItem).getFirst();
        var draft =
                authoring.createRevisionFromPublished(
                        questionItem,
                        original.getId(),
                        null,
                        "Publish replacement after attempt",
                        publisher);
        questionData.put("prompt", "They meet ___ Tuesday.");
        authoring.updateDraft(
                draft.getId(),
                draft.getVersion(),
                mapper.valueToTree(questionData),
                List.of(source),
                "Change current question",
                publisher);
        authoring.submitForReview(draft.getId(), publisher);
        authoring.approve(draft.getId(), TestReviewers.insert(db), "Fixture");
        authoring.publish(draft.getId(), publisher);

        var resultsBefore = body(practice.results(learner, attempt));
        String mistakesQuery =
                "SELECT to_jsonb(m)::text FROM mistake_records m WHERE user_id=? AND question_id=?";
        var mistakesBefore =
                db.queryForList(mistakesQuery, String.class, learner.getId(), questionItem);
        assertThat(mistakesBefore).hasSize(1);

        var response = body(ask(UUID.randomUUID()));
        assertThat(response.path("status").asText()).isEqualTo("SUCCEEDED");
        var prompt = org.mockito.ArgumentCaptor.forClass(JsonNode.class);
        verify(provider).generate(prompt.capture(), any(), any());
        assertThat(prompt.getValue().at("/trustedContext/prompt").asText())
                .isEqualTo("We meet ___ Monday.");
        assertThat(body(practice.results(learner, attempt))).isEqualTo(resultsBefore);
        assertThat(db.queryForList(mistakesQuery, String.class, learner.getId(), questionItem))
                .isEqualTo(mistakesBefore);
    }

    @Test
    void uncertainUsageIsConservativeAndNeverRedispatched() throws Exception {
        submit();
        UUID key = UUID.randomUUID();
        doThrow(new AiGeneration.Failure("AI_PROVIDER_TIMEOUT", true, "deadline"))
                .when(provider)
                .generate(any(), any(), any());
        var r = body(ask(key));
        assertThat(r.path("status").asText()).isEqualTo("UNCERTAIN");
        assertThat(body(ask(key))).isEqualTo(r);
        assertThat(
                        db.queryForObject(
                                "SELECT used_tokens FROM ai_daily_usage WHERE user_id=?",
                                Long.class,
                                learner.getId()))
                .isEqualTo(7000L);
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    void providerRateLimitSavesFailedLifecycleReleasesReservationAndReplaysIdempotently()
            throws Exception {
        submit();
        UUID key = UUID.randomUUID();
        doThrow(
                        new AiGeneration.Failure(
                                "AI_PROVIDER_RATE_LIMITED",
                                false,
                                "AI provider rate limit exceeded."))
                .when(provider)
                .generate(any(), any(), any());

        var mvcResult = ask(key);
        assertThat(mvcResult.getResponse().getStatus()).isEqualTo(200);
        var response = body(mvcResult);
        assertThat(response.path("status").asText()).isEqualTo("FAILED");
        assertThat(response.path("errorCode").asText()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(response.path("answer").isNull()).isTrue();
        assertThat(body(ask(key))).isEqualTo(response);

        var row =
                db.queryForMap(
                        "SELECT status, error_code, input_tokens, output_tokens, estimated_cost_micros FROM ai_requests WHERE user_id=? AND idempotency_key=?",
                        learner.getId(),
                        key);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("error_code")).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(row.get("input_tokens")).isEqualTo(0);
        assertThat(row.get("output_tokens")).isEqualTo(0);
        assertThat(((Number) row.get("estimated_cost_micros")).longValue()).isZero();

        var usage =
                db.queryForMap(
                        "SELECT requests, used_tokens, reserved_tokens, estimated_cost, reserved_cost FROM ai_daily_usage WHERE user_id=?",
                        learner.getId());
        assertThat(((Number) usage.get("requests")).longValue()).isOne();
        assertThat(((Number) usage.get("used_tokens")).longValue()).isZero();
        assertThat(((Number) usage.get("reserved_tokens")).longValue()).isZero();
        assertThat(((Number) usage.get("estimated_cost")).longValue()).isZero();
        assertThat(((Number) usage.get("reserved_cost")).longValue()).isZero();
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    void globalDailyAndUserTokenLimitsPreventDispatch() throws Exception {
        submit();
        try {
            db.update("UPDATE ai_quota_policies SET global_daily_requests=0 WHERE id=1");
            assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                    .isEqualTo("AI_QUOTA_EXCEEDED");
            db.update(
                    "UPDATE ai_quota_policies SET global_daily_requests=100,user_daily_tokens=6999 WHERE id=1");
            assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                    .isEqualTo("AI_QUOTA_EXCEEDED");
        } finally {
            db.update(
                    "UPDATE ai_quota_policies SET global_daily_requests=100,user_daily_tokens=70000 WHERE id=1");
        }
        verify(provider, never()).generate(any(), any(), any());
    }

    @Test
    void rejectsMalformedAnswerButKeepsKnownUsage() throws Exception {
        submit();
        UUID key = UUID.randomUUID();
        doReturn(
                        new AiGeneration.Result(
                                mapper.createObjectNode().put("summary", "invalid"),
                                "mock",
                                "fixture",
                                "v1",
                                30,
                                10))
                .when(provider)
                .generate(any(), any(), any());
        var failed = body(ask(key));
        assertThat(failed.path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("errorCode").asText()).isEqualTo("AI_INVALID_OUTPUT");
        assertThat(failed.path("answer").isNull()).isTrue();
        assertThat(
                        db.queryForObject(
                                "select used_tokens from ai_daily_usage where user_id=?",
                                Long.class,
                                learner.getId()))
                .isEqualTo(40L);
    }

    @Test
    void crashReconciliationAndDuplicateFinalization() throws Exception {
        submit();
        UUID key = UUID.randomUUID();
        var response = body(ask(key));
        UUID id = UUID.fromString(response.path("id").asText());
        db.update(
                "UPDATE ai_requests SET status='PROCESSING',response_json=null,completed_at=null,lease_until=now()-interval '1 second' WHERE id=?",
                id);
        assertThat(body(ask(key)).path("status").asText()).isEqualTo("UNCERTAIN");
        context.getBean(com.masterenglish.api.modules.aitutor.service.impl.AiRequestLedger.class)
                .finish(id, null, "AI_PROVIDER_UNAVAILABLE", false);
        assertThat(body(ask(key)).path("status").asText()).isEqualTo("UNCERTAIN");
        db.update(
                "UPDATE ai_requests SET status='RESERVED',input_tokens=0,output_tokens=0,started_at=null,completed_at=null WHERE id=?",
                id);
        assertThat(body(ask(key)).path("status").asText()).isEqualTo("FAILED");
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    void abandonedAttemptDeniedWithoutSubmitting() throws Exception {
        db.update("UPDATE attempts SET status='ABANDONED', abandoned_at=now() WHERE id=?", attempt);
        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("ATTEMPT_NOT_SUBMITTED");
        verify(provider, never()).generate(any(), any(), any());
    }

    @Test
    void concurrentReservationsKeepConnectionsFreeForResults() throws Exception {
        submit();
        var key = UUID.randomUUID();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(
                        inv -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            entered.countDown();
                            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                            return inv.callRealMethod();
                        })
                .when(provider)
                .generate(any(), any(), any());
        var active =
                practice.start(
                        other,
                        Map.of(
                                "source",
                                Map.of("type", "GRAMMAR_TOPIC", "topicId", topic),
                                "questionCount",
                                1),
                        UUID.randomUUID());
        assertThat(active.getResponse().getStatus()).isIn(200, 201);
        UUID practiceAttempt = UUID.fromString(body(active).path("id").asText());
        sampleLearningReads("baseline", practiceAttempt);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> ask(key));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(ask(key).getResponse().getStatus()).isEqualTo(202);
                assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                        .isEqualTo("AI_QUOTA_EXCEEDED");
                db.update(
                        "UPDATE ai_quota_policies SET user_concurrency=2,global_concurrency=1 WHERE id=1");
                try {
                    assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                            .isEqualTo("AI_QUOTA_EXCEEDED");
                } finally {
                    db.update(
                            "UPDATE ai_quota_policies SET user_concurrency=1,global_concurrency=3 WHERE id=1");
                }
                sampleLearningReads("provider-in-flight", practiceAttempt);
            } finally {
                release.countDown();
            }
            assertThat(body(first.get(10, TimeUnit.SECONDS)).path("status").asText())
                    .isEqualTo("SUCCEEDED");
        }
        verify(provider, times(1)).generate(any(), any(), any());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "M07_BROWSER_SMOKE",
            matches = "1")
    void actualBrowserThroughPagesProxy() throws Exception {
        var submission = submit();
        // MockMvc's csrf() replaces the chain's repository with a test/session repository.
        // Real HTTP must exercise the same cookie repository that the app uses at runtime.
        org.springframework.security.test.web.support.WebTestUtils.setCsrfTokenRepository(
                submission.getRequest(), csrfRepository);
        var web =
                java.nio.file.Path.of("../masterenglish-web").toAbsolutePath().normalize().toFile();
        var process =
                new ProcessBuilder("node", "scripts/acceptance/m07-browser.mjs")
                        .directory(web)
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                        .start();
        try (var in = process.getOutputStream()) {
            mapper.writeValue(
                    in,
                    Map.of(
                            "attempt",
                            attempt,
                            "user",
                            learner.getUsername(),
                            "password",
                            loginPassword,
                            "port",
                            context.getEnvironment().getRequiredProperty("local.server.port")));
        }
        try {
            assertThat(process.waitFor(90, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        assertThat(
                        db.queryForObject(
                                "select count(*) from ai_feedback where user_id=? and helpful",
                                Integer.class,
                                learner.getId()))
                .isOne();
    }

    void sampleLearningReads(String phase, UUID practiceAttempt) throws Exception {
        practice.results(learner, attempt);
        practice.getAttempt(other, practiceAttempt);
        long[] times = new long[12];
        long[] practiceTimes = new long[times.length];
        var os =
                (com.sun.management.OperatingSystemMXBean)
                        ManagementFactory.getOperatingSystemMXBean();
        long cpu = os.getProcessCpuTime();
        int peak = 0;
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            assertThat(practice.results(learner, attempt).getResponse().getStatus()).isEqualTo(200);
            times[i] = System.nanoTime() - start;
            start = System.nanoTime();
            assertThat(practice.getAttempt(other, practiceAttempt).getResponse().getStatus())
                    .isEqualTo(200);
            practiceTimes[i] = System.nanoTime() - start;
            peak = Math.max(peak, pool.getHikariPoolMXBean().getActiveConnections());
        }
        Arrays.sort(times);
        Arrays.sort(practiceTimes);
        System.out.printf(
                Locale.ROOT,
                "M07-SMOKE %s n=12 resultsMedianMs=%.2f resultsMaxMs=%.2f practiceMedianMs=%.2f practiceMaxMs=%.2f cpuMs=%d heapMiB=%d threads=%d hikariActiveBetweenReads=%d%n",
                phase,
                (times[5] + times[6]) / 2e6,
                times[11] / 1e6,
                (practiceTimes[5] + practiceTimes[6]) / 2e6,
                practiceTimes[11] / 1e6,
                (os.getProcessCpuTime() - cpu) / 1000000,
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / 1048576,
                ManagementFactory.getThreadMXBean().getThreadCount(),
                peak);
    }

    @Test
    void preflightRejectsCredentialWithoutReservingQuotaOrCallingProvider() throws Exception {
        var original = revisions.findByContentItemIdOrderByVersionNoDesc(questionItem).getFirst();
        var draft =
                authoring.createRevisionFromPublished(
                        questionItem,
                        original.getId(),
                        null,
                        "Preflight regression fixture",
                        publisher);
        questionData.put("explanation", "Authorization: Bearer synthetic-secret-fixture");
        authoring.updateDraft(
                draft.getId(),
                draft.getVersion(),
                mapper.valueToTree(questionData),
                List.of(source),
                "Change fixture",
                publisher);
        authoring.submitForReview(draft.getId(), publisher);
        authoring.approve(draft.getId(), TestReviewers.insert(db), "Fixture");
        authoring.publish(draft.getId(), publisher);
        startAttempt();
        submit();

        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("AI_CONTEXT_UNAVAILABLE");
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM ai_requests WHERE user_id=?",
                                Long.class,
                                learner.getId()))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM ai_daily_usage WHERE user_id=?",
                                Long.class,
                                learner.getId()))
                .isZero();
        verify(provider, never()).prepare(any(), any(), any());
        verify(provider, never()).generate(any(), any(), any());
    }

    @Test
    void measuredUsageAboveReservationIsChargedAndBlocksAnotherRequest() throws Exception {
        submit();
        doReturn(
                        new AiGeneration.Result(
                                mapper.createObjectNode(),
                                "mock",
                                "fixture",
                                "fixture-v1",
                                72000,
                                1001))
                .when(provider)
                .generate(any(), any(), any());
        assertThat(body(ask(UUID.randomUUID())).path("errorCode").asText())
                .isEqualTo("AI_INVALID_OUTPUT");
        assertThat(
                        db.queryForObject(
                                "SELECT used_tokens FROM ai_daily_usage WHERE user_id=?",
                                Long.class,
                                learner.getId()))
                .isEqualTo(73001L);
        assertThat(body(ask(UUID.randomUUID())).path("code").asText())
                .isEqualTo("AI_QUOTA_EXCEEDED");
        verify(provider).generate(any(), any(), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void ledgerRechecksAuthorizationAfterQuotaReservation(boolean switchOffFlag) throws Exception {
        submit();
        UUID requestId = UUID.randomUUID();
        var ledger =
                context.getBean(
                        com.masterenglish.api.modules.aitutor.service.impl.AiRequestLedger.class);
        var request =
                new com.masterenglish.api.modules.aitutor.dto.request.ExplainQuestionRequest(
                        attempt,
                        snapshot,
                        com.masterenglish.api.modules.aitutor.dto.request.ExplainQuestionRequest
                                .Intent.EXPLAIN_MISTAKE,
                        "vi");
        var provenance =
                context.getBean(com.masterenglish.api.common.events.ResultsEvents.class)
                        .getTutorContext(learner.getId(), attempt, snapshot)
                        .sourceRevisionIds();
        ledger.reserve(
                requestId,
                learner.getId(),
                UUID.randomUUID(),
                request,
                "a".repeat(64),
                "b".repeat(64));
        try {
            if (switchOffFlag) flag(false);
            else license(false);
            assertThatThrownBy(() -> ledger.start(requestId, provenance))
                    .isInstanceOfSatisfying(
                            com.masterenglish.api.common.error.BusinessException.class,
                            error ->
                                    assertThat(error.getErrorCode().name())
                                            .isEqualTo(
                                                    switchOffFlag
                                                            ? "AI_DISABLED"
                                                            : "AI_CONTENT_NOT_ALLOWED"));
            assertThat(
                            db.queryForObject(
                                    "SELECT status FROM ai_requests WHERE id=?",
                                    String.class,
                                    requestId))
                    .isEqualTo("RESERVED");
            verify(provider, never()).generate(any(), any(), any());
        } finally {
            flag(true);
            ledger.finish(requestId, null, "AI_CONTENT_NOT_ALLOWED", false);
        }
    }

    @Test
    void aiGrantRequiresSystemAdminAndTracksChangesToPermissionBasis() throws Exception {
        var systemAdmin = principal(3);
        var contentAdmin = principal(2);
        String path = "/api/v1/admin/content/sources/" + source;
        license(false);
        setPermission(path, contentAdmin, true)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(403));
        setPermission(path, systemAdmin, true)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(204));
        assertThat(aiAllowed()).isTrue();

        updateSource(path, contentAdmin, "SELF_AUTHORED", "ACTIVE");
        assertThat(aiAllowed()).isTrue();
        updateSource(path, contentAdmin, "UPDATED_LICENSE", "ACTIVE");
        assertThat(aiAllowed()).isFalse();

        setPermission(path, systemAdmin, true)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(204));
        updateSource(path, contentAdmin, "UPDATED_LICENSE", "ARCHIVED");
        updateSource(path, contentAdmin, "UPDATED_LICENSE", "ACTIVE");
        assertThat(aiAllowed()).isFalse();

        setPermission(path, systemAdmin, true)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(204));
        setPermission(path, systemAdmin, false)
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(204));
        assertThat(aiAllowed()).isFalse();
        assertThat(
                        db.queryForObject(
                                """
                SELECT count(*) FROM audit_logs
                WHERE entity_id = ? AND action = 'CONTENT_SOURCE_AI_REVOKED'
                """,
                                Long.class,
                                source))
                .isEqualTo(3);
    }

    @Test
    void permissionGrantAndConcurrentLicenseEditUseTheSameSourceLock() throws Exception {
        var systemAdmin = principal(3);
        var contentAdmin = principal(2);
        String path = "/api/v1/admin/content/sources/" + source;
        license(false);
        var manager =
                context.getBean(org.springframework.transaction.PlatformTransactionManager.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(manager);
        var grantWritten = new CountDownLatch(1);
        var releaseGrant = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var grant =
                    pool.submit(
                            () ->
                                    tx.executeWithoutResult(
                                            status -> {
                                                try {
                                                    setPermission(path, systemAdmin, true)
                                                            .andExpect(
                                                                    result ->
                                                                            assertThat(
                                                                                            result.getResponse()
                                                                                                    .getStatus())
                                                                                    .isEqualTo(
                                                                                            204));
                                                    grantWritten.countDown();
                                                    assertThat(
                                                                    releaseGrant.await(
                                                                            12, TimeUnit.SECONDS))
                                                            .isTrue();
                                                } catch (Exception error) {
                                                    throw new IllegalStateException(error);
                                                }
                                            }));
            try {
                assertThat(grantWritten.await(10, TimeUnit.SECONDS)).isTrue();
                var edit =
                        pool.submit(
                                () -> {
                                    updateSource(path, contentAdmin, "NEW_LICENSE", "ACTIVE");
                                    return null;
                                });
                assertThatThrownBy(() -> edit.get(200, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                releaseGrant.countDown();
                grant.get(10, TimeUnit.SECONDS);
                edit.get(10, TimeUnit.SECONDS);
                assertThat(aiAllowed()).isFalse();
                assertThat(
                                db.queryForObject(
                                        "SELECT license_code FROM content_sources WHERE id=?",
                                        String.class,
                                        source))
                        .isEqualTo("NEW_LICENSE");
                assertThat(
                                db.queryForObject(
                                        """
                        SELECT count(*) FROM audit_logs
                        WHERE entity_id=? AND action='CONTENT_SOURCE_AI_REVOKED'
                          AND actor_user_id=? AND reason IS NOT NULL AND created_at IS NOT NULL
                        """,
                                        Long.class,
                                        source,
                                        contentAdmin.getId()))
                        .isOne();
            } finally {
                releaseGrant.countDown();
            }
        }
    }

    private boolean aiAllowed() {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT ai_processing_allowed FROM content_sources WHERE id=?",
                        Boolean.class,
                        source));
    }

    private ResultActions setPermission(String path, UserPrincipal admin, boolean allowed)
            throws Exception {
        return mvc.perform(
                put(path + "/ai-permission")
                        .with(user(admin))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                        {"allowed":%s,"reason":"Approved synthetic fixture decision"}
                        """
                                        .formatted(allowed)));
    }

    private void updateSource(String path, UserPrincipal admin, String license, String status)
            throws Exception {
        mvc.perform(
                        put(path)
                                .with(user(admin))
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                        {"title":"Updated display title","sourceType":"SELF_AUTHORED",
                         "author":"Test","licenseCode":"%s","attribution":"Test",
                         "permissionNote":"Synthetic local evaluation only","status":"%s"}
                        """
                                                .formatted(license, status)))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isEqualTo(200));
    }
}
