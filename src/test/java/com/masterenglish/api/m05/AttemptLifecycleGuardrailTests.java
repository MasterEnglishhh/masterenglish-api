package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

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
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Verifies R4 (5 open attempts ceiling, lazy abandon, rollback) and S2 (no EXPIRED state). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttemptLifecycleGuardrailTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");
    private static final UUID S03 = UUID.fromString("e5000000-0030-4000-8000-000000000003");
    private static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private ContentAuthoringService authoring;
    @Autowired private ContentRevisionRepository revisions;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private UserPrincipal learner;
    private UUID learnerId;
    private UUID extraTopic;

    @BeforeEach
    void setUp() throws Exception {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        User u = new User("guard-" + UUID.randomUUID() + "@example.com", "x", "Guard", "Rail");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        u = userRepository.saveAndFlush(u);
        learnerId = u.getId();
        learner = UserPrincipal.create(u);
        extraTopic = publishExtraGrammarTopic();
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
    void sixthOpenAttemptRejectedAndLazyAbandonGuardrailsHold() throws Exception {
        List<String> openIds = new ArrayList<>();
        openIds.add(idOf(api.startPracticeSet(learner, S01, null, UUID.randomUUID())));
        openIds.add(idOf(api.startPracticeSet(learner, S02, null, UUID.randomUUID())));
        openIds.add(idOf(api.startPracticeSet(learner, S03, null, UUID.randomUUID())));
        openIds.add(
                idOf(
                        api.start(
                                learner,
                                Map.of(
                                        "source",
                                        Map.of("type", "GRAMMAR_TOPIC", "topicId", T01),
                                        "questionCount",
                                        1),
                                UUID.randomUUID())));
        openIds.add(
                idOf(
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
                                        2),
                                UUID.randomUUID())));

        // 6th open attempt -> 409 OPEN_ATTEMPT_LIMIT_REACHED with exact 5 ids
        MvcResult sixth = api.startPracticeSet(learner, S01, null, UUID.randomUUID());
        assertThat(sixth.getResponse().getStatus()).isEqualTo(409);
        JsonNode sixthJson = mapper.readTree(sixth.getResponse().getContentAsString());
        assertThat(sixthJson.path("code").asText()).isEqualTo("OPEN_ATTEMPT_LIMIT_REACHED");
        assertThat(sixthJson.path("openAttemptCount").asInt()).isEqualTo(5);
        assertThat(sixthJson.path("maxOpenAttempts").asInt()).isEqualTo(5);
        List<String> reportedIds = new ArrayList<>();
        sixthJson.path("activeAttemptIds").forEach(n -> reportedIds.add(n.asText()));
        assertThat(reportedIds).containsExactlyInAnyOrderElementsOf(openIds);
        assertThat(countAttempts()).isEqualTo(5);

        // Boundary: 7 days minus 1 minute -> NOT abandoned yet
        UUID oldestId = UUID.fromString(openIds.get(0));
        jdbc.update(
                "UPDATE attempts SET last_active_at = now() - interval '7 days' + interval '1 minute'"
                        + " WHERE id = ?",
                oldestId);
        MvcResult boundaryRes = api.startPracticeSet(learner, S01, null, UUID.randomUUID());
        assertThat(boundaryRes.getResponse().getStatus()).isEqualTo(409);
        assertThat(statusOf(oldestId)).isEqualTo("IN_PROGRESS");

        // Stale (8 days) + insufficient questions -> abandon rolls back cleanly
        jdbc.update(
                "UPDATE attempts SET last_active_at = now() - interval '8 days' WHERE id = ?",
                oldestId);
        MvcResult failStart =
                api.start(
                        learner,
                        Map.of(
                                "source",
                                Map.of("type", "GRAMMAR_TOPIC", "topicId", T01),
                                "questionCount",
                                100),
                        UUID.randomUUID());
        assertThat(failStart.getResponse().getStatus()).isEqualTo(409);
        assertThat(
                        mapper.readTree(failStart.getResponse().getContentAsString())
                                .path("code")
                                .asText())
                .isEqualTo("INSUFFICIENT_QUESTIONS");
        assertThat(statusOf(oldestId)).isEqualTo("IN_PROGRESS");

        // Stale (8 days) + valid start -> oldest abandoned lazily, new created (5 IN_PROGRESS
        // total)
        MvcResult seventh = api.startPracticeSet(learner, S01, null, UUID.randomUUID());
        assertThat(seventh.getResponse().getStatus()).isEqualTo(201);
        assertThat(statusOf(oldestId)).isEqualTo("ABANDONED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT abandoned_at IS NOT NULL FROM attempts WHERE id = ?",
                                Boolean.class,
                                oldestId))
                .isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempts WHERE user_id = ? AND status ="
                                        + " 'IN_PROGRESS'",
                                Integer.class,
                                learnerId))
                .isEqualTo(5);
        MvcResult getAbandoned = api.getAttempt(learner, oldestId);
        assertThat(getAbandoned.getResponse().getStatus()).isEqualTo(200);
        assertThat(
                        mapper.readTree(getAbandoned.getResponse().getContentAsString())
                                .path("status")
                                .asText())
                .isEqualTo("ABANDONED");
    }

    @Test
    void noExpiredAnywhere() throws Exception {
        List<String> defs =
                jdbc.queryForList(
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid ="
                                + " 'attempts'::regclass AND contype = 'c'",
                        String.class);
        assertThat(defs).noneMatch(d -> d.toUpperCase().contains("EXPIRED"));

        UUID attemptId =
                UUID.fromString(idOf(api.startPracticeSet(learner, S01, null, UUID.randomUUID())));
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE attempts SET status = 'EXPIRED' WHERE id = ?",
                                        attemptId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        ex -> {
                            Throwable cause =
                                    org.springframework.core.NestedExceptionUtils
                                            .getMostSpecificCause(ex);
                            assertThat(cause).isInstanceOf(SQLException.class);
                            assertThat(((SQLException) cause).getSQLState()).isEqualTo("23514");
                            assertThat(cause.getMessage()).contains("attempts_c16");
                        });
    }

    private UUID publishExtraGrammarTopic() throws Exception {
        User admin =
                new User("guard-admin-" + UUID.randomUUID() + "@example.com", "x", "Ad", "Min");
        admin.addRole(entityManager.find(Role.class, (short) 2));
        admin.markEmailVerified(Instant.now());
        admin = userRepository.saveAndFlush(admin);

        UUID src =
                authoring
                        .createSource(
                                UUID.randomUUID(),
                                "Guard Src",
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
                                "guard-topic-" + UUID.randomUUID().toString().substring(0, 8),
                                "name",
                                "Guard Topic",
                                "description",
                                "Desc",
                                "difficulty",
                                "BASIC",
                                "sort_order",
                                2)),
                src,
                admin.getId());

        UUID c = UUID.randomUUID();
        UUID w = UUID.randomUUID();
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("category", "GRAMMAR");
        q.put("part_number", null);
        q.put("question_type_code", "SINGLE_CHOICE");
        q.put("practice_mode", "STANDARD");
        q.put("difficulty", "EASY");
        q.put("prompt", "Extra grammar question " + UUID.randomUUID().toString().substring(0, 6));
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
                UUID.randomUUID(), "QUESTION", mapper.writeValueAsString(q), src, admin.getId());
        return topic;
    }

    private void publishItem(UUID item, String type, String json, UUID src, UUID actor) {
        authoring.createItemWithDraft(item, type, actor, null, null, json, "seed", src);
        UUID rev = revisions.findByContentItemIdOrderByVersionNoDesc(item).get(0).getId();
        authoring.submitForReview(rev, actor);
        authoring.approve(rev, TestReviewers.insert(jdbc), "ok");
        authoring.publish(rev, actor);
    }

    private String idOf(MvcResult res) throws Exception {
        assertThat(res.getResponse().getStatus()).isIn(200, 201);
        return mapper.readTree(res.getResponse().getContentAsString()).path("id").asText();
    }

    private int countAttempts() {
        Integer c =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempts WHERE user_id = ?",
                        Integer.class,
                        learnerId);
        return c != null ? c : 0;
    }

    private String statusOf(UUID attemptId) {
        return jdbc.queryForObject(
                "SELECT status FROM attempts WHERE id = ?", String.class, attemptId);
    }
}
