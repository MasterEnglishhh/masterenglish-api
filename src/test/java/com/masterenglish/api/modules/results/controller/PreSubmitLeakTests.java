package com.masterenglish.api.modules.results.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.Query;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PreSubmitLeakTests {

    private static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");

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
                        "leak-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Leak",
                        "Learner");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(java.time.Instant.now());
        u = userRepository.saveAndFlush(u);
        learner = UserPrincipal.create(u);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void activeJsonHasNoPrivateKeys() throws Exception {
        for (UUID setId : List.of(S01, S02)) {
            String startJson =
                    mockMvc.perform(
                                    post("/api/v1/attempts")
                                            .with(user(learner))
                                            .with(csrf())
                                            .header("Idempotency-Key", UUID.randomUUID().toString())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                            + setId
                                                            + "\"}}"))
                            .andExpect(status().isCreated())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            String attemptId = mapper.readTree(startJson).path("id").asText();
            String getJson =
                    mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();

            for (String json : List.of(startJson, getJson)) {
                assertThat(json)
                        .doesNotContain("correct_option_snapshot_id")
                        .doesNotContain("correctOptionSnapshotId")
                        .doesNotContain("correct_option_ordinal")
                        .doesNotContain("correctOptionOrdinal")
                        .doesNotContain("\"explanation\"")
                        .doesNotContain("\"evidence\"")
                        .doesNotContain("option_transcripts")
                        .doesNotContain("prompt_transcript")
                        .doesNotContain("private_snapshot")
                        .doesNotContain("answer_key_snapshot");
            }
        }
    }

    @Test
    void activeJsonHasNoPrivateText() throws Exception {
        String startJson =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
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

        String attemptId = mapper.readTree(startJson).path("id").asText();
        String getJson =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        List<String> groupPrivateTexts =
                jdbc.queryForList(
                        "SELECT private_snapshot::text FROM attempt_group_snapshots WHERE attempt_id = ?::uuid AND private_snapshot IS NOT NULL",
                        String.class,
                        attemptId);
        assertThat(groupPrivateTexts).isNotEmpty();

        List<String> explanations =
                jdbc.queryForList(
                        "SELECT answer_key_snapshot->>'explanation' FROM attempt_question_snapshots WHERE attempt_id = ?::uuid",
                        String.class,
                        attemptId);
        List<String> labelOnlyOptionTexts =
                jdbc.queryForList(
                        "SELECT t->>'text' FROM attempt_question_snapshots s,"
                                + " jsonb_array_elements(s.answer_key_snapshot->'option_transcripts') t"
                                + " WHERE s.attempt_id = ?::uuid",
                        String.class,
                        attemptId);
        List<String> p2PromptTranscripts =
                jdbc.queryForList(
                        "SELECT answer_key_snapshot->'prompt_transcript'->>'text'"
                                + " FROM attempt_question_snapshots WHERE attempt_id = ?::uuid"
                                + " AND jsonb_exists(answer_key_snapshot, 'prompt_transcript')",
                        String.class,
                        attemptId);

        assertThat(explanations).isNotEmpty();
        assertThat(labelOnlyOptionTexts).isNotEmpty();
        assertThat(p2PromptTranscripts).isNotEmpty();

        List<String> groupSegmentTexts =
                jdbc.queryForList(
                        "SELECT seg->>'text' FROM attempt_group_snapshots g,"
                                + " jsonb_array_elements(g.private_snapshot->'materials') m,"
                                + " jsonb_array_elements(m->'body'->'segments') seg"
                                + " WHERE g.attempt_id = ?::uuid AND g.private_snapshot IS NOT NULL"
                                + " AND seg->>'text' IS NOT NULL",
                        String.class,
                        attemptId);
        assertThat(groupSegmentTexts).isNotEmpty();
        assertThat(groupSegmentTexts).anyMatch(t -> t.contains("Room B"));
        assertThat(groupSegmentTexts)
                .anyMatch(t -> t.contains("Norvik Electronics") || t.contains("visitor badges"));

        for (String payload : List.of(startJson, getJson)) {
            for (String segText : groupSegmentTexts) {
                assertThat(payload).doesNotContain(segText);
            }
            for (String exp : explanations) {
                assertThat(payload).doesNotContain(exp);
            }
            for (String optText : labelOnlyOptionTexts) {
                assertThat(payload).doesNotContain(optText);
            }
            for (String pt : p2PromptTranscripts) {
                assertThat(payload).doesNotContain(pt);
            }
        }
    }

    @Test
    void repositoryActiveQueriesSelectNoPrivateColumns() {
        List<String> activeQueryMethods =
                List.of(
                        "findHeader",
                        "findPublicGroups",
                        "findPublicQuestions",
                        "findPublicOptions",
                        "findSavedAnswers");
        for (Method method : AttemptRepository.class.getDeclaredMethods()) {
            if (activeQueryMethods.contains(method.getName())) {
                Query query = method.getAnnotation(Query.class);
                assertThat(query).as(method.getName()).isNotNull();
                String sql = query.value();
                assertThat(sql)
                        .as("Query %s must not select private snapshot columns", method.getName())
                        .doesNotContain("private_snapshot")
                        .doesNotContain("answer_key_snapshot")
                        .doesNotContain("is_correct")
                        .doesNotContain("source_option_id");
            }
        }
    }

    @Test
    void submittedActiveGetHasNoPrivateFields() throws Exception {
        String startJson =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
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
        String attemptId = mapper.readTree(startJson).path("id").asText();

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        String getJson =
                mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertThat(getJson)
                .doesNotContain("\"review\"")
                .doesNotContain("\"reviewMaterials\"")
                .doesNotContain("\"correctOptionId\"")
                .doesNotContain("\"isCorrect\"")
                .doesNotContain("correct_option_snapshot_id")
                .doesNotContain("\"explanation\"")
                .doesNotContain("option_transcripts")
                .doesNotContain("prompt_transcript")
                .doesNotContain("private_snapshot")
                .doesNotContain("answer_key_snapshot");
    }

    @Test
    void activeAttemptBlocksAfterSubmitMediaUntilSubmitted() throws Exception {
        String startJson =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(user(learner))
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
        String attemptId = mapper.readTree(startJson).path("id").asText();

        UUID privateMediaId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO media_assets (
                    id, media_type, purpose, bucket, object_key, original_filename,
                    mime_type, file_size_bytes, width, height, checksum_sha256,
                    uploaded_by, status)
                VALUES (
                    ?::uuid, 'IMAGE', 'CONTENT', 'test-bucket', ?, 'private-after-submit.png',
                    'image/png', 1024, 100, 100, ?, ?::uuid, 'READY')
                """,
                privateMediaId.toString(),
                "content/" + privateMediaId + ".png",
                "a".repeat(64),
                learner.getId().toString());
        jdbc.update(
                "INSERT INTO attempt_media_refs (attempt_id, media_asset_id)"
                        + " VALUES (?::uuid, ?::uuid)",
                attemptId,
                privateMediaId.toString());

        mockMvc.perform(
                        get("/api/v1/attempts/{id}/media/{mediaId}", attemptId, privateMediaId)
                                .with(user(learner)))
                .andExpect(status().isNotFound());

        mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        get("/api/v1/attempts/{id}/media/{mediaId}", attemptId, privateMediaId)
                                .with(user(learner)))
                .andExpect(status().isServiceUnavailable());
    }
}
