package com.masterenglish.api.modules.practice.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Local M05 seed (brief T1 §11.2). The Spring context and its container are shared with other
 * integration tests, so every count and check is limited to seed rows (UUID prefix e5000000-). The
 * context is discarded after the class.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class M05SeedIntegrationTests {
    static final String USER = "e5000000-0001-4000-8000-000000000001";
    static final String TOPIC = "e5000000-0050-4000-8000-000000000001";
    static final String GROUP3 = "e5000000-0020-4000-8000-000000000003";
    static final String GROUP5 = "e5000000-0020-4000-8000-000000000005";
    static final String SEED = "e5000000-%";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flyway;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private ContentEvents contentEvents;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void seed() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @Test
    void seedLoadsExpectedCounts() {
        assertThat(rows("content_items", "id")).isEqualTo(40);
        assertThat(rows("media_assets", "id")).isEqualTo(9);
        assertThat(rows("question_groups", "id")).isEqualTo(5);
        assertThat(rows("group_materials", "id")).isEqualTo(10);
        assertThat(rows("questions", "id")).isEqualTo(30);
        assertThat(rows("question_options", "id")).isEqualTo(118);
        assertThat(rows("question_materials", "id")).isEqualTo(7);
        assertThat(rows("practice_sets", "id")).isEqualTo(3);
        assertThat(rows("set_items", "id")).isEqualTo(15);
        assertThat(rows("question_words", "question_id")).isEqualTo(3);
        assertThat(rows("question_topics", "question_id")).isEqualTo(3);
    }

    @Test
    void seedIsIdempotent() throws Exception {
        Map<String, Long> before = counts();
        try (var c = jdbc.getDataSource().getConnection();
                var st = c.createStatement()) {
            st.execute(
                    new ClassPathResource("db/seed/m05/V1__m05_local_seed.sql")
                            .getContentAsString(UTF_8));
        }
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void seedRunnerLoadsOnlyWithLocalProfileAndFlag() {
        new ApplicationContextRunner()
                .withUserConfiguration(LocalM05SeedRunner.class)
                .withBean(Flyway.class, () -> mock(Flyway.class))
                .withPropertyValues("app.m05.seed=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(LocalM05SeedRunner.class));
        new ApplicationContextRunner()
                .withUserConfiguration(LocalM05SeedRunner.class)
                .withBean(Flyway.class, () -> mock(Flyway.class))
                .withPropertyValues("spring.profiles.active=local", "app.m05.seed=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(LocalM05SeedRunner.class));
        new ApplicationContextRunner()
                .withUserConfiguration(LocalM05SeedRunner.class)
                .withBean(Flyway.class, () -> mock(Flyway.class))
                .withPropertyValues("spring.profiles.active=local", "app.m05.seed=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(LocalM05SeedRunner.class));
    }

    @Test
    void allSeedRevisionsArePublishedAndProjected() {
        assertThat(
                        scalar(
                                "SELECT count(*) FROM content_items i JOIN content_revisions r"
                                        + " ON r.id = i.published_revision_id"
                                        + " WHERE r.status = 'PUBLISHED' AND i.id::text LIKE '"
                                        + SEED
                                        + "'"))
                .isEqualTo(40);
    }

    @Test
    void noTemplateTokensInBodies() {
        assertThat(
                        scalar(
                                        "SELECT count(*) FROM group_materials WHERE body::text LIKE '%{{%'"
                                                + " AND id::text LIKE '"
                                                + SEED
                                                + "'")
                                + scalar(
                                        "SELECT count(*) FROM question_materials WHERE body::text LIKE '%{{%'"
                                                + " AND id::text LIKE '"
                                                + SEED
                                                + "'"))
                .isZero();
    }

    @Test
    void part6BlankKeysMatchQuestions() {
        List<String> fromQuestions =
                jdbc.queryForList(
                        "SELECT DISTINCT blank_key FROM questions WHERE group_id = '"
                                + GROUP3
                                + "' ORDER BY 1",
                        String.class);
        List<String> fromBody =
                jdbc.queryForList(
                        "SELECT DISTINCT x->>'blank_key' FROM group_materials gm,"
                                + " jsonb_array_elements(gm.body->'blocks') b,"
                                + " jsonb_array_elements(b->'inlines') x"
                                + " WHERE gm.group_id = '"
                                + GROUP3
                                + "' AND x->>'type' = 'blank' ORDER BY 1",
                        String.class);
        assertThat(fromQuestions).containsExactly("b1", "b2", "b3", "b4");
        assertThat(fromBody).isEqualTo(fromQuestions);
    }

    @Test
    void part7InsertPositionsComplete() {
        assertThat(
                        jdbc.queryForObject(
                                "SELECT string_agg(x::text, ',' ORDER BY (x::text)::int)"
                                        + " FROM group_materials gm, jsonb_path_query(gm.body,"
                                        + " 'strict $.blocks[*].inlines[*] ? (@.type == \"insert\").position') x"
                                        + " WHERE gm.group_id = '"
                                        + GROUP5
                                        + "' AND gm.document_key = 'memo'",
                                String.class))
                .isEqualTo("1,2,3,4");
    }

    @Test
    void chatAnchorsResolve() {
        assertThat(
                        scalar(
                                "SELECT count(*) FROM questions q,"
                                        + " jsonb_array_elements(q.refs || q.evidence) e"
                                        + " WHERE q.id::text LIKE '"
                                        + SEED
                                        + "' AND e ? 'anchor' AND NOT EXISTS (SELECT 1 FROM group_materials gm,"
                                        + " jsonb_array_elements(gm.body->'messages') m"
                                        + " WHERE gm.document_key = 'chat' AND m->>'anchor' = e->>'anchor')"
                                        + " AND NOT EXISTS (SELECT 1 FROM question_materials qm,"
                                        + " jsonb_array_elements(qm.body->'messages') m"
                                        + " WHERE qm.document_key = 'chat' AND m->>'anchor' = e->>'anchor')"))
                .isZero();
    }

    @Test
    void everyTranscriptIsAfterSubmit() {
        assertThat(
                        scalar(
                                "SELECT count(*) FROM group_materials WHERE material_type = 'TRANSCRIPT'"
                                        + " AND group_id::text LIKE '"
                                        + SEED
                                        + "'"))
                .isEqualTo(2);
        assertThat(
                        scalar(
                                "SELECT count(*) FROM group_materials WHERE material_type = 'TRANSCRIPT'"
                                        + " AND group_id::text LIKE '"
                                        + SEED
                                        + "' AND visibility <> 'AFTER_SUBMIT'"))
                .isZero();
    }

    @Test
    void grammarSeedSnapshotsPassValidator() throws Exception {
        var rows =
                jdbc.queryForList(
                        "SELECT content_item_id, snapshot::text AS snapshot FROM content_revisions"
                                + " WHERE content_item_id IN ("
                                + "'e5000000-0010-4000-8000-000000000041',"
                                + "'e5000000-0010-4000-8000-000000000042',"
                                + "'e5000000-0010-4000-8000-000000000043')");
        assertThat(rows).hasSize(3);
        for (var row : rows) {
            UUID itemId = (UUID) row.get("content_item_id");
            var data = objectMapper.readTree((String) row.get("snapshot")).path("data");
            contentEvents.validateSnapshot(itemId, "QUESTION", data);
        }
    }

    @Test
    void grammarSeedWorksWithNewEndpoint() throws Exception {
        jdbc.update(
                "INSERT INTO user_roles(user_id, role_id) VALUES (?, 1) ON CONFLICT DO NOTHING",
                UUID.fromString(USER));
        MockMvc mockMvc =
                MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User seed = userRepository.findById(UUID.fromString(USER)).orElseThrow();
        seed.addRole(entityManager.find(Role.class, (short) 1));
        mockMvc.perform(
                        post("/api/v1/attempts")
                                .with(csrf())
                                .with(user(UserPrincipal.create(seed)))
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType("application/json")
                                .content(
                                        "{\"source\":{\"type\":\"GRAMMAR_TOPIC\",\"topicId\":\""
                                                + TOPIC
                                                + "\"},\"questionCount\":3}"))
                .andExpect(status().isCreated());
    }

    long rows(String table, String idColumn) {
        return scalar(
                "SELECT count(*) FROM "
                        + table
                        + " WHERE "
                        + idColumn
                        + "::text LIKE '"
                        + SEED
                        + "'");
    }

    long scalar(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    Map<String, Long> counts() {
        return Map.of(
                "content_items", rows("content_items", "id"),
                "questions", rows("questions", "id"),
                "question_options", rows("question_options", "id"),
                "group_materials", rows("group_materials", "id"),
                "question_materials", rows("question_materials", "id"),
                "set_items", rows("set_items", "id"));
    }
}
