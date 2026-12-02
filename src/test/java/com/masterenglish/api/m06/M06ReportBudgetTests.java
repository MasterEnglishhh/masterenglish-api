package com.masterenglish.api.m06;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.*;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ResultsEvents.*;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.*;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.learning.service.impl.MistakeProjectionService;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.Callable;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties =
                "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.masterenglish.api.m06.M06ReportBudgetTests$SqlRecorder")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class M06ReportBudgetTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @Autowired EntityManager entities;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MistakeProjectionService projection;
    final ObjectMapper mapper = new ObjectMapper();

    @Test
    void queriesRemainBoundedOnOneHundredThousandGradedSnapshots() throws Exception {
        jdbc.execute(
                new ClassPathResource("db/m05-bench/m05_fulltest_seed.sql")
                        .getContentAsString(UTF_8));
        User u = new User("m06-budget-" + UUID.randomUUID() + "@example.com", "x", "M06", "Budget");
        u.addRole(entities.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        UserPrincipal owner = UserPrincipal.create(users.saveAndFlush(u));
        UUID uid = owner.getId();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        M05Api api = new M05Api(mvc);
        var start =
                api.startPracticeSet(
                        owner,
                        UUID.fromString("e5100000-0030-4000-8000-000000000001"),
                        null,
                        UUID.randomUUID());
        assertThat(start.getResponse().getStatus()).isEqualTo(201);
        UUID template =
                UUID.fromString(
                        mapper.readTree(start.getResponse().getContentAsString())
                                .path("id")
                                .asText());
        jdbc.update(
                """
   UPDATE attempt_answers aa SET selected_option_id=(s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid,answered_at=now()
   FROM attempt_question_snapshots s WHERE s.attempt_id=aa.attempt_id AND s.position=aa.question_position AND aa.attempt_id=? AND s.position<=100
   """,
                template);
        assertThat(api.submit(owner, template).getResponse().getStatus()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                template)
                                        == 1);
        String fixture =
                new ClassPathResource("db/m06/m06_history_scale.sql").getContentAsString(UTF_8);
        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        tx -> {
                            jdbc.execute("CREATE TEMP TABLE m06_template(id uuid) ON COMMIT DROP");
                            jdbc.update("INSERT INTO m06_template VALUES (?)", template);
                            jdbc.execute(fixture);
                        });
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM attempt_question_snapshots s JOIN attempts a ON a.id=s.attempt_id WHERE a.user_id=?",
                                Integer.class,
                                uid))
                .isEqualTo(100_000);
        var outcomes =
                jdbc
                        .queryForList(
                                "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id=? ORDER BY position",
                                UUID.class,
                                template)
                        .stream()
                        .map(q -> new QuestionOutcome(q, null, false, true))
                        .toList();
        UUID last =
                jdbc.queryForObject(
                        "SELECT id FROM attempts WHERE user_id=? AND id<>? ORDER BY id DESC LIMIT 1",
                        UUID.class,
                        uid,
                        template);
        measured(
                "listener100k",
                7,
                () ->
                        projection.apply(
                                new AttemptSubmitted(
                                        UUID.randomUUID(),
                                        last,
                                        uid,
                                        "TOEIC",
                                        "PRACTICE_SET",
                                        "MANUAL",
                                        Instant.now(),
                                        Instant.now(),
                                        outcomes)));
        assertThat(
                        jdbc.queryForList(
                                "SELECT wrong_count FROM mistake_records WHERE user_id=?",
                                Integer.class,
                                uid))
                .hasSize(100)
                .containsOnly(500);
        jdbc.update(
                "INSERT INTO mistake_processed_attempts(attempt_id,user_id,processed_at) SELECT id,user_id,now() FROM attempts WHERE user_id=? ON CONFLICT DO NOTHING",
                uid);
        JsonNode overview =
                measured(
                        "overview100k",
                        4,
                        () ->
                                read(
                                        mvc.perform(
                                                        get("/api/v1/attempts/statistics/overview")
                                                                .with(user(owner)))
                                                .andReturn()));
        assertThat(overview.path("totals").path("questionCount").asInt()).isEqualTo(100_000);
        assertThat(overview.path("totals").path("correctCount").asInt()).isEqualTo(50_000);
        JsonNode dashboard =
                measured(
                        "dashboard100k",
                        40,
                        () ->
                                read(
                                        mvc.perform(get("/api/v1/dashboard").with(user(owner)))
                                                .andReturn()));
        assertThat(dashboard.at("/practiceStatistics/categories/2/questionCount").asLong())
                .isEqualTo(100_000L);
        assertThat(dashboard.at("/practiceStatistics/categories/2/correctCount").asLong())
                .isEqualTo(50_000L);
        assertThat(dashboard.at("/practiceStatistics/recentAttempts")).hasSize(5);
        String planSql =
                (com.masterenglish.api.modules.results.repository.ResultsReportRepository.FACTS
                                + " SELECT "
                                + com.masterenglish.api.modules.results.repository
                                        .ResultsReportRepository.COUNTS
                                + " FROM facts")
                        .replace(":userId", "'" + uid + "'::uuid")
                        .replace(":category", "'TOEIC'")
                        .replace(":sourceType", "''")
                        .replace(":from", "NULL")
                        .replace(":until", "NULL")
                        .replace(":partNumber", "0");
        var plan =
                mapper.readTree(
                                jdbc.queryForObject(
                                        "EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON) " + planSql,
                                        String.class))
                        .get(0);
        System.out.println(
                "M06_PLAN aggregate100k node="
                        + plan.path("Plan").path("Node Type").asText()
                        + " executionMs="
                        + plan.path("Execution Time")
                        + " sharedHitBlocks="
                        + plan.path("Plan").path("Shared Hit Blocks"));
        measured(
                "parts100k",
                4,
                () ->
                        read(
                                mvc.perform(
                                                get("/api/v1/attempts/statistics/parts")
                                                        .with(user(owner)))
                                        .andReturn()));
        measured(
                "trends100k",
                4,
                () ->
                        read(
                                mvc.perform(
                                                get("/api/v1/attempts/statistics/trends")
                                                        .with(user(owner)))
                                        .andReturn()));
        measured(
                "history100k",
                3,
                () -> read(mvc.perform(get("/api/v1/attempts").with(user(owner))).andReturn()));
        for (int size : List.of(20, 100))
            measured(
                    "mistakesSize" + size,
                    8,
                    () ->
                            read(
                                    mvc.perform(
                                                    get("/api/v1/learning/mistakes")
                                                            .param("size", String.valueOf(size))
                                                            .with(user(owner)))
                                            .andReturn()));
        List<UUID> selected =
                jdbc.queryForList(
                        "SELECT id FROM mistake_records WHERE user_id=? ORDER BY id LIMIT 100",
                        UUID.class,
                        uid);
        JsonNode retry =
                measured(
                        "startMistakes100",
                        20,
                        () -> {
                            MvcResult r =
                                    api.start(
                                            owner,
                                            Map.of(
                                                    "source",
                                                    Map.of(
                                                            "type",
                                                            "MISTAKES",
                                                            "mistakeIds",
                                                            selected)),
                                            UUID.randomUUID());
                            assertThat(r.getResponse().getStatus())
                                    .as(r.getResponse().getContentAsString())
                                    .isEqualTo(201);
                            return mapper.readTree(r.getResponse().getContentAsString());
                        });
        assertThat(retry.path("totalCount").asInt()).isBetween(100, 200);
        // Move three published P5 questions into P7 groups, so 100 selected units expand to 200.
        var fullUser =
                new User("m06-full-" + UUID.randomUUID() + "@example.com", "x", "Full", "M06");
        fullUser.addRole(entities.find(Role.class, (short) 1));
        fullUser.markEmailVerified(Instant.now());
        var fullOwner = UserPrincipal.create(users.saveAndFlush(fullUser));
        var full =
                api.startPracticeSet(
                        fullOwner,
                        UUID.fromString("e5100000-0030-4000-8000-000000000001"),
                        null,
                        UUID.randomUUID());
        assertThat(full.getResponse().getStatus()).isEqualTo(201);
        UUID fullId =
                UUID.fromString(
                        mapper.readTree(full.getResponse().getContentAsString())
                                .path("id")
                                .asText());
        assertThat(api.submit(fullOwner, fullId).getResponse().getStatus()).isEqualTo(200);
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE attempt_id=?",
                                                Integer.class,
                                                fullId)
                                        == 1);
        var groups =
                jdbc.queryForList(
                        "SELECT group_id FROM questions WHERE part_number=7 AND in_current_group GROUP BY group_id HAVING count(*)<5 ORDER BY group_id LIMIT 3",
                        UUID.class);
        var singles =
                jdbc.queryForList(
                        "SELECT id FROM questions WHERE part_number=5 AND group_id IS NULL ORDER BY id LIMIT 3",
                        UUID.class);
        assertThat(groups).hasSize(3);
        assertThat(singles).hasSize(3);
        for (int i = 0; i < 3; i++)
            jdbc.update(
                    """
            UPDATE questions moving SET group_id=base.group_id,group_position=(SELECT max(group_position)+1 FROM questions WHERE group_id=base.group_id AND in_current_group),
              in_current_group=true,part_number=7,question_type_code=base.question_type_code,practice_mode=base.practice_mode,
              question_kind='STANDARD',refs='[]'::jsonb,evidence='[]'::jsonb
            FROM (SELECT * FROM questions WHERE group_id=? AND in_current_group ORDER BY group_position LIMIT 1) base WHERE moving.id=?
            """,
                    groups.get(i),
                    singles.get(i));
        var allUnits =
                jdbc.queryForList(
                        """
            SELECT DISTINCT ON (COALESCE(q.group_id,q.id)) m.id FROM mistake_records m JOIN questions q ON q.id=m.question_id
            WHERE m.user_id=? ORDER BY COALESCE(q.group_id,q.id),m.id
            """,
                        UUID.class,
                        fullOwner.getId());
        assertThat(allUnits).hasSize(100);
        var fullRetry =
                measured(
                        "startMistakesExpanded200",
                        20,
                        () -> {
                            var result =
                                    api.start(
                                            fullOwner,
                                            Map.of(
                                                    "source",
                                                    Map.of(
                                                            "type",
                                                            "MISTAKES",
                                                            "mistakeIds",
                                                            allUnits)),
                                            UUID.randomUUID());
                            assertThat(result.getResponse().getStatus())
                                    .as(result.getResponse().getContentAsString())
                                    .isEqualTo(201);
                            return mapper.readTree(result.getResponse().getContentAsString());
                        });
        assertThat(fullRetry.path("totalCount").asInt()).isEqualTo(200);
    }

    JsonNode read(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus())
                .as(r.getResponse().getContentAsString())
                .isEqualTo(200);
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    static <T> T measured(String name, int max, Callable<T> action) throws Exception {
        SqlRecorder.current.set(new ArrayList<>());
        long start = System.nanoTime();
        try {
            T result = action.call();
            var sql = SqlRecorder.current.get();
            System.out.println(
                    "M06_BUDGET "
                            + name
                            + " statements="
                            + sql.size()
                            + " elapsedMs="
                            + (System.nanoTime() - start) / 1_000_000);
            assertThat(sql.size()).as(name + " SQL: " + sql).isLessThanOrEqualTo(max);
            return result;
        } finally {
            SqlRecorder.current.remove();
        }
    }

    public static class SqlRecorder implements StatementInspector {
        static final ThreadLocal<List<String>> current = new ThreadLocal<>();

        public String inspect(String sql) {
            var rows = current.get();
            if (rows != null) rows.add(sql);
            return sql;
        }
    }
}
