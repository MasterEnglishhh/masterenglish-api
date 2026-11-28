package com.masterenglish.api.m05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.support.M05Api;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Security, IDOR, CSRF, RBAC, media FK deletion protection, and ProblemDetail safety (T7 §3.M2).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SecurityAndOwnershipTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID M1 = UUID.fromString("e5000000-0002-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mockMvc;
    private M05Api api;
    private UserPrincipal owner;
    private UserPrincipal stranger;
    private UserPrincipal contentAdminOnly;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        api = new M05Api(mockMvc);
        owner = createUser("sec-owner", (short) 1);
        stranger = createUser("sec-stranger", (short) 1);
        contentAdminOnly = createUser("sec-cadmin", (short) 2);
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
    void idorStateGuardsProblemDetailsAndRbacAllHold() throws Exception {
        JsonNode attempt =
                mapper.readTree(
                        api.startPracticeSet(owner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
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

        // idorReturns404Everywhere + no questionId/setTitle leaked in ProblemDetail
        List<MvcResult> idorResults =
                List.of(
                        api.getAttempt(stranger, attemptId),
                        api.put(stranger, attemptId, snapId, optId, 0, UUID.randomUUID()),
                        api.submit(stranger, attemptId),
                        api.results(stranger, attemptId),
                        api.media(stranger, attemptId, M1));
        for (MvcResult res : idorResults) {
            assertThat(res.getResponse().getStatus()).isEqualTo(404);
            String body = res.getResponse().getContentAsString();
            JsonNode err = mapper.readTree(body);
            assertThat(err.path("code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(err.path("detail").asText())
                    .doesNotContain(snapId.toString(), "Seed TOEIC mixed");
            assertThat(body).doesNotContain("Seed TOEIC mixed");
            assertNoStackTrace(body);
        }

        // resultsBeforeSubmit409
        MvcResult earlyResults = api.results(owner, attemptId);
        assertThat(earlyResults.getResponse().getStatus()).isEqualTo(409);
        JsonNode earlyJson = mapper.readTree(earlyResults.getResponse().getContentAsString());
        assertThat(earlyJson.path("code").asText()).isEqualTo("ATTEMPT_NOT_SUBMITTED");
        assertThat(earlyJson.path("attemptStatus").asText()).isEqualTo("IN_PROGRESS");
        assertNoStackTrace(earlyResults.getResponse().getContentAsString());

        // putAfterSubmitted409
        assertThat(api.submit(owner, attemptId).getResponse().getStatus()).isEqualTo(200);
        MvcResult putSubmitted = api.put(owner, attemptId, snapId, optId, 0, UUID.randomUUID());
        assertThat(putSubmitted.getResponse().getStatus()).isEqualTo(409);
        JsonNode putSubJson = mapper.readTree(putSubmitted.getResponse().getContentAsString());
        assertThat(putSubJson.path("code").asText()).isEqualTo("ATTEMPT_NOT_OPEN");
        assertThat(putSubJson.path("attemptStatus").asText()).isEqualTo("SUBMITTED");
        assertThat(putSubJson.get("status").asInt()).isEqualTo(409);
        assertNoStackTrace(putSubmitted.getResponse().getContentAsString());

        // putAfterAbandoned409
        JsonNode abAttempt =
                mapper.readTree(
                        api.startPracticeSet(owner, S01, null, UUID.randomUUID())
                                .getResponse()
                                .getContentAsString());
        UUID abId = UUID.fromString(abAttempt.path("id").asText());
        UUID abSnapId =
                UUID.fromString(abAttempt.path("questions").get(0).path("snapshotId").asText());
        UUID abOptId =
                UUID.fromString(
                        abAttempt
                                .path("questions")
                                .get(0)
                                .path("options")
                                .get(0)
                                .path("optionId")
                                .asText());
        jdbc.update(
                "UPDATE attempts SET status = 'ABANDONED', abandoned_at = NOW() WHERE id = ?",
                abId);
        MvcResult putAb = api.put(owner, abId, abSnapId, abOptId, 0, UUID.randomUUID());
        assertThat(putAb.getResponse().getStatus()).isEqualTo(409);
        JsonNode putAbJson = mapper.readTree(putAb.getResponse().getContentAsString());
        assertThat(putAbJson.path("code").asText()).isEqualTo("ATTEMPT_NOT_OPEN");
        assertThat(putAbJson.path("attemptStatus").asText()).isEqualTo("ABANDONED");

        // csrfRequired -> 403
        String startPayload =
                "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\"" + S01 + "\"}}";
        assertThat(
                        mockMvc.perform(
                                        post("/api/v1/attempts")
                                                .with(user(owner))
                                                .header(
                                                        "Idempotency-Key",
                                                        UUID.randomUUID().toString())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(startPayload))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);
        assertThat(
                        mockMvc.perform(
                                        put("/api/v1/attempts/{a}/answers/{s}", abId, abSnapId)
                                                .with(user(owner))
                                                .header(
                                                        "Idempotency-Key",
                                                        UUID.randomUUID().toString())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        "{\"selectedOptionId\":null,\"expectedVersion\":0}"))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);
        assertThat(
                        mockMvc.perform(
                                        post("/api/v1/attempts/{id}/submit", abId)
                                                .with(user(owner)))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);

        // authRequired -> 401 across endpoints
        assertThat(
                        mockMvc.perform(get("/api/v1/practice-sets"))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(mockMvc.perform(get("/api/v1/attempts")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
        assertThat(
                        mockMvc.perform(get("/api/v1/attempts/{id}", attemptId))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(
                        mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(
                        mockMvc.perform(get("/api/v1/attempts/{a}/media/{m}", attemptId, M1))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(
                        mockMvc.perform(
                                        post("/api/v1/attempts")
                                                .with(
                                                        org.springframework.security.test.web
                                                                .servlet.request
                                                                .SecurityMockMvcRequestPostProcessors
                                                                .csrf())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(startPayload))
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);

        // learnerRoleRequired -> 403 for CONTENT_ADMIN only
        assertThat(api.getAttempt(contentAdminOnly, attemptId).getResponse().getStatus())
                .isEqualTo(403);
        assertThat(api.catalog(contentAdminOnly, "TOEIC", null).getResponse().getStatus())
                .isEqualTo(403);
    }

    @Test
    void mediaInAttemptCannotBeDeleted() throws Exception {
        UUID attemptId =
                UUID.fromString(
                        mapper.readTree(
                                        api.startPracticeSet(owner, S01, null, UUID.randomUUID())
                                                .getResponse()
                                                .getContentAsString())
                                .path("id")
                                .asText());
        UUID standaloneMedia = UUID.randomUUID();
        String hex = standaloneMedia.toString().replace("-", "");
        jdbc.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key,"
                        + " original_filename, mime_type, file_size_bytes, duration_ms, checksum_sha256,"
                        + " uploaded_by, status) VALUES (?, 'AUDIO', 'CONTENT', 'sec-bucket', ?, ?,"
                        + " 'audio/mpeg', 10000, 2000, ?, ?, 'READY')",
                standaloneMedia,
                "content/sec/" + standaloneMedia + ".mp3",
                standaloneMedia + ".mp3",
                hex + hex,
                owner.getId());
        jdbc.update(
                "INSERT INTO attempt_media_refs (attempt_id, media_asset_id) VALUES (?, ?)",
                attemptId,
                standaloneMedia);

        assertThat(
                        jdbc.queryForObject(
                                "SELECT confdeltype::text FROM pg_constraint WHERE conname ="
                                        + " 'fk_attempt_media_refs_media_asset_id_media_assets'",
                                String.class))
                .isEqualTo("r");
        assertThatThrownBy(
                        () -> jdbc.update("DELETE FROM media_assets WHERE id = ?", standaloneMedia))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        ex -> {
                            Throwable cause =
                                    org.springframework.core.NestedExceptionUtils
                                            .getMostSpecificCause(ex);
                            assertThat(cause).isInstanceOf(SQLException.class);
                            assertThat(((SQLException) cause).getSQLState()).isEqualTo("23503");
                            assertThat(cause.getMessage())
                                    .contains("fk_attempt_media_refs_media_asset_id_media_assets");
                        });
    }

    private static void assertNoStackTrace(String body) {
        assertThat(body).doesNotContain("Exception", "at com.", "org.springframework");
    }

    private UserPrincipal createUser(String prefix, short roleId) {
        User u = new User(prefix + "-" + UUID.randomUUID() + "@example.com", "x", "Sec", prefix);
        u.addRole(entityManager.find(Role.class, roleId));
        u.markEmailVerified(Instant.now());
        return UserPrincipal.create(userRepository.saveAndFlush(u));
    }
}
