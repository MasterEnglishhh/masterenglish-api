package com.masterenglish.api.m06;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.*;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.notifications.repository.NotificationPreferenceRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class M06MistakeApiTests {
    static final UUID SET = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    @Autowired Flyway flyway;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired EntityManager entities;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @MockitoSpyBean MistakeRecordRepository mistakes;
    @MockitoSpyBean QuestionRepository questions;
    @MockitoSpyBean NotificationPreferenceRepository preferences;
    final ObjectMapper json = new ObjectMapper();
    MockMvc mvc;
    M05Api api;
    UserPrincipal owner;

    @BeforeEach
    void setup() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        api = new M05Api(mvc);
        owner = account();
    }

    @AfterEach
    void awaitEvents() {
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND status<>'FAILED'",
                                                Integer.class)
                                        == 0);
    }

    UserPrincipal account() {
        var u = new User("m06-" + UUID.randomUUID() + "@example.com", "x", "M06", "Test");
        u.addRole(entities.find(Role.class, (short) 1));
        u.markEmailVerified(java.time.Instant.now());
        return UserPrincipal.create(users.saveAndFlush(u));
    }

    JsonNode read(MvcResult result, int expected) throws Exception {
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(expected);
        return json.readTree(result.getResponse().getContentAsString());
    }

    JsonNode wrongAttempt() throws Exception {
        JsonNode started =
                read(api.startPracticeSet(owner, SET, "PRACTICE", UUID.randomUUID()), 201);
        UUID id = UUID.fromString(started.path("id").asText());
        read(api.submit(owner, id), 200);
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                id)
                                        == 1);
        return started;
    }

    List<UUID> groupMistakes(UUID attempt) {
        return jdbc.queryForList(
                "SELECT m.id FROM mistake_records m JOIN attempt_question_snapshots s ON s.id=m.source_snapshot_id WHERE m.user_id=? AND s.attempt_id=? AND s.part_number=3 ORDER BY s.position",
                UUID.class,
                owner.getId(),
                attempt);
    }

    Map<String, Object> body(List<UUID> ids) {
        return Map.of("source", Map.of("type", "MISTAKES", "mistakeIds", ids), "mode", "PRACTICE");
    }

    void correctAndSubmit(UUID id) throws Exception {
        jdbc.update(
                """
                UPDATE attempt_answers a SET selected_option_id=(s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid,answered_at=now()
                FROM attempt_question_snapshots s WHERE s.attempt_id=a.attempt_id AND s.position=a.question_position
                AND a.attempt_id=?
                """,
                id);
        read(api.submit(owner, id), 200);
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                id)
                                        == 1);
    }

    @Test
    void preferenceSqlFailureStillReturnsReportWithFallbackTimezone() throws Exception {
        doAnswer(
                        call -> {
                            jdbc.execute("SELECT 1/0");
                            return call.callRealMethod();
                        })
                .when(preferences)
                .findById(owner.getId());
        try {
            var report =
                    read(
                            mvc.perform(
                                            get("/api/v1/attempts/statistics/overview")
                                                    .with(user(owner)))
                                    .andReturn(),
                            200);
            assertThat(report.path("period").path("timezone").asText())
                    .isEqualTo("Asia/Ho_Chi_Minh");
            read(mvc.perform(get("/api/v1/attempts").with(user(owner))).andReturn(), 200);
        } finally {
            reset(preferences);
        }
    }

    @Test
    void replacedGroupChildDoesNotInvalidateCurrentGroupButCannotBeSelected() throws Exception {
        UUID original = UUID.fromString(wrongAttempt().path("id").asText());
        var ids = groupMistakes(original);
        UUID retired =
                jdbc.queryForObject(
                        "SELECT question_id FROM mistake_records WHERE id=?",
                        UUID.class,
                        ids.getFirst());
        var old =
                jdbc.queryForMap(
                        "SELECT group_id,group_position FROM questions WHERE id=?", retired);
        var replacement =
                jdbc.queryForMap(
                        "SELECT id,group_id,group_position FROM questions WHERE part_number=4 AND in_current_group ORDER BY group_position LIMIT 1");
        jdbc.update("UPDATE questions SET in_current_group=false WHERE id=?", retired);
        jdbc.update(
                "UPDATE questions SET group_id=?,group_position=?,part_number=3 WHERE id=?",
                old.get("group_id"),
                old.get("group_position"),
                replacement.get("id"));
        try {
            var list =
                    read(
                            mvc.perform(
                                            get("/api/v1/learning/mistakes")
                                                    .param("partNumber", "3")
                                                    .with(user(owner)))
                                    .andReturn(),
                            200);
            for (var item : list.path("items"))
                if (item.path("id").asText().equals(ids.get(1).toString()))
                    assertThat(item.path("canPractice").asBoolean()).isTrue();
            var started = read(api.start(owner, body(List.of(ids.get(1))), UUID.randomUUID()), 201);
            assertThat(started.path("totalCount").asInt()).isEqualTo(3);
            read(api.start(owner, body(List.of(ids.getFirst())), UUID.randomUUID()), 409);
        } finally {
            jdbc.update(
                    "UPDATE questions SET group_id=?,group_position=?,part_number=4 WHERE id=?",
                    replacement.get("group_id"),
                    replacement.get("group_position"),
                    replacement.get("id"));
            jdbc.update("UPDATE questions SET in_current_group=true WHERE id=?", retired);
        }
    }

    @Test
    void typeDisabledBetweenDiscoveryAndSealFailsWithoutCreatingAnAttempt() throws Exception {
        UUID original = UUID.fromString(wrongAttempt().path("id").asText());
        List<UUID> ids = groupMistakes(original).subList(0, 2);
        String type =
                jdbc.queryForObject(
                        "SELECT q.question_type_code FROM questions q JOIN mistake_records m ON m.question_id=q.id WHERE m.id=?",
                        String.class,
                        ids.getFirst());
        var found =
                questions.findMistakeSources(
                        jdbc.queryForList(
                                "SELECT question_id FROM mistake_records WHERE id IN (?,?)",
                                UUID.class,
                                ids.get(0),
                                ids.get(1)));
        doAnswer(
                        call -> {
                            var change =
                                    new org.springframework.transaction.support.TransactionTemplate(
                                            transactions);
                            change.setPropagationBehavior(
                                    org.springframework.transaction.TransactionDefinition
                                            .PROPAGATION_REQUIRES_NEW);
                            change.executeWithoutResult(
                                    tx ->
                                            jdbc.update(
                                                    "UPDATE question_types SET enabled=false WHERE code=?",
                                                    type));
                            return found;
                        })
                .when(questions)
                .findMistakeSources(any());
        try {
            JsonNode error = read(api.start(owner, body(ids), UUID.randomUUID()), 409);
            assertThat(error.path("code").asText()).isEqualTo("MISTAKE_SOURCE_UNAVAILABLE");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM attempts WHERE user_id=?",
                                    Integer.class,
                                    owner.getId()))
                    .isEqualTo(1);
        } finally {
            reset(questions);
            jdbc.update("UPDATE question_types SET enabled=true WHERE code=?", type);
        }
    }

    @Test
    void linkFailureRollsBackSnapshotsAndConcurrentRetryCreatesOnlyOneAttempt() throws Exception {
        UUID original = UUID.fromString(wrongAttempt().path("id").asText());
        List<UUID> ids = groupMistakes(original).subList(0, 2);
        doThrow(new IllegalStateException("M06 link failure"))
                .when(mistakes)
                .linkAttempt(any(), any(), anyList());
        try {
            read(api.start(owner, body(ids), UUID.randomUUID()), 500);
        } finally {
            reset(mistakes);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempts WHERE user_id=?",
                                Integer.class,
                                owner.getId()))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_source_mistakes WHERE user_id=?",
                                Integer.class,
                                owner.getId()))
                .isZero();
        UUID key = UUID.randomUUID();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var one = executor.submit(() -> api.start(owner, body(ids), key));
            var two = executor.submit(() -> api.start(owner, body(ids.reversed()), key));
            var r1 = one.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var r2 = two.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(201, 200);
            assertThat(json.readTree(r1.getResponse().getContentAsString()).path("id"))
                    .isEqualTo(json.readTree(r2.getResponse().getContentAsString()).path("id"));
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempts WHERE user_id=?",
                                Integer.class,
                                owner.getId()))
                .isEqualTo(2);
        read(api.start(owner, body(List.of(ids.getFirst())), key), 409);
    }

    @Test
    void validatesSelectionAndKeepsOwnershipAndRoleBoundaries() throws Exception {
        UUID original = UUID.fromString(wrongAttempt().path("id").asText());
        UUID id = groupMistakes(original).getFirst();
        read(api.start(owner, body(List.of()), UUID.randomUUID()), 400);
        read(api.start(owner, body(List.of(id, id)), UUID.randomUUID()), 400);
        read(
                api.start(
                        owner,
                        body(
                                java.util.stream.IntStream.range(0, 101)
                                        .mapToObj(i -> UUID.randomUUID())
                                        .toList()),
                        UUID.randomUUID()),
                400);
        read(
                api.start(
                        owner,
                        Map.of(
                                "source",
                                Map.of("type", "MISTAKES", "mistakeIds", List.of(id)),
                                "mode",
                                "PRACTICE",
                                "questionCount",
                                1),
                        UUID.randomUUID()),
                400);
        read(api.start(account(), body(List.of(id)), UUID.randomUUID()), 404);
        assertThat(
                        mvc.perform(get("/api/v1/learning/mistakes"))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        var admin =
                new User("m06-admin-" + UUID.randomUUID() + "@example.com", "x", "M06", "Admin");
        admin.addRole(entities.find(Role.class, (short) 2));
        admin.markEmailVerified(java.time.Instant.now());
        var principal = UserPrincipal.create(users.saveAndFlush(admin));
        assertThat(
                        mvc.perform(get("/api/v1/learning/mistakes").with(user(principal)))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);
        read(
                mvc.perform(
                                get("/api/v1/learning/mistakes")
                                        .param("status", "INVALID")
                                        .with(user(owner)))
                        .andReturn(),
                400);
    }

    @Test
    void mistakePracticeResolvesAfterTwoCorrectAttemptsAndReplaySurvivesRevocation()
            throws Exception {
        UUID original = UUID.fromString(wrongAttempt().path("id").asText());
        List<UUID> ids = groupMistakes(original).subList(0, 2);
        for (int round = 0; round < 2; round++) {
            UUID started =
                    UUID.fromString(
                            read(api.start(owner, body(ids), UUID.randomUUID()), 201)
                                    .path("id")
                                    .asText());
            correctAndSubmit(started);
            assertThat(
                            jdbc.queryForList(
                                    "SELECT status FROM mistake_records WHERE id IN (?,?)",
                                    String.class,
                                    ids.get(0),
                                    ids.get(1)))
                    .containsOnly(round == 0 ? "IMPROVING" : "RESOLVED");
            assertThat(read(api.results(owner, started), 200).path("source").path("mistakeIds"))
                    .hasSize(2);
        }
        UUID key = UUID.randomUUID();
        JsonNode resolvedPractice = read(api.start(owner, body(ids), key), 201);
        UUID question =
                jdbc.queryForObject(
                        "SELECT question_id FROM mistake_records WHERE id=?",
                        UUID.class,
                        ids.getFirst());
        jdbc.update(
                "UPDATE content_items SET access_revoked_at=now(),access_revoke_reason='M06 replay' WHERE id=?",
                question);
        try {
            assertThat(read(api.start(owner, body(ids.reversed()), key), 200).path("id"))
                    .isEqualTo(resolvedPractice.path("id"));
            read(api.start(owner, body(ids), UUID.randomUUID()), 409);
        } finally {
            jdbc.update(
                    "UPDATE content_items SET access_revoked_at=NULL,access_revoke_reason=NULL WHERE id=?",
                    question);
        }
    }

    @Test
    void listsOnlyOwnedMistakesAndStartsTheWholeGroupOnce() throws Exception {
        JsonNode original = wrongAttempt();
        UUID originalId = UUID.fromString(original.path("id").asText());
        JsonNode list =
                read(
                        mvc.perform(get("/api/v1/learning/mistakes").with(user(owner))).andReturn(),
                        200);
        assertThat(list.path("totalItems").asInt()).isEqualTo(original.path("totalCount").asInt());
        assertThat(list.path("items").get(0).path("canPractice").asBoolean()).isTrue();
        read(mvc.perform(get("/api/v1/learning/mistakes").with(user(account()))).andReturn(), 200)
                .path("items")
                .forEach(
                        x -> {
                            throw new AssertionError("Foreign mistake leaked");
                        });
        List<UUID> ids = groupMistakes(originalId).subList(0, 2);
        UUID key = UUID.randomUUID();
        JsonNode started = read(api.start(owner, body(ids), key), 201);
        assertThat(started.path("totalCount").asInt()).isEqualTo(3);
        assertThat(started.path("groups")).hasSize(1);
        assertThat(started.path("source").path("mistakeIds")).hasSize(2);
        JsonNode replay = read(api.start(owner, body(ids.reversed()), key), 200);
        assertThat(replay.path("id").asText()).isEqualTo(started.path("id").asText());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_source_mistakes WHERE attempt_id=?",
                                Integer.class,
                                UUID.fromString(started.path("id").asText())))
                .isEqualTo(2);
        assertThat(
                        read(api.results(owner, originalId), 200)
                                .path("result")
                                .path("correctCount")
                                .asInt())
                .isZero();
        for (JsonNode q : started.path("questions")) {
            assertThat(q.has("review")).isFalse();
            assertThat(q.has("correctOptionId")).isFalse();
        }
    }

    @Test
    void unavailableSourcesFailAtomicallyAndForeignIdsStay404() throws Exception {
        JsonNode original = wrongAttempt();
        UUID originalId = UUID.fromString(original.path("id").asText());
        UUID mistake = groupMistakes(originalId).getFirst();
        read(api.start(owner, body(List.of(UUID.randomUUID())), UUID.randomUUID()), 404);
        long before =
                jdbc.queryForObject(
                        "SELECT count(*) FROM attempts WHERE user_id=?", Long.class, owner.getId());
        UUID question =
                jdbc.queryForObject(
                        "SELECT question_id FROM mistake_records WHERE id=?", UUID.class, mistake);
        jdbc.update(
                "UPDATE content_items SET access_revoked_at=now(),access_revoke_reason='M06 test' WHERE id=?",
                question);
        try {
            JsonNode error = read(api.start(owner, body(List.of(mistake)), UUID.randomUUID()), 409);
            assertThat(error.path("code").asText()).isEqualTo("MISTAKE_SOURCE_UNAVAILABLE");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM attempts WHERE user_id=?",
                                    Long.class,
                                    owner.getId()))
                    .isEqualTo(before);
        } finally {
            jdbc.update(
                    "UPDATE content_items SET access_revoked_at=NULL,access_revoke_reason=NULL WHERE id=?",
                    question);
        }
    }
}
