package com.masterenglish.api.m05;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Full V13 -> latest upgrade verification with seeded V13 GRAMMAR attempts (T7 §3.M1 / D8 v2).
 * Migrates standalone postgres:17 to V13, loads v13_grammar_fixture.sql + mixed/L2 V13 rows, then
 * boots Spring with Flyway V16..V23 + Hibernate ddl-auto=validate.
 */
@Testcontainers
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class M05UpgradeFromV13Tests {

    private static final UUID L1_ID = UUID.fromString("e5200000-0000-4000-8000-000000000001");
    private static final UUID L2_ID = UUID.fromString("e5200000-0000-4000-8000-000000000002");
    private static final UUID T1_ID = UUID.fromString("e5200000-0050-4000-8000-000000000001");
    private static final UUID T2_ID = UUID.fromString("e5200000-0050-4000-8000-000000000002");
    private static final UUID L1_SUBMITTED =
            UUID.fromString("e5200000-0040-4000-8000-000000000001");
    private static final UUID L1_IN_PROGRESS =
            UUID.fromString("e5200000-0040-4000-8000-000000000002");
    private static final UUID L1_MIXED = UUID.fromString("e5200000-0040-4000-8000-000000000003");
    private static final UUID L2_EMPTY_IN_PROGRESS =
            UUID.fromString("e5200000-0040-4000-8000-000000000004");

    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @DynamicPropertySource
    static void seedV13Database(DynamicPropertyRegistry registry) throws Exception {
        postgres.start();
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("13")
                .load()
                .migrate();
        try (Connection c =
                        DriverManager.getConnection(
                                postgres.getJdbcUrl(),
                                postgres.getUsername(),
                                postgres.getPassword());
                Statement st = c.createStatement()) {
            st.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(UTF_8));
            // Extend V13 fixture in-memory with L1 roles, topic T2, L1 MIXED_GRAMMAR attempt, and
            // L2 0-answer attempt
            st.execute(
                    "INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)"
                            + " VALUES ('"
                            + L2_ID
                            + "', 'v13-l2@example.test', 'fixture', 'V13', 'L2', 'ACTIVE', NOW());"
                            + "INSERT INTO user_roles (user_id, role_id) VALUES ('"
                            + L1_ID
                            + "', 1), ('"
                            + L2_ID
                            + "', 1);"
                            + "INSERT INTO content_items (id, content_type, created_by) VALUES"
                            + " ('"
                            + T2_ID
                            + "', 'GRAMMAR_TOPIC', '"
                            + L1_ID
                            + "'),"
                            + " ('e5200000-0010-4000-8000-000000000004', 'QUESTION', '"
                            + L1_ID
                            + "');"
                            + "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at, published_at) VALUES"
                            + " ('e5200000-0051-4000-8000-000000000002', '"
                            + T2_ID
                            + "', 1, 1, '{\"slug\":\"v13-t2\"}', 'PUBLISHED', '"
                            + L1_ID
                            + "', '"
                            + L1_ID
                            + "', NOW(), NOW()),"
                            + " ('e5200000-0011-4000-8000-000000000004', 'e5200000-0010-4000-8000-000000000004', 1, 1, '{\"prompt\":\"q4\"}', 'PUBLISHED', '"
                            + L1_ID
                            + "', '"
                            + L1_ID
                            + "', NOW(), NOW());"
                            + "UPDATE content_items SET published_revision_id = 'e5200000-0051-4000-8000-000000000002' WHERE id = '"
                            + T2_ID
                            + "';"
                            + "UPDATE content_items SET published_revision_id = 'e5200000-0011-4000-8000-000000000004' WHERE id = 'e5200000-0010-4000-8000-000000000004';"
                            + "INSERT INTO grammar_topics (id, published_revision_id, slug, name, difficulty, sort_order) VALUES ('"
                            + T2_ID
                            + "', 'e5200000-0051-4000-8000-000000000002', 'v13-t2', 'V13 Topic 2', 'BASIC', 1);"
                            + "INSERT INTO questions (id, published_revision_id, category, prompt, explanation) VALUES ('e5200000-0010-4000-8000-000000000004', 'e5200000-0011-4000-8000-000000000004', 'GRAMMAR', 'q4 prompt', 'q4 because');"
                            + "INSERT INTO question_topics (question_id, topic_id) VALUES ('e5200000-0010-4000-8000-000000000004', '"
                            + T2_ID
                            + "');"
                            + "INSERT INTO question_options (id, question_id, position, body, is_correct) VALUES"
                            + " ('e5200000-0012-4000-8000-000000000401', 'e5200000-0010-4000-8000-000000000004', 1, 'a', FALSE),"
                            + " ('e5200000-0012-4000-8000-000000000402', 'e5200000-0010-4000-8000-000000000004', 2, 'b', TRUE);"
                            + "INSERT INTO attempts (id, user_id, category, source_type, source_topic_id, request_id, request_hash, status, total_count, started_at) VALUES"
                            + " ('"
                            + L1_MIXED
                            + "', '"
                            + L1_ID
                            + "', 'GRAMMAR', 'MIXED_GRAMMAR', NULL, 'e5200000-0070-4000-8000-000000000003', repeat('c', 64), 'IN_PROGRESS', 2, NOW() - INTERVAL '3 minutes'),"
                            + " ('"
                            + L2_EMPTY_IN_PROGRESS
                            + "', '"
                            + L2_ID
                            + "', 'GRAMMAR', 'GRAMMAR_TOPIC', '"
                            + T1_ID
                            + "', 'e5200000-0070-4000-8000-000000000004', repeat('d', 64), 'IN_PROGRESS', 2, NOW() - INTERVAL '1 minute');"
                            + "INSERT INTO attempt_source_topics (attempt_id, topic_id) VALUES"
                            + " ('"
                            + L1_MIXED
                            + "', '"
                            + T1_ID
                            + "'), ('"
                            + L1_MIXED
                            + "', '"
                            + T2_ID
                            + "');"
                            + "INSERT INTO attempt_question_snapshots (attempt_id, position, question_id, topic_id, question_type_code, practice_mode, prompt, explanation) VALUES"
                            + " ('"
                            + L1_MIXED
                            + "', 1, 'e5200000-0010-4000-8000-000000000001', '"
                            + T1_ID
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'q1 prompt', 'q1 because'),"
                            + " ('"
                            + L1_MIXED
                            + "', 2, 'e5200000-0010-4000-8000-000000000004', '"
                            + T2_ID
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'q4 prompt', 'q4 because'),"
                            + " ('"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 1, 'e5200000-0010-4000-8000-000000000001', '"
                            + T1_ID
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'q1 prompt', 'q1 because'),"
                            + " ('"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 2, 'e5200000-0010-4000-8000-000000000002', '"
                            + T1_ID
                            + "', 'SINGLE_CHOICE', 'STANDARD', 'q2 prompt', 'q2 because');"
                            + "INSERT INTO attempt_snapshot_options (id, attempt_id, question_position, position, body, is_correct) VALUES"
                            + " ('e5200000-0062-4000-8000-000000000101', '"
                            + L1_MIXED
                            + "', 1, 1, 'a', FALSE),"
                            + " ('e5200000-0062-4000-8000-000000000102', '"
                            + L1_MIXED
                            + "', 1, 2, 'b', TRUE),"
                            + " ('e5200000-0062-4000-8000-000000000401', '"
                            + L1_MIXED
                            + "', 2, 1, 'a', FALSE),"
                            + " ('e5200000-0062-4000-8000-000000000402', '"
                            + L1_MIXED
                            + "', 2, 2, 'b', TRUE),"
                            + " ('e5200000-0063-4000-8000-000000000101', '"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 1, 1, 'a', FALSE),"
                            + " ('e5200000-0063-4000-8000-000000000102', '"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 1, 2, 'b', TRUE),"
                            + " ('e5200000-0063-4000-8000-000000000201', '"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 2, 1, 'a', FALSE),"
                            + " ('e5200000-0063-4000-8000-000000000203', '"
                            + L2_EMPTY_IN_PROGRESS
                            + "', 2, 2, 'c', TRUE);"
                            + "INSERT INTO attempt_answers (attempt_id, question_position, selected_option_id, answered_at) VALUES"
                            + " ('"
                            + L1_MIXED
                            + "', 1, 'e5200000-0062-4000-8000-000000000102', NOW() - INTERVAL '2 minutes');");
        }
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flyway;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private UserPrincipal l1;
    private UserPrincipal l2;

    @BeforeEach
    void setUp() {
        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        User u1 = userRepository.findById(L1_ID).orElseThrow();
        User u2 = userRepository.findById(L2_ID).orElseThrow();
        l1 = UserPrincipal.create(u1);
        l2 = UserPrincipal.create(u2);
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
    void upgradeFromV13PreservesHistoryAllowsContinuationAndBackfillRerunsCleanly()
            throws Exception {
        List<String> versions =
                jdbc.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE success = TRUE"
                                + " AND installed_rank > 0 ORDER BY installed_rank",
                        String.class);
        assertThat(versions).contains("16", "17", "18", "19", "20", "21", "22", "23");

        // All backfilled snapshots have schema_version = '1', legacy_backfill = true, and
        // attempts.scoring_version = 1
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_question_snapshots WHERE"
                                        + " question_snapshot->>'schema_version' = '1' AND"
                                        + " question_snapshot->>'legacy_backfill' = 'true'",
                                Integer.class))
                .isEqualTo(10);
        assertThat(
                        jdbc.queryForList(
                                "SELECT DISTINCT scoring_version FROM attempts", Integer.class))
                .containsExactly(1);

        // L1 IN_PROGRESS (3 questions, 1 answered wrong at pos 1)
        MvcResult getInProg = api.getAttempt(l1, L1_IN_PROGRESS);
        assertThat(getInProg.getResponse().getStatus()).isEqualTo(200);
        JsonNode inProgJson = mapper.readTree(getInProg.getResponse().getContentAsString());
        assertThat(inProgJson.path("questions")).hasSize(3);
        JsonNode q1Snap = inProgJson.path("questions").get(0);
        JsonNode saved1 = inProgJson.path("savedAnswers").path(q1Snap.path("snapshotId").asText());
        assertThat(saved1.path("selectedOptionId").asText())
                .isEqualTo("e5200000-0061-4000-8000-000000000101");
        assertThat(saved1.path("version").asInt()).isGreaterThanOrEqualTo(0);

        // Answer question 2 with its old is_correct=true option ('c') -> submit -> score=33
        // (HALF_UP)
        JsonNode q2Snap = inProgJson.path("questions").get(1);
        UUID q2SnapId = UUID.fromString(q2Snap.path("snapshotId").asText());
        UUID q2Correct = UUID.fromString("e5200000-0061-4000-8000-000000000203");
        assertThat(
                        api.put(l1, L1_IN_PROGRESS, q2SnapId, q2Correct, 0, UUID.randomUUID())
                                .getResponse()
                                .getStatus())
                .isEqualTo(200);
        MvcResult submitInProg = api.submit(l1, L1_IN_PROGRESS);
        assertThat(submitInProg.getResponse().getStatus()).isEqualTo(200);
        assertThat(
                        mapper.readTree(submitInProg.getResponse().getContentAsString())
                                .path("result")
                                .path("accuracyPercent")
                                .asInt())
                .isEqualTo(33);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT score FROM attempts WHERE id = ?",
                                Integer.class,
                                L1_IN_PROGRESS))
                .isEqualTo(33);

        JsonNode inProgResults =
                mapper.readTree(api.results(l1, L1_IN_PROGRESS).getResponse().getContentAsString());
        assertThat(
                        inProgResults
                                .path("questions")
                                .get(1)
                                .path("review")
                                .path("correctOptionId")
                                .asText())
                .isEqualTo(q2Correct.toString());

        // Old SUBMITTED attempt preserves score = 33 and correctCount = 1
        JsonNode subResults =
                mapper.readTree(api.results(l1, L1_SUBMITTED).getResponse().getContentAsString());
        assertThat(subResults.path("result").path("correctCount").asInt()).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT score FROM attempts WHERE id = ?",
                                Integer.class,
                                L1_SUBMITTED))
                .isEqualTo(33);

        // L2 0-answer IN_PROGRESS attempt still readable & submittable
        JsonNode l2Get =
                mapper.readTree(
                        api.getAttempt(l2, L2_EMPTY_IN_PROGRESS)
                                .getResponse()
                                .getContentAsString());
        assertThat(l2Get.path("questions")).hasSize(2);
        assertThat(l2Get.path("savedAnswers")).hasSize(2);
        assertThat(l2Get.path("savedAnswers"))
                .allSatisfy(
                        ans -> {
                            assertThat(ans.path("selectedOptionId").isNull()).isTrue();
                            assertThat(ans.path("version").asInt()).isZero();
                        });
        assertThat(api.submit(l2, L2_EMPTY_IN_PROGRESS).getResponse().getStatus()).isEqualTo(200);

        // Submit MIXED_GRAMMAR attempt (q1 correct on T1, q4 blank on T2) -> verify hand-calculated
        // topic stats
        assertThat(api.submit(l1, L1_MIXED).getResponse().getStatus()).isEqualTo(200);

        MvcResult statsRes = api.statisticsTopics(l1, "GRAMMAR", "allocation");
        assertThat(statsRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode statsJson = mapper.readTree(statsRes.getResponse().getContentAsString());
        assertThat(statsJson).hasSize(2);
        // T1: 3 attempts, 7 questions, 3 correct (43%); T2: 1 attempt, 1 question, 0 correct (0%)
        assertThat(statsJson.get(0).path("topicId").asText()).isEqualTo(T1_ID.toString());
        assertThat(statsJson.get(0).path("attemptCount").asLong()).isEqualTo(3L);
        assertThat(statsJson.get(0).path("questionCount").asLong()).isEqualTo(7L);
        assertThat(statsJson.get(0).path("correctCount").asLong()).isEqualTo(3L);
        assertThat(statsJson.get(0).path("accuracyPercent").asInt()).isEqualTo(43);
        assertThat(statsJson.get(1).path("topicId").asText()).isEqualTo(T2_ID.toString());
        assertThat(statsJson.get(1).path("attemptCount").asLong()).isEqualTo(1L);
        assertThat(statsJson.get(1).path("questionCount").asLong()).isEqualTo(1L);
        assertThat(statsJson.get(1).path("correctCount").asLong()).isEqualTo(0L);
        assertThat(statsJson.get(1).path("accuracyPercent").asInt()).isEqualTo(0);

        // Re-running Flyway target 19 (backfill) is a clean no-op
        var noop =
                Flyway.configure()
                        .dataSource(
                                postgres.getJdbcUrl(),
                                postgres.getUsername(),
                                postgres.getPassword())
                        .locations("classpath:db/migration")
                        .target("26")
                        .load()
                        .migrate();
        assertThat(noop.migrationsExecuted).isZero();
    }
}
