package com.masterenglish.api.modules.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PracticeSetCatalogTests {

    static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");
    static final UUID S03 = UUID.fromString("e5000000-0030-4000-8000-000000000003");
    static final UUID G04 = UUID.fromString("e5000000-0020-4000-8000-000000000004");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        jdbc.update(
                "INSERT INTO user_roles(user_id, role_id) VALUES (?, 1) ON CONFLICT DO NOTHING",
                SEED_USER);
        User seedUser = userRepository.findById(SEED_USER).orElseThrow();
        seedUser.addRole(entityManager.find(Role.class, (short) 1));
        learner = UserPrincipal.create(seedUser);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void restoreG04() {
        jdbc.update(
                "UPDATE content_items SET is_archived = FALSE, archived_at = NULL WHERE id = ?",
                G04);
    }

    @Test
    void listsSeedSets() throws Exception {
        String body =
                mockMvc.perform(get("/api/v1/practice-sets").with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode root = objectMapper.readTree(body);
        JsonNode items = root.path("items");
        assertThat(items.size()).isGreaterThanOrEqualTo(3);

        JsonNode s01 = findById(items, S01);
        assertThat(s01).isNotNull();
        assertThat(s01.path("category").asText()).isEqualTo("TOEIC");
        assertThat(s01.path("selectionMode").asText()).isEqualTo("FIXED");
        assertThat(s01.path("questionCount").asInt()).isEqualTo(24);
        assertThat(s01.path("groupCount").asInt()).isEqualTo(5);
        assertThat(s01.path("partNumber").isNull()).isTrue();

        assertThat(findById(items, S02)).isNotNull();
        assertThat(findById(items, S03)).isNotNull();
    }

    @Test
    void partNumberZeroReturnsMultiPartOnly() throws Exception {
        String body =
                mockMvc.perform(
                                get("/api/v1/practice-sets")
                                        .param("category", "TOEIC")
                                        .param("partNumber", "0")
                                        .with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode items = objectMapper.readTree(body).path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("id").asText()).isEqualTo(S01.toString());
    }

    @Test
    void partNumberWithNonToeicIs400() throws Exception {
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("category", "GRAMMAR")
                                .param("partNumber", "3")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("partNumber"));
    }

    @Test
    void archivedItemHidesFixedSet() throws Exception {
        jdbc.update(
                "UPDATE content_items SET is_archived = TRUE, archived_at = CURRENT_TIMESTAMP WHERE id = ?",
                G04);

        String listBody =
                mockMvc.perform(get("/api/v1/practice-sets").with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(findById(objectMapper.readTree(listBody).path("items"), S01)).isNull();

        mockMvc.perform(get("/api/v1/practice-sets/" + S01).with(user(learner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void searchEscapesWildcards() throws Exception {
        UUID wildSetId = UUID.randomUUID();
        UUID wildRevId = UUID.randomUUID();
        String literalTitle = "50%_off\\special";
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'PRACTICE_SET', ?)",
                wildSetId,
                SEED_USER);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)",
                wildRevId,
                wildSetId,
                SEED_USER,
                SEED_USER);
        jdbc.update(
                "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                wildRevId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?",
                wildRevId,
                wildSetId);
        jdbc.update(
                "INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config)"
                        + " VALUES (?, ?, 'GRAMMAR', ?, 'DYNAMIC', '{\"questionCount\":3}'::jsonb)",
                wildSetId,
                wildRevId,
                literalTitle);

        try {
            String literalMatch =
                    mockMvc.perform(
                                    get("/api/v1/practice-sets")
                                            .param("q", "50%_off\\")
                                            .with(user(learner)))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            JsonNode literalItems = objectMapper.readTree(literalMatch).path("items");
            assertThat(literalItems).hasSize(1);
            assertThat(literalItems.get(0).path("id").asText()).isEqualTo(wildSetId.toString());

            String wildcardAttempt =
                    mockMvc.perform(
                                    get("/api/v1/practice-sets")
                                            .param("q", "%")
                                            .with(user(learner)))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            JsonNode wildcardItems = objectMapper.readTree(wildcardAttempt).path("items");
            assertThat(wildcardItems).hasSize(1);
            assertThat(wildcardItems.get(0).path("id").asText()).isEqualTo(wildSetId.toString());
        } finally {
            jdbc.update(
                    "UPDATE content_items SET is_archived = TRUE, archived_at = CURRENT_TIMESTAMP WHERE id = ?",
                    wildSetId);
        }
    }

    @Test
    void detailHasPartBreakdown() throws Exception {
        String body =
                mockMvc.perform(get("/api/v1/practice-sets/" + S01).with(user(learner)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.id").value(S01.toString()))
                        .andExpect(jsonPath("$.questionCount").value(24))
                        .andExpect(jsonPath("$.groupCount").value(5))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode breakdown = objectMapper.readTree(body).path("partBreakdown");
        assertThat(breakdown).hasSize(7);

        JsonNode p1 = findPart(breakdown, 1);
        assertThat(p1.path("section").asText()).isEqualTo("LISTENING");
        assertThat(p1.path("questionCount").asInt()).isEqualTo(2);
        assertThat(p1.path("groupCount").asInt()).isEqualTo(0);

        JsonNode p3 = findPart(breakdown, 3);
        assertThat(p3.path("questionCount").asInt()).isEqualTo(3);
        assertThat(p3.path("groupCount").asInt()).isEqualTo(1);

        JsonNode p6 = findPart(breakdown, 6);
        assertThat(p6.path("questionCount").asInt()).isEqualTo(4);
        assertThat(p6.path("groupCount").asInt()).isEqualTo(1);

        JsonNode p7 = findPart(breakdown, 7);
        assertThat(p7.path("section").asText()).isEqualTo("READING");
        assertThat(p7.path("questionCount").asInt()).isEqualTo(7);
        assertThat(p7.path("groupCount").asInt()).isEqualTo(2);
    }

    @Test
    void learnerRoleRequired() throws Exception {
        mockMvc.perform(get("/api/v1/practice-sets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .with(
                                        user("admin@example.com")
                                                .authorities(
                                                        new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void queryValidationEdgeCases() throws Exception {
        // Whitespace-only q is ignored -> 200
        mockMvc.perform(get("/api/v1/practice-sets").param("q", "   ").with(user(learner)))
                .andExpect(status().isOk());

        // q of exactly 100 chars -> 200; 101 chars -> 400 (field=q)
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("q", "a".repeat(100))
                                .with(user(learner)))
                .andExpect(status().isOk());
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("q", "a".repeat(101))
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("q"));

        // partNumber without category -> 400 (field=partNumber)
        mockMvc.perform(get("/api/v1/practice-sets").param("partNumber", "3").with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("partNumber"));

        // partNumber out of range 0..7 -> 400 (field=partNumber)
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("category", "TOEIC")
                                .param("partNumber", "8")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("partNumber"));
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("category", "TOEIC")
                                .param("partNumber", "-1")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("partNumber"));

        // Invalid category & difficulty -> 400
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("category", "INVALID")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("category"));
        mockMvc.perform(
                        get("/api/v1/practice-sets")
                                .param("difficulty", "INVALID")
                                .with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("difficulty"));

        // Non-UUID practiceSetId -> 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/v1/practice-sets/not-a-uuid").with(user(learner)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void dynamicToeicDetailReturnsPartBreakdownWithNullCounts() throws Exception {
        UUID dynSetId = UUID.randomUUID();
        UUID dynRevId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'PRACTICE_SET', ?)",
                dynSetId,
                SEED_USER);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)",
                dynRevId,
                dynSetId,
                SEED_USER,
                SEED_USER);
        jdbc.update(
                "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                dynRevId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?",
                dynRevId,
                dynSetId);
        jdbc.update(
                "INSERT INTO practice_sets (id, published_revision_id, category, title, difficulty, description, selection_mode, selection_config)"
                        + " VALUES (?, ?, 'TOEIC', 'Dynamic TOEIC Set', 'HARD', 'Dynamic desc', 'DYNAMIC', '{\"questionCount\":10,\"partNumbers\":[5,1]}'::jsonb)",
                dynSetId,
                dynRevId);

        try {
            String body =
                    mockMvc.perform(get("/api/v1/practice-sets/" + dynSetId).with(user(learner)))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.difficulty").value("HARD"))
                            .andExpect(jsonPath("$.description").value("Dynamic desc"))
                            .andExpect(jsonPath("$.questionCount").value(10))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            JsonNode breakdown = objectMapper.readTree(body).path("partBreakdown");
            assertThat(breakdown).hasSize(2);
            assertThat(breakdown.get(0).path("partNumber").asInt()).isEqualTo(1);
            assertThat(breakdown.get(0).path("questionCount").isNull()).isTrue();
            assertThat(breakdown.get(1).path("partNumber").asInt()).isEqualTo(5);
            assertThat(breakdown.get(1).path("questionCount").isNull()).isTrue();
        } finally {
            jdbc.update(
                    "UPDATE content_items SET is_archived = TRUE, archived_at = CURRENT_TIMESTAMP WHERE id = ?",
                    dynSetId);
        }
    }

    private static JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode item : items) {
            if (id.toString().equals(item.path("id").asText())) {
                return item;
            }
        }
        return null;
    }

    private static JsonNode findPart(JsonNode breakdown, int partNumber) {
        for (JsonNode part : breakdown) {
            if (part.path("partNumber").asInt() == partNumber) {
                return part;
            }
        }
        throw new AssertionError("Missing part " + partNumber);
    }
}
