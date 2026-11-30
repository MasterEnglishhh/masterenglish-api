package com.masterenglish.api.m05;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** SQL round-trip budget enforcement on the 200-question TOEIC Full Test fixture (T7 §3.M3). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(
        properties = {
            "spring.jpa.properties.hibernate.generate_statistics=true",
            "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                    + "com.masterenglish.api.m05.RoundTripBudgetTests$ThreadSqlRecorder"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RoundTripBudgetTests {

    private static final Logger LOG = LoggerFactory.getLogger(RoundTripBudgetTests.class);
    private static final UUID BENCH_FULL = UUID.fromString("e5100000-0030-4000-8000-000000000001");
    private static final UUID BENCH_P5 = UUID.fromString("e5100000-0030-4000-8000-000000000002");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private final ObjectMapper mapper = new ObjectMapper();
    private M05Api api;
    private Statistics stats;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() throws Exception {
        Integer existing =
                jdbc.queryForObject(
                        "SELECT count(*) FROM practice_sets WHERE id = ?",
                        Integer.class,
                        BENCH_FULL);
        if (existing == null || existing == 0) {
            String sql =
                    new ClassPathResource("db/m05-bench/m05_fulltest_seed.sql")
                            .getContentAsString(UTF_8);
            jdbc.execute(sql);
        }
        ThreadSqlRecorder.stop();
        stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        api =
                new M05Api(
                        MockMvcBuilders.webAppContextSetup(context)
                                .apply(springSecurity())
                                .build());
        User u = new User("budget-" + UUID.randomUUID() + "@example.com", "x", "Sql", "Budget");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        learner = UserPrincipal.create(userRepository.saveAndFlush(u));
    }

    @AfterEach
    void waitForListeners() {
        ThreadSqlRecorder.stop();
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
    void fixtureShape() throws Exception {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        jdbc.query(
                "SELECT q.part_number, count(*) AS cnt FROM set_items si"
                        + " JOIN questions q ON q.id = si.question_id OR q.group_id = si.group_id"
                        + " WHERE si.set_id = ? GROUP BY q.part_number ORDER BY q.part_number",
                rs -> {
                    counts.put(rs.getInt("part_number"), rs.getInt("cnt"));
                },
                BENCH_FULL);
        assertThat(counts)
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(1, 6, 2, 25, 3, 39, 4, 30, 5, 30, 6, 16, 7, 54));

        MvcResult startRes = api.startPracticeSet(learner, BENCH_FULL, null, UUID.randomUUID());
        assertThat(startRes.getResponse().getStatus()).isEqualTo(201);
        UUID attemptId =
                UUID.fromString(
                        mapper.readTree(startRes.getResponse().getContentAsString())
                                .path("id")
                                .asText());

        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_question_snapshots WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(200);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_snapshot_options WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(775);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_group_snapshots WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(42);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_media_refs WHERE attempt_id = ?",
                                Integer.class,
                                attemptId))
                .isEqualTo(62);
    }

    @Test
    void roundTripBudgetsHoldOnFullTestAndPart5Set() throws Exception {
        long httpThreadId = Thread.currentThread().getId();

        // 1. startFullTest <= 15
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult startFullRes = api.startPracticeSet(learner, BENCH_FULL, null, UUID.randomUUID());
        List<String> startFullSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long startFullStmts = startFullSqls.size();
        assertThat(startFullRes.getResponse().getStatus()).isEqualTo(201);
        LOG.info(
                "ROUNDTRIP startFullTest statements={} (hibernateStats={})",
                startFullStmts,
                stats.getPrepareStatementCount());
        assertThat(startFullStmts)
                .as("startFullTest SQLs: %s", startFullSqls)
                .isLessThanOrEqualTo(15L);

        JsonNode attempt = mapper.readTree(startFullRes.getResponse().getContentAsString());
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        UUID snapId = UUID.fromString(attempt.path("questions").get(0).path("snapshotId").asText());
        UUID optId =
                UUID.fromString(
                        attempt.path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());

        // 2. getFullTest <= 5
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult getRes = api.getAttempt(learner, attemptId);
        List<String> getFullSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long getFullStmts = getFullSqls.size();
        assertThat(getRes.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP getFullTest statements={} (hibernateStats={})",
                getFullStmts,
                stats.getPrepareStatementCount());
        assertThat(getFullStmts).as("getFullTest SQLs: %s", getFullSqls).isLessThanOrEqualTo(5L);

        // 3. autosave <= 4, replay <= 2
        UUID putKey = UUID.randomUUID();
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult putRes = api.put(learner, attemptId, snapId, optId, 0, putKey);
        List<String> autosaveSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long autosaveStmts = autosaveSqls.size();
        assertThat(putRes.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP autosave statements={} (hibernateStats={})",
                autosaveStmts,
                stats.getPrepareStatementCount());
        assertThat(autosaveStmts).as("autosave SQLs: %s", autosaveSqls).isLessThanOrEqualTo(4L);

        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult replayRes = api.put(learner, attemptId, snapId, optId, 0, putKey);
        List<String> replaySqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long replayStmts = replaySqls.size();
        assertThat(replayRes.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP autosaveReplay statements={} (hibernateStats={})",
                replayStmts,
                stats.getPrepareStatementCount());
        assertThat(replayStmts).as("autosaveReplay SQLs: %s", replaySqls).isLessThanOrEqualTo(2L);

        // 4. submitFullTest <= 4 (HTTP thread); wait and measure async listener <= 3
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult submit1 = api.submit(learner, attemptId);
        List<String> submitSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        long submitStmts = submitSqls.size();
        assertThat(submit1.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP submitFullTest statements={} (hibernateStats={}, sqls={})",
                submitStmts,
                stats.getPrepareStatementCount(),
                submitSqls);
        assertThat(submitStmts).as("submitFullTest SQLs: %s", submitSqls).isLessThanOrEqualTo(4L);

        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " completion_date IS NULL AND status <>"
                                                        + " 'FAILED'",
                                                Integer.class)
                                        == 0);
        List<String> listenerSqls = ThreadSqlRecorder.sqlsForThreadPrefix("module-event-");
        ThreadSqlRecorder.stop();
        LOG.info(
                "ROUNDTRIP submitListenerAsync statements={} (sqls={})",
                listenerSqls.size(),
                listenerSqls);
        assertThat((long) listenerSqls.size())
                .as("submitListenerAsync SQLs: %s", listenerSqls)
                // M06 adds user locking and a bulk historical fold; includes publication
                // bookkeeping.
                .isLessThanOrEqualTo(7L);

        // 5. submitAgain <= 3
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult submit2 = api.submit(learner, attemptId);
        List<String> submitAgainSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long submitAgainStmts = submitAgainSqls.size();
        assertThat(submit2.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP submitAgain statements={} (hibernateStats={})",
                submitAgainStmts,
                stats.getPrepareStatementCount());
        assertThat(submitAgainStmts)
                .as("submitAgain SQLs: %s", submitAgainSqls)
                .isLessThanOrEqualTo(3L);

        // 6. results <= 5
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult resultsRes = api.results(learner, attemptId);
        List<String> resultsSqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long resultsStmts = resultsSqls.size();
        assertThat(resultsRes.getResponse().getStatus()).isEqualTo(200);
        LOG.info(
                "ROUNDTRIP results statements={} (hibernateStats={})",
                resultsStmts,
                stats.getPrepareStatementCount());
        assertThat(resultsStmts).as("results SQLs: %s", resultsSqls).isLessThanOrEqualTo(5L);

        // 7. startPart5Set <= 15
        ThreadSqlRecorder.start();
        stats.clear();
        MvcResult startP5Res = api.startPracticeSet(learner, BENCH_P5, null, UUID.randomUUID());
        List<String> startP5Sqls = ThreadSqlRecorder.sqlsForThread(httpThreadId);
        ThreadSqlRecorder.stop();
        long startP5Stmts = startP5Sqls.size();
        assertThat(startP5Res.getResponse().getStatus()).isEqualTo(201);
        LOG.info(
                "ROUNDTRIP startPart5Set statements={} (hibernateStats={})",
                startP5Stmts,
                stats.getPrepareStatementCount());
        assertThat(startP5Stmts).as("startPart5Set SQLs: %s", startP5Sqls).isLessThanOrEqualTo(15L);
    }

    public static class ThreadSqlRecorder implements StatementInspector {
        private record RecordedSql(long threadId, String threadName, String sql) {}

        private static volatile boolean enabled = false;
        private static final List<RecordedSql> STATEMENTS = new CopyOnWriteArrayList<>();

        public static void start() {
            enabled = false;
            STATEMENTS.clear();
            enabled = true;
        }

        public static void stop() {
            enabled = false;
        }

        public static List<String> sqlsForThread(long threadId) {
            return STATEMENTS.stream()
                    .filter(s -> s.threadId() == threadId)
                    .map(RecordedSql::sql)
                    .toList();
        }

        public static List<String> sqlsForThreadPrefix(String prefix) {
            return STATEMENTS.stream()
                    .filter(s -> s.threadName() != null && s.threadName().startsWith(prefix))
                    .map(RecordedSql::sql)
                    .toList();
        }

        @Override
        public String inspect(String sql) {
            if (enabled && sql != null) {
                Thread current = Thread.currentThread();
                STATEMENTS.add(new RecordedSql(current.getId(), current.getName(), sql));
            }
            return sql;
        }
    }
}
