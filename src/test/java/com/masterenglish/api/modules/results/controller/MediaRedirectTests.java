package com.masterenglish.api.modules.results.controller;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MediaRedirectTests {

    private static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID M1 = UUID.fromString("e5000000-0002-4000-8000-000000000001");
    private static final UUID M9_NOT_IN_S01 =
            UUID.fromString("e5000000-0002-4000-8000-000000000009");
    private static final String SEED_BUCKET = "masterenglish-local-seed";

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        User u =
                new User(
                        "media-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Media",
                        "Learner");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(java.time.Instant.now());
        u = userRepository.saveAndFlush(u);
        learner = UserPrincipal.create(u);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void storageOff503() throws Exception {
        UUID attemptId = startS01(mockMvc, learner, mapper);

        mockMvc.perform(get("/api/v1/attempts/{id}/media/{m}", attemptId, M1).with(user(learner)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    void unknownMedia404() throws Exception {
        UUID attemptId = startS01(mockMvc, learner, mapper);

        mockMvc.perform(
                        get("/api/v1/attempts/{id}/media/{m}", attemptId, M9_NOT_IN_S01)
                                .with(user(learner)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Nested
    @Import(TestcontainersConfiguration.class)
    @SpringBootTest
    @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
    class WithConfiguredStorage {

        @Autowired private Flyway nestedFlyway;
        @Autowired private JdbcTemplate nestedJdbc;
        @Autowired private WebApplicationContext nestedContext;
        @Autowired private UserRepository nestedUsers;
        @Autowired private EntityManager nestedEm;
        @MockitoBean private PronunciationStorage storage;

        private MockMvc nestedMvc;
        private UserPrincipal nestedLearner;

        @BeforeEach
        void setUpNested() {
            LocalM05SeedRunner.seedFlyway(nestedFlyway).migrate();
            User u =
                    new User(
                            "media-nested-"
                                    + UUID.randomUUID().toString().substring(0, 8)
                                    + "@example.com",
                            "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                            "Media",
                            "Nested");
            u.addRole(nestedEm.find(Role.class, (short) 1));
            u.markEmailVerified(java.time.Instant.now());
            u = nestedUsers.saveAndFlush(u);
            nestedLearner = UserPrincipal.create(u);
            nestedMvc =
                    MockMvcBuilders.webAppContextSetup(nestedContext)
                            .apply(springSecurity())
                            .build();
        }

        @Test
        void redirect302WhenStorageMocked() throws Exception {
            URI signed = URI.create("https://r2.example.test/signed-asset");
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            when(storage.signGet(anyString())).thenReturn(signed);

            UUID attemptId = startS01(nestedMvc, nestedLearner, mapper);

            nestedMvc
                    .perform(
                            get("/api/v1/attempts/{id}/media/{m}", attemptId, M1)
                                    .with(user(nestedLearner)))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", signed.toString()))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"));
        }

        @Test
        void unknownMedia404() throws Exception {
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            UUID attemptId = startS01(nestedMvc, nestedLearner, mapper);

            nestedMvc
                    .perform(
                            get("/api/v1/attempts/{id}/media/{m}", attemptId, UUID.randomUUID())
                                    .with(user(nestedLearner)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }

        @Test
        void revokedContentReturns503WithoutSigning() throws Exception {
            when(storage.bucket()).thenReturn(SEED_BUCKET);
            UUID attemptId = startS01(nestedMvc, nestedLearner, mapper);
            UUID revokedItemId =
                    nestedJdbc.queryForObject(
                            "SELECT cr.content_item_id FROM revision_media_refs rmr"
                                    + " JOIN content_revisions cr ON cr.id = rmr.revision_id"
                                    + " WHERE rmr.media_id = ? LIMIT 1",
                            UUID.class,
                            M1);
            nestedJdbc.update(
                    "UPDATE content_items SET access_revoked_at = CURRENT_TIMESTAMP,"
                            + " access_revoke_reason = 'Revoked for audit test' WHERE id = ?",
                    revokedItemId);
            try {
                nestedMvc
                        .perform(
                                get("/api/v1/attempts/{id}/media/{m}", attemptId, M1)
                                        .with(user(nestedLearner)))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
                verify(storage, never()).signGet(anyString());
            } finally {
                nestedJdbc.update(
                        "UPDATE content_items SET access_revoked_at = NULL,"
                                + " access_revoke_reason = NULL WHERE id = ?",
                        revokedItemId);
            }
        }
    }

    private static UUID startS01(MockMvc mvc, UserPrincipal principal, ObjectMapper objectMapper)
            throws Exception {
        String body =
                mvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(principal))
                                        .with(csrf())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                        + S01
                                                        + "\"}}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return UUID.fromString(objectMapper.readTree(body).path("id").asText());
    }
}
