package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestReviewers;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@RecordApplicationEvents
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttemptStartTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");
    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;
    @Autowired private ApplicationEvents applicationEvents;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        User user =
                new User(
                        "start-" + suffix() + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Start",
                        "Learner");
        user.addRole(learnerRole);
        user.markEmailVerified(Instant.now());
        user = userRepository.saveAndFlush(user);
        learner = UserPrincipal.create(user);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void createdReturns201WithLocation() throws Exception {
        String body =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(practiceSetBody(S01)))
                        .andExpect(status().isCreated())
                        .andExpect(header().exists("Location"))
                        .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                        .andExpect(jsonPath("$.totalCount").value(24))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        String id = mapper.readTree(body).path("id").asText();
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S02)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("VOCABULARY"))
                .andExpect(jsonPath("$.totalCount").value(3));
        assertThat(id).isNotBlank();
    }

    @Test
    void replaySameKey200() throws Exception {
        String key = UUID.randomUUID().toString();
        String created =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", key)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(practiceSetBody(S01)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        String replayed =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", key.toUpperCase())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\"},\"mode\":\"PRACTICE\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertThat(mapper.readTree(replayed).path("id").asText())
                .isEqualTo(mapper.readTree(created).path("id").asText());
    }

    @Test
    void differentPayload409() throws Exception {
        String key = UUID.randomUUID().toString();
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isCreated());

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S02)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void missingKey400() throws Exception {
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", "not-a-uuid")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", "1-1-1-1-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void invalidMode400WithModeField() throws Exception {
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                + S01
                                                + "\"},\"mode\":\"TIMED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("mode"));
    }

    @Test
    void toeicPartFilteredPracticeWithTimeLimitAndIdempotency() throws Exception {
        String key = UUID.randomUUID().toString();
        String body =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", key)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\",\"partNumbers\":[1,5]},\"mode\":\"PRACTICE\",\"timeLimitSeconds\":900}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.attemptMode").value("PRACTICE"))
                        .andExpect(jsonPath("$.totalCount").value(5))
                        .andExpect(jsonPath("$.groups.length()").value(0))
                        .andExpect(jsonPath("$.questions[0].partNumber").value(1))
                        .andExpect(jsonPath("$.questions[2].partNumber").value(5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode created = mapper.readTree(body);
        UUID attemptId = UUID.fromString(created.path("id").asText());
        Instant startedAt = Instant.parse(created.path("startedAt").asText());
        Instant deadlineAt = Instant.parse(created.path("deadlineAt").asText());
        assertThat(deadlineAt).isEqualTo(startedAt.plusSeconds(900));

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT time_limit_seconds, source_config::text AS source_config FROM attempts WHERE id = ?",
                        attemptId);
        assertThat(row.get("time_limit_seconds")).isEqualTo(900);
        assertThat(mapper.readTree(row.get("source_config").toString()).path("selectedParts"))
                .hasSize(2);

        // Replay with reordered partNumbers returns 200 for the same attempt
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                + S01
                                                + "\",\"partNumbers\":[5,1]},\"mode\":\"PRACTICE\",\"timeLimitSeconds\":900}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(attemptId.toString()));
    }

    @Test
    void examModeStartsWithSetTimeLimitOrDefault7200() throws Exception {
        String defaultExamBody =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\"},\"mode\":\"EXAM\"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.attemptMode").value("EXAM"))
                        .andExpect(jsonPath("$.totalCount").value(24))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode defaultExam = mapper.readTree(defaultExamBody);
        assertThat(Instant.parse(defaultExam.path("deadlineAt").asText()))
                .isEqualTo(Instant.parse(defaultExam.path("startedAt").asText()).plusSeconds(7200));

        // Create a TOEIC set with an explicit 3600s time_limit_seconds
        UUID timedSetId = UUID.randomUUID();
        UUID timedRevId = UUID.randomUUID();
        UUID authorId = UUID.fromString("e5000000-0001-4000-8000-000000000001");
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'PRACTICE_SET', ?)",
                timedSetId,
                authorId);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at, published_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'PUBLISHED', ?, ?, NOW(), NOW())",
                timedRevId,
                timedSetId,
                authorId,
                authorId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?",
                timedRevId,
                timedSetId);
        jdbc.update(
                "INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config, time_limit_seconds)"
                        + " VALUES (?, ?, 'TOEIC', 'Timed TOEIC Set', 'FIXED', '{}'::jsonb, 3600)",
                timedSetId,
                timedRevId);
        jdbc.update(
                "INSERT INTO set_items (id, set_id, position, question_id, group_id)"
                        + " VALUES (?, ?, 1, 'e5000000-0010-4000-8000-000000000001', NULL)",
                UUID.randomUUID(),
                timedSetId);

        String customExamBody =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + timedSetId
                                                        + "\"},\"mode\":\"EXAM\"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.attemptMode").value("EXAM"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode customExam = mapper.readTree(customExamBody);
        assertThat(Instant.parse(customExam.path("deadlineAt").asText()))
                .isEqualTo(Instant.parse(customExam.path("startedAt").asText()).plusSeconds(3600));
    }

    @Test
    void rejectsInvalidPartNumbersAndTimeLimitCombinations() throws Exception {
        for (String payload :
                List.of(
                        // empty partNumbers
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\",\"partNumbers\":[]},\"mode\":\"PRACTICE\"}",
                        // duplicate partNumbers
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\",\"partNumbers\":[1,1]},\"mode\":\"PRACTICE\"}",
                        // out of range partNumber
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\",\"partNumbers\":[8]},\"mode\":\"PRACTICE\"}",
                        // partNumbers in EXAM mode
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\",\"partNumbers\":[1]},\"mode\":\"EXAM\"}",
                        // partNumbers on GRAMMAR_TOPIC
                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                + T01
                                + "\",\"partNumbers\":[1]},\"questionCount\":2}",
                        // timeLimitSeconds below min (59s)
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\"},\"mode\":\"PRACTICE\",\"timeLimitSeconds\":59}",
                        // timeLimitSeconds above max (14401s)
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\"},\"mode\":\"PRACTICE\",\"timeLimitSeconds\":14401}",
                        // timeLimitSeconds in EXAM mode
                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                + S01
                                + "\"},\"mode\":\"EXAM\",\"timeLimitSeconds\":900}",
                        // EXAM mode on GRAMMAR_TOPIC
                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                + T01
                                + "\"},\"questionCount\":2,\"mode\":\"EXAM\"}",
                        // EXAM mode on MIXED_GRAMMAR
                        "{\"source\":{\"type\":\"MIXED_GRAMMAR\",\"topicIds\":[\""
                                + T01
                                + "\"]},\"questionCount\":2,\"mode\":\"EXAM\"}",
                        // EXAM mode on MISTAKES
                        "{\"source\":{\"type\":\"MISTAKES\",\"mistakeIds\":[\""
                                + UUID.randomUUID()
                                + "\"]},\"mode\":\"EXAM\"}")) {
            mockMvc.perform(
                            post("/api/v1/attempts")
                                    .with(user(learner))
                                    .with(csrf())
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void limitFiveWithActiveIds() throws Exception {
        List<String> createdIds = new ArrayList<>();
        String fifthKey = null;
        for (int i = 0; i < 5; i++) {
            String key = UUID.randomUUID().toString();
            if (i == 4) {
                fifthKey = key;
            }
            createdIds.add(startS01(key).toString());
        }

        // Replay 5th key succeeds with 200 before open-attempt limit check
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", fifthKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isOk());

        // 6th new key is rejected with OPEN_ATTEMPT_LIMIT_REACHED and activeAttemptIds
        String errBody =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(practiceSetBody(S01)))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("OPEN_ATTEMPT_LIMIT_REACHED"))
                        .andExpect(jsonPath("$.openAttemptCount").value(5))
                        .andExpect(jsonPath("$.maxOpenAttempts").value(5))
                        .andExpect(jsonPath("$.activeAttemptIds.length()").value(5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        JsonNode returnedIds = mapper.readTree(errBody).path("activeAttemptIds");
        List<String> actual = new ArrayList<>();
        returnedIds.forEach(n -> actual.add(n.asText()));
        assertThat(actual).containsExactlyInAnyOrderElementsOf(createdIds);
    }

    @Test
    void lazyAbandonBeforeCount() throws Exception {
        List<UUID> createdIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            createdIds.add(startS01(UUID.randomUUID().toString()));
        }
        UUID idleAttempt = createdIds.getFirst();
        jdbc.update(
                "UPDATE attempts SET last_active_at = NOW() - INTERVAL '8 days' WHERE id = ?",
                idleAttempt);

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isCreated());

        String statusAfter =
                jdbc.queryForObject(
                        "SELECT status FROM attempts WHERE id = ?", String.class, idleAttempt);
        assertThat(statusAfter).isEqualTo("ABANDONED");
    }

    @Test
    void timedOverdueIsAutoSubmittedOnStart() throws Exception {
        List<UUID> createdIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            createdIds.add(startS01(UUID.randomUUID().toString()));
        }
        UUID overdueAttempt = createdIds.getFirst();
        Instant startedAt =
                Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                overdueAttempt);

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isCreated());

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT status, submit_reason, effective_finished_at FROM attempts WHERE id = ?",
                        overdueAttempt);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("submit_reason")).isEqualTo("TIME_LIMIT");
        assertThat(((Timestamp) row.get("effective_finished_at")).toInstant())
                .isEqualTo(deadlineAt);
        assertThat(
                        applicationEvents.stream(AttemptSubmitted.class)
                                .filter(e -> e.attemptId().equals(overdueAttempt))
                                .toList())
                .hasSize(1);
    }

    @Test
    void rollbackOnInsufficientKeepsAbandonUndone() throws Exception {
        UUID idleAttempt = startS01(UUID.randomUUID().toString());
        jdbc.update(
                "UPDATE attempts SET last_active_at = NOW() - INTERVAL '8 days' WHERE id = ?",
                idleAttempt);

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                + T01
                                                + "\"},\"questionCount\":50}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_QUESTIONS"));

        String statusAfter =
                jdbc.queryForObject(
                        "SELECT status FROM attempts WHERE id = ?", String.class, idleAttempt);
        assertThat(statusAfter).isEqualTo("IN_PROGRESS");
    }

    @Test
    void grammarTopicAndMixed() throws Exception {
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                + T01
                                                + "\"},\"questionCount\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("GRAMMAR"))
                .andExpect(jsonPath("$.source.type").value("GRAMMAR_TOPIC"))
                .andExpect(jsonPath("$.totalCount").value(2));

        UUID extraTopic = publishExtraGrammarTopicWithQuestions();
        String mixedBody =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"MIXED_GRAMMAR\",\"topicIds\":[\""
                                                        + extraTopic
                                                        + "\",\""
                                                        + T01
                                                        + "\"]},\"questionCount\":3}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.category").value("GRAMMAR"))
                        .andExpect(jsonPath("$.source.type").value("MIXED_GRAMMAR"))
                        .andExpect(jsonPath("$.totalCount").value(3))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        UUID mixedId = UUID.fromString(mapper.readTree(mixedBody).path("id").asText());
        Integer sourceTopicsCount =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempt_source_topics WHERE attempt_id = ?",
                        Integer.class,
                        mixedId);
        assertThat(sourceTopicsCount).isEqualTo(2);
    }

    /**
     * Attempts stored by the V13 engine kept the V13 hash, which had another form. The same
     * Idempotency-Key and payload must replay them, for both grammar sources, and a different count
     * must still conflict.
     */
    @Test
    void v13StoredHashStillReplays() throws Exception {
        UUID extraTopic = publishExtraGrammarTopicWithQuestions();
        String topicKey = UUID.randomUUID().toString();
        String topicBody =
                "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                        + T01
                        + "\"},\"questionCount\":2}";
        String mixedKey = UUID.randomUUID().toString();
        String mixedBody =
                "{\"source\":{\"type\":\"MIXED_GRAMMAR\",\"topicIds\":[\""
                        + T01
                        + "\",\""
                        + extraTopic
                        + "\"]},\"questionCount\":3}";
        String topicId = startGrammar(topicKey, topicBody, 201);
        String mixedId = startGrammar(mixedKey, mixedBody, 201);

        setStoredHash(topicId, sha256Hex("GRAMMAR_TOPIC|" + T01 + "|2"));
        List<UUID> natural = Stream.of(T01, extraTopic).sorted().toList();
        setStoredHash(mixedId, sha256Hex("MIXED_GRAMMAR|" + natural + "|3"));

        assertThat(startGrammar(topicKey, topicBody, 200)).isEqualTo(topicId);
        assertThat(startGrammar(mixedKey, mixedBody, 200)).isEqualTo(mixedId);
        startGrammar(
                topicKey, topicBody.replace("\"questionCount\":2", "\"questionCount\":1"), 409);
    }

    @Test
    void replayOverdueTimedAttemptAutoSubmitsWithTimeLimit() throws Exception {
        String key = UUID.randomUUID().toString();
        UUID attemptId = startS01(key);
        Instant startedAt = Instant.now().minus(90, ChronoUnit.MINUTES);
        Instant deadlineAt = startedAt.plus(3600, ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE attempts SET started_at = ?, deadline_at = ?, time_limit_seconds = 3600 WHERE id = ?",
                Timestamp.from(startedAt),
                Timestamp.from(deadlineAt),
                attemptId);

        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(user(learner))
                                .with(csrf())
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(practiceSetBody(S01)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(attemptId.toString()))
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        Map<String, Object> row =
                jdbc.queryForMap(
                        "SELECT status, submit_reason FROM attempts WHERE id = ?", attemptId);
        assertThat(row.get("status")).isEqualTo("SUBMITTED");
        assertThat(row.get("submit_reason")).isEqualTo("TIME_LIMIT");
    }

    @Test
    void oversizedSourceTypeReturns400WithoutEchoingInput() throws Exception {
        String oversized = "X".repeat(1500);
        String body =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\""
                                                        + oversized
                                                        + "\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\"}}"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(body).doesNotContain(oversized);
    }

    private UUID startS01(String key) throws Exception {
        String response =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", key)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(practiceSetBody(S01)))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return UUID.fromString(mapper.readTree(response).path("id").asText());
    }

    private UUID publishExtraGrammarTopicWithQuestions() {
        UUID author = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)"
                        + " VALUES (?, ?, ?, 'Auth', 'Or', 'ACTIVE', NOW())",
                author,
                "author-" + suffix() + "@example.com",
                "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 2)", author);
        UUID src =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Mixed test source",
                                "SELF_AUTHORED",
                                null,
                                "Author",
                                "SELF_AUTHORED",
                                null,
                                "Attribution",
                                "Permission",
                                author)
                        .getId();

        UUID topic = UUID.randomUUID();
        publishItem(
                topic,
                "GRAMMAR_TOPIC",
                "{\"slug\":\"extra-topic-"
                        + suffix()
                        + "\",\"name\":\"Extra topic\",\"description\":\"Desc\",\"difficulty\":\"BASIC\",\"sort_order\":99}",
                src,
                author);

        for (int i = 0; i < 2; i++) {
            Map<String, Object> data = new LinkedHashMap<>();
            UUID correct = UUID.randomUUID();
            UUID wrong = UUID.randomUUID();
            data.put("category", "GRAMMAR");
            data.put("part_number", null);
            data.put("question_type_code", "SINGLE_CHOICE");
            data.put("practice_mode", "STANDARD");
            data.put("difficulty", "EASY");
            data.put("prompt", "Extra mixed question " + suffix());
            data.put("group", null);
            data.put(
                    "options",
                    List.of(
                            Map.of("id", correct.toString(), "position", 1, "body", "right"),
                            Map.of("id", wrong.toString(), "position", 2, "body", "wrong")));
            data.put("answer_key", Map.of("correctOptionId", correct.toString()));
            data.put("explanation", "Explanation.");
            data.put("materials", List.of());
            data.put("topic_ids", List.of(topic.toString()));
            data.put("word_sense_ids", List.of());
            try {
                publishItem(
                        UUID.randomUUID(),
                        "QUESTION",
                        mapper.writeValueAsString(data),
                        src,
                        author);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return topic;
    }

    private void publishItem(UUID item, String type, String snapshot, UUID sourceId, UUID author) {
        authoring.createItemWithDraft(item, type, author, null, null, snapshot, "draft", sourceId);
        UUID draftId = revisions.findByContentItemIdOrderByVersionNoDesc(item).getFirst().getId();
        UUID inReviewId = authoring.submitForReview(draftId, author).getId();
        UUID approvedId =
                authoring.approve(inReviewId, TestReviewers.insert(jdbc), "Verified").getId();
        authoring.publish(approvedId, author);
    }

    private static String practiceSetBody(UUID setId) {
        return "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\"" + setId + "\"}}";
    }

    private String startGrammar(String key, String body, int expectedStatus) throws Exception {
        String response =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
                                        .with(csrf())
                                        .header("Idempotency-Key", key)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().is(expectedStatus))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return mapper.readTree(response).path("id").asText();
    }

    private void setStoredHash(String attemptId, String hash) {
        jdbc.update(
                "UPDATE attempts SET request_hash = ? WHERE id = ?",
                hash,
                UUID.fromString(attemptId));
    }

    private static String sha256Hex(String text) throws Exception {
        return HexFormat.of()
                .formatHex(
                        MessageDigest.getInstance("SHA-256")
                                .digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
