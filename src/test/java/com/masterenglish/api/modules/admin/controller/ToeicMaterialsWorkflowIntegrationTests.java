package com.masterenglish.api.modules.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@EnabledIf("isDockerAvailable")
class ToeicMaterialsWorkflowIntegrationTests {

    static boolean isDockerAvailable() {
        try {
            org.testcontainers.DockerClientFactory.instance().client();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private ContentSourceRepository sourceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @MockitoBean private MediaStorage mediaStorage;

    private MockMvc mockMvc;
    private User contentAdmin;
    private User reviewerAdmin;
    private User learner;
    private ContentSource activeSource;

    @BeforeEach
    void setUp() {
        ImportStorageFixture.stub(mediaStorage);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        cleanUp();

        transactionTemplate.execute(
                status -> {
                    Role contentRole =
                            roleRepository.findByCode(RoleCode.CONTENT_ADMIN).orElseThrow();
                    Role sysRole = roleRepository.findByCode(RoleCode.SYSTEM_ADMIN).orElseThrow();
                    Role learnerRole = roleRepository.findByCode(RoleCode.LEARNER).orElseThrow();

                    contentAdmin =
                            saveUser(
                                    "toeic.author-" + UUID.randomUUID() + "@example.com",
                                    "Author",
                                    contentRole);
                    reviewerAdmin =
                            saveUser(
                                    "toeic.reviewer-" + UUID.randomUUID() + "@example.com",
                                    "Reviewer",
                                    contentRole,
                                    sysRole);
                    learner =
                            saveUser(
                                    "toeic.learner-" + UUID.randomUUID() + "@example.com",
                                    "Learner",
                                    learnerRole);

                    activeSource =
                            sourceRepository.save(
                                    new ContentSource(
                                            UUID.randomUUID(),
                                            "TOEIC Chuẩn MasterEnglish",
                                            "SELF_AUTHORED",
                                            null,
                                            "MasterEnglish Team",
                                            "CC-BY-4.0",
                                            null,
                                            "Nguồn nội bộ TOEIC",
                                            null,
                                            "ACTIVE",
                                            contentAdmin.getId()));
                    return null;
                });
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private User saveUser(String email, String firstName, Role... roles) {
        User u =
                new User(
                        email,
                        "$2a$12$D4YF1N6gL/x5U12345678u0w7W.zZ6t1m7U9y9X3mN.rLw5QkOe",
                        firstName,
                        "Toeic");
        for (Role r : roles) {
            u.addRole(r);
        }
        u.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(u);
    }

    private void cleanUp() {
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                transactionTemplate.execute(
                        status -> {
                            jdbcTemplate.execute(
                                    """
                                    TRUNCATE TABLE
                                        storage_allocations,
                                        import_job_rows,
                                        import_jobs,
                                        question_options,
                                        question_topics,
                                        questions,
                                        question_groups,
                                        grammar_lessons,
                                        grammar_topics,
                                        revision_media_refs,
                                        revision_dependencies,
                                        content_source_links,
                                        content_revisions,
                                        content_items,
                                        media_assets,
                                        content_sources
                                    CASCADE
                                    """);
                            return null;
                        });
                return;
            } catch (org.springframework.dao.PessimisticLockingFailureException ex) {
                if (attempt == 4) {
                    throw ex;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ex;
                }
            }
        }
    }

    @Test
    void part3AndPart4GroupsPublishWithAudioTranscriptAndOptionalImage() throws Exception {
        UUID audio3 = insertMedia("AUDIO", "READY", "p3.mp3");
        UUID image3 = insertMedia("IMAGE", "READY", "p3-chart.png");
        UUID audio4 = insertMedia("AUDIO", "READY", "p4.mp3");

        Map<String, Object> p3 =
                groupPayload(
                        3,
                        "CONVERSATION",
                        "Part 3 Airport schedule",
                        List.of(
                                audioMat("audio", 1, audio3, 32),
                                imageMat("graphic", 2, image3, "Gate map", "ILLUSTRATION", null),
                                transcriptMat(3, "W-Am", "M-Cn")),
                        childrenList(3, 3, false));

        Map<String, Object> p4 =
                groupPayload(
                        4,
                        "TALK",
                        "Part 4 Morning briefing",
                        List.of(audioMat("audio", 1, audio4, 28), transcriptMat(2, "N", "W-Br")),
                        childrenList(4, 3, false));

        UUID g3ItemId = createAndPublishGroup(p3);
        UUID g4ItemId = createAndPublishGroup(p4);
        UUID setId = createAndPublishSet("Part 3 & 4 Set", List.of(g3ItemId, g4ItemId));

        JsonNode attempt = startPracticeAttempt(setId, 6);
        assertThat(attempt.path("groups")).hasSize(2);
        assertThat(attempt.path("groups").get(0).path("materials"))
                .extracting(m -> m.path("materialType").asText())
                .containsExactly("AUDIO", "IMAGE");
        assertThat(attempt.path("groups").get(1).path("materials"))
                .extracting(m -> m.path("materialType").asText())
                .containsExactly("AUDIO");
    }

    @Test
    void part6TextWithOptionalImagePublishesAndPreservesBlankScoring() throws Exception {
        UUID diagram = insertMedia("IMAGE", "READY", "p6-floorplan.png");
        List<Map<String, Object>> inlines = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            inlines.add(Map.of("type", "text", "text", "Part six line " + i + " "));
            inlines.add(Map.of("type", "blank", "blank_key", "b" + i));
        }
        List<Map<String, Object>> children = childrenList(6, 4, true);

        Map<String, Object> p6 =
                groupPayload(
                        6,
                        "TEXT_COMPLETION",
                        "Part 6 Office renovation",
                        List.of(
                                richTextMat("doc1", 1, "NOTICE", "Renovation Plan", inlines),
                                imageMat(
                                        "graphic",
                                        2,
                                        diagram,
                                        "Office floor plan",
                                        "ILLUSTRATION",
                                        null)),
                        children);

        UUID g6ItemId = createAndPublishGroup(p6);
        UUID setId = createAndPublishSet("Part 6 With Image Set", List.of(g6ItemId));

        JsonNode attempt = startPracticeAttempt(setId, 4);
        UUID attemptId = UUID.fromString(attempt.path("id").asText());
        assertThat(attempt.path("groups").get(0).path("materials"))
                .extracting(m -> m.path("materialType").asText())
                .containsExactly("RICH_TEXT", "IMAGE");

        // Trả lời đúng 3/4 câu (đáp án đúng ở option đầu tiên của mỗi câu)
        JsonNode questions = attempt.path("questions");
        assertThat(questions).hasSize(4);
        for (int i = 0; i < 4; i++) {
            JsonNode q = questions.get(i);
            UUID snapshotId = UUID.fromString(q.path("snapshotId").asText());
            int pickIdx = i < 3 ? 0 : 1;
            UUID optionId =
                    UUID.fromString(q.path("options").get(pickIdx).path("optionId").asText());
            mockMvc.perform(
                            put(
                                            "/api/v1/attempts/{attemptId}/answers/{snapshotId}",
                                            attemptId,
                                            snapshotId)
                                    .with(csrf())
                                    .with(user(UserPrincipal.create(learner)))
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            mapper.writeValueAsString(
                                                    Map.of(
                                                            "selectedOptionId",
                                                            optionId,
                                                            "expectedVersion",
                                                            0))))
                    .andExpect(status().isOk());
        }
        MvcResult submitted =
                mockMvc.perform(
                                post("/api/v1/attempts/{attemptId}/submit", attemptId)
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(learner))))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode score = mapper.readTree(submitted.getResponse().getContentAsString());
        assertThat(score.path("result").path("correctCount").asInt()).isEqualTo(3);
    }

    @Test
    void part7ImageOnlyInvoiceAndMultiDocumentPreserveOrderAndPublish() throws Exception {
        UUID invoiceImg = insertMedia("IMAGE", "READY", "invoice-2026.png");
        UUID emailImg = insertMedia("IMAGE", "READY", "reply-scan.png");

        String importJson =
                mapper.writeValueAsString(
                        Map.of(
                                "schema_version",
                                1,
                                "items",
                                List.of(
                                        Map.of(
                                                "external_key",
                                                "p7_invoice",
                                                "part",
                                                7,
                                                "title",
                                                "Part 7 Invoice 2026",
                                                "documents",
                                                List.of(
                                                        Map.of(
                                                                "kind",
                                                                "INVOICE",
                                                                "title",
                                                                "Invoice #2026",
                                                                "image",
                                                                "invoice-2026.png",
                                                                "image_alt",
                                                                "Scanned vendor invoice with itemized charges")),
                                                "children",
                                                List.of(
                                                        simpleChild("How much is shipping?"),
                                                        simpleChild("Who signed the receipt?"))))));

        MockMultipartFile file =
                new MockMultipartFile(
                        "file",
                        "p7-invoice.json",
                        MediaType.APPLICATION_JSON_VALUE,
                        importJson.getBytes(StandardCharsets.UTF_8));
        MvcResult importRes =
                mockMvc.perform(
                                multipart("/api/v1/admin/import/jobs")
                                        .file(file)
                                        .param("module", "QUESTION_BANK")
                                        .param("requestId", UUID.randomUUID().toString())
                                        .param("namespace", "p7-inv-" + UUID.randomUUID())
                                        .param("sourceId", activeSource.getId().toString())
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin))))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.failedRows").value(0))
                        .andReturn();
        UUID jobId =
                UUID.fromString(
                        mapper.readTree(importRes.getResponse().getContentAsString())
                                .path("id")
                                .asText());

        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/confirm", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/submit", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/approve", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/publish", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(3));

        UUID invoiceGroupItemId =
                jdbcTemplate.queryForObject(
                        "SELECT id FROM content_items WHERE content_type = 'QUESTION_GROUP'",
                        UUID.class);

        Map<String, Object> multiDoc =
                groupPayload(
                        7,
                        "PASSAGE",
                        "Part 7 Double passage image then email",
                        List.of(
                                imageMat(
                                        "doc1",
                                        1,
                                        emailImg,
                                        "First notice image",
                                        "READING_DOCUMENT",
                                        "Document 1 Notice"),
                                richTextMat(
                                        "doc2",
                                        2,
                                        "EMAIL",
                                        "Document 2 Reply",
                                        List.of(
                                                Map.of(
                                                        "type",
                                                        "text",
                                                        "text",
                                                        "Please confirm the updated invoice.")))),
                        childrenList(7, 2, false));
        UUID multiDocItemId = createAndPublishGroup(multiDoc);

        UUID setId =
                createAndPublishSet(
                        "Part 7 Showcase Set", List.of(invoiceGroupItemId, multiDocItemId));
        JsonNode attempt = startPracticeAttempt(setId, 4);
        assertThat(attempt.path("groups")).hasSize(2);
        JsonNode firstMat = attempt.path("groups").get(0).path("materials").get(0);
        assertThat(firstMat.path("materialType").asText()).isEqualTo("IMAGE");
        assertThat(firstMat.path("body").path("document_role").asText())
                .isEqualTo("READING_DOCUMENT");
        assertThat(firstMat.path("body").path("title").asText()).isEqualTo("Invoice #2026");

        JsonNode secondMats = attempt.path("groups").get(1).path("materials");
        assertThat(secondMats).hasSize(2);
        assertThat(secondMats.get(0).path("materialType").asText()).isEqualTo("IMAGE");
        assertThat(secondMats.get(0).path("position").asInt()).isEqualTo(1);
        assertThat(secondMats.get(1).path("materialType").asText()).isEqualTo("RICH_TEXT");
        assertThat(secondMats.get(1).path("position").asInt()).isEqualTo(2);
    }

    @Test
    void part7RejectsIllustrationOnlyInsertionWithoutTextAnchorsAndNonReadyMedia()
            throws Exception {
        UUID readyImg = insertMedia("IMAGE", "READY", "illus.png");
        UUID pendingImg = insertMedia("IMAGE", "PENDING", "pending.png");

        // 1. Part 7 chỉ có ILLUSTRATION -> validate thất bại V-14
        Map<String, Object> illustrationOnly =
                groupPayload(
                        7,
                        "PASSAGE",
                        "Part 7 Illustration only invalid",
                        List.of(
                                imageMat(
                                        "graphic",
                                        1,
                                        readyImg,
                                        "Decorative picture",
                                        "ILLUSTRATION",
                                        null)),
                        childrenList(7, 2, false));
        UUID revIllus = createGroupDraft(illustrationOnly);
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", revIllus)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));

        // 2. Part 7 ảnh thuần (READING_DOCUMENT) + câu con INSERTION_POSITION -> validate câu con
        // thất bại V-05
        List<Map<String, Object>> insertChildren = childrenList(7, 2, false);
        insertChildren.get(0).put("question_kind", "INSERTION_POSITION");
        insertChildren.get(0).put("insert_sentence", "Inserted sentence here.");
        insertChildren.get(0).put("refs", List.of(Map.of("material_key", "doc1")));
        Map<String, Object> imagePlusInsert =
                groupPayload(
                        7,
                        "PASSAGE",
                        "Part 7 Image + INSERTION_POSITION invalid",
                        List.of(
                                imageMat(
                                        "doc1",
                                        1,
                                        readyImg,
                                        "Invoice scan",
                                        "READING_DOCUMENT",
                                        "Invoice")),
                        insertChildren);
        mockMvc.perform(
                        post("/api/v1/admin/content/question-groups")
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "data",
                                                        imagePlusInsert,
                                                        "sourceIds",
                                                        List.of(activeSource.getId()),
                                                        "changeSummary",
                                                        "Invalid insert"))))
                .andExpect(status().isCreated());
        List<UUID> childRevs =
                jdbcTemplate.queryForList(
                        """
                        SELECT cr.id FROM content_revisions cr
                        JOIN content_items ci ON ci.id = cr.content_item_id
                        WHERE ci.content_type = 'QUESTION'
                        """,
                        UUID.class);
        boolean anyInvalid = false;
        for (UUID revId : childRevs) {
            MvcResult vRes =
                    mockMvc.perform(
                                    post("/api/v1/admin/content/revisions/{id}/validate", revId)
                                            .with(csrf())
                                            .with(user(UserPrincipal.create(contentAdmin))))
                            .andExpect(status().isOk())
                            .andReturn();
            if (!mapper.readTree(vRes.getResponse().getContentAsString())
                    .path("valid")
                    .asBoolean(true)) {
                anyInvalid = true;
            }
        }
        assertThat(anyInvalid).isTrue();

        // 3. Part 7 dùng media PENDING_VERIFICATION -> validate thất bại
        Map<String, Object> pendingMediaGroup =
                groupPayload(
                        7,
                        "PASSAGE",
                        "Part 7 Pending media invalid",
                        List.of(
                                imageMat(
                                        "doc1",
                                        1,
                                        pendingImg,
                                        "Not ready",
                                        "READING_DOCUMENT",
                                        "Pending")),
                        childrenList(7, 2, false));
        UUID revPending = createGroupDraft(pendingMediaGroup);
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", revPending)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));
    }

    private UUID createGroupDraft(Map<String, Object> data) throws Exception {
        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/admin/content/question-groups")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "data",
                                                                data,
                                                                "sourceIds",
                                                                List.of(activeSource.getId()),
                                                                "changeSummary",
                                                                "Draft group"))))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                mapper.readTree(created.getResponse().getContentAsString())
                        .path("latestRevisionId")
                        .asText());
    }

    private UUID createAndPublishGroup(Map<String, Object> data) throws Exception {
        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/admin/content/question-groups")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "data",
                                                                data,
                                                                "sourceIds",
                                                                List.of(activeSource.getId()),
                                                                "changeSummary",
                                                                "Group publish"))))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                mapper.readTree(created.getResponse().getContentAsString()).path("id").asText());
    }

    private UUID createAndPublishSet(String title, List<UUID> groupItemIds) throws Exception {
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < groupItemIds.size(); i++) {
            items.add(Map.of("position", i + 1, "group_id", groupItemIds.get(i)));
        }
        Map<String, Object> setData = new LinkedHashMap<>();
        setData.put("category", "TOEIC");
        setData.put("title", title);
        setData.put("difficulty", "MEDIUM");
        setData.put("selection_mode", "FIXED");
        setData.put("selection_config", Map.of());
        setData.put("time_limit_seconds", 900);
        setData.put("items", items);

        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/admin/content/practice-sets")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "data",
                                                                setData,
                                                                "sourceIds",
                                                                List.of(activeSource.getId()),
                                                                "changeSummary",
                                                                "Set"))))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID setItemId =
                UUID.fromString(
                        mapper.readTree(created.getResponse().getContentAsString())
                                .path("id")
                                .asText());
        String bundle = "/api/v1/admin/content/practice-sets/" + setItemId + "/bundle";
        mockMvc.perform(
                        post(bundle + "/submit")
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post(bundle + "/publish")
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        return setItemId;
    }

    private JsonNode startPracticeAttempt(UUID practiceSetId, int count) throws Exception {
        MvcResult started =
                mockMvc.perform(
                                post("/api/v1/attempts")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(learner)))
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "source",
                                                                Map.of(
                                                                        "type",
                                                                        "PRACTICE_SET",
                                                                        "practiceSetId",
                                                                        practiceSetId),
                                                                "mode",
                                                                "PRACTICE"))))
                        .andExpect(status().isCreated())
                        .andReturn();
        return mapper.readTree(started.getResponse().getContentAsString());
    }

    private UUID insertMedia(String mediaType, String status, String filename) {
        UUID id = UUID.randomUUID();
        String hex = id.toString().replace("-", "");
        boolean image = "IMAGE".equals(mediaType);
        boolean ready = "READY".equals(status);
        jdbcTemplate.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key,"
                        + " original_filename, mime_type, file_size_bytes, duration_ms, width,"
                        + " height, checksum_sha256, uploaded_by, status) VALUES (?, ?,"
                        + " 'CONTENT', 'bench-test', ?, ?, ?, 4096, ?, ?, ?, ?, ?, ?)",
                id,
                mediaType,
                ready ? "content/test/" + id : null,
                filename,
                image ? "image/png" : "audio/mpeg",
                image ? null : 30000,
                image ? 1000 : null,
                image ? 1400 : null,
                hex + hex,
                contentAdmin.getId(),
                status);
        return id;
    }

    private static Map<String, Object> groupPayload(
            int part,
            String groupType,
            String title,
            List<Map<String, Object>> materials,
            List<Map<String, Object>> children) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "TOEIC");
        data.put("part_number", part);
        data.put("group_type", groupType);
        data.put("title", title);
        data.put("materials", materials);
        data.put("children", children);
        return data;
    }

    private static Map<String, Object> audioMat(String key, int pos, UUID mediaId, int seconds) {
        Map<String, Object> mat = new LinkedHashMap<>();
        mat.put("material_key", key);
        mat.put("material_type", "AUDIO");
        mat.put("visibility", "BEFORE_SUBMIT");
        mat.put("position", pos);
        mat.put("media_asset_id", mediaId.toString());
        mat.put("body", Map.of("duration_seconds", seconds));
        return mat;
    }

    private static Map<String, Object> imageMat(
            String key, int pos, UUID mediaId, String alt, String role, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("alt_text", alt);
        if (role != null) {
            body.put("document_role", role);
        }
        if (title != null) {
            body.put("title", title);
        }
        Map<String, Object> mat = new LinkedHashMap<>();
        mat.put("material_key", key);
        mat.put("material_type", "IMAGE");
        mat.put("visibility", "BEFORE_SUBMIT");
        mat.put("position", pos);
        mat.put("media_asset_id", mediaId.toString());
        mat.put("body", body);
        return mat;
    }

    private static Map<String, Object> transcriptMat(int pos, String s1, String s2) {
        return Map.of(
                "material_key",
                "transcript",
                "material_type",
                "TRANSCRIPT",
                "visibility",
                "AFTER_SUBMIT",
                "position",
                pos,
                "body",
                Map.of(
                        "segments",
                        List.of(
                                Map.of("type", "speech", "speaker", s1, "text", "First line."),
                                Map.of("type", "speech", "speaker", s2, "text", "Second line."))));
    }

    private static Map<String, Object> richTextMat(
            String key, int pos, String kind, String title, List<Map<String, Object>> inlines) {
        return Map.of(
                "material_key",
                key,
                "material_type",
                "RICH_TEXT",
                "visibility",
                "BEFORE_SUBMIT",
                "position",
                pos,
                "body",
                Map.of(
                        "document_kind",
                        kind,
                        "title",
                        title,
                        "blocks",
                        List.of(Map.of("type", "paragraph", "inlines", inlines))));
    }

    private static List<Map<String, Object>> childrenList(int part, int count, boolean part6) {
        List<Map<String, Object>> children = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            UUID a = UUID.randomUUID();
            UUID b = UUID.randomUUID();
            UUID c = UUID.randomUUID();
            UUID d = UUID.randomUUID();
            Map<String, Object> child = new LinkedHashMap<>();
            child.put("category", "TOEIC");
            child.put("part_number", part);
            child.put("question_type_code", "SINGLE_CHOICE");
            child.put("practice_mode", "STANDARD");
            child.put("difficulty", "MEDIUM");
            child.put("question_kind", "STANDARD");
            child.put("option_order", "FIXED");
            if (part6) {
                child.put("blank_key", "b" + i);
                child.put("refs", List.of(Map.of("material_key", "doc1")));
            } else {
                child.put("prompt", "Question " + i + " for part " + part);
            }
            if (part <= 4) {
                child.put("evidence", List.of(Map.of("material_key", "transcript")));
            }
            child.put(
                    "options",
                    List.of(
                            Map.of("id", a.toString(), "position", 1, "body", "Option A"),
                            Map.of("id", b.toString(), "position", 2, "body", "Option B"),
                            Map.of("id", c.toString(), "position", 3, "body", "Option C"),
                            Map.of("id", d.toString(), "position", 4, "body", "Option D")));
            child.put("answer_key", Map.of("correctOptionId", a.toString()));
            child.put("explanation", "Giải thích câu " + i);
            child.put("materials", List.of());
            child.put("topic_ids", List.of());
            child.put("word_sense_ids", List.of());
            children.add(child);
        }
        return children;
    }

    private static Map<String, Object> simpleChild(String prompt) {
        return Map.of(
                "prompt",
                prompt,
                "options",
                List.of("Choice 1", "Choice 2", "Choice 3", "Choice 4"),
                "correct",
                "A",
                "explanation",
                "Giải thích ngắn.");
    }
}
