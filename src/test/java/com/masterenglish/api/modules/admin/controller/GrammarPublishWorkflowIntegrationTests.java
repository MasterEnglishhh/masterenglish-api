package com.masterenglish.api.modules.admin.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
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
class GrammarPublishWorkflowIntegrationTests {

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
    @Autowired private ContentRevisionRepository revisionRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @MockitoBean private MediaStorage mediaStorage;

    private MockMvc mockMvc;
    private User contentAdmin;
    private User reviewerAdmin;
    private User systemAdmin;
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
                                    "grammar.author-" + UUID.randomUUID() + "@example.com",
                                    "Author",
                                    contentRole);
                    reviewerAdmin =
                            saveUser(
                                    "grammar.reviewer-" + UUID.randomUUID() + "@example.com",
                                    "Reviewer",
                                    contentRole,
                                    sysRole);
                    systemAdmin =
                            saveUser(
                                    "grammar.sys-" + UUID.randomUUID() + "@example.com",
                                    "SysAdmin",
                                    sysRole);
                    learner =
                            saveUser(
                                    "grammar.learner-" + UUID.randomUUID() + "@example.com",
                                    "Learner",
                                    learnerRole);

                    activeSource =
                            sourceRepository.save(
                                    new ContentSource(
                                            UUID.randomUUID(),
                                            "Ngữ pháp chuẩn MasterEnglish",
                                            "SELF_AUTHORED",
                                            null,
                                            "MasterEnglish Team",
                                            "CC-BY-4.0",
                                            null,
                                            "Tài liệu biên soạn nội bộ",
                                            null,
                                            "ACTIVE",
                                            contentAdmin.getId()));
                    return null;
                });
    }

    private User saveUser(String email, String firstName, Role... roles) {
        User u =
                new User(
                        email,
                        "$2a$12$D4YF1N6gL/x5U12345678u0w7W.zZ6t1m7U9y9X3mN.rLw5QkOe",
                        firstName,
                        "Grammar");
        for (Role r : roles) {
            u.addRole(r);
        }
        u.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(u);
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private void cleanUp() {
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
    }

    @Test
    void validateEndpointPermissionAndCsrfChecks() throws Exception {
        UUID topicId = createAndPublishTopic("thi-hien-tai-don-perm", "Thì hiện tại đơn");
        UUID qRevId = createDraftGrammarQuestion(topicId, true);

        // Không có CSRF -> 403 ACCESS_DENIED
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", qRevId)
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // LEARNER có CSRF -> 403 ACCESS_DENIED
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", qRevId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // CONTENT_ADMIN có CSRF -> 200 OK
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", qRevId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        // SYSTEM_ADMIN có CSRF -> 200 OK
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", qRevId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(systemAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));
    }

    @Test
    void approvedRevisionCanValidateEditToDraftAndKeepPublishedServingOnFailure() throws Exception {
        UUID topicId = createAndPublishTopic("hien-tai-don-edit", "Thì hiện tại đơn");
        // Tạo câu hỏi thiếu nguồn và thiếu topic_ids, vẫn duyệt lên APPROVED
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();
        UUID opt3 = UUID.randomUUID();
        UUID opt4 = UUID.randomUUID();
        Map<String, Object> qData = new LinkedHashMap<>();
        qData.put("category", "GRAMMAR");
        qData.put("question_type_code", "SINGLE_CHOICE");
        qData.put("practice_mode", "STANDARD");
        qData.put("difficulty", "EASY");
        qData.put("question_kind", "STANDARD");
        qData.put("option_order", "FIXED");
        qData.put("prompt", "She ____ to school every morning.");
        qData.put("explanation", "Ngôi thứ ba số ít ở Hiện tại đơn thêm -es.");
        qData.put("materials", List.of());
        qData.put("topic_ids", List.of());
        qData.put("word_sense_ids", List.of());
        qData.put(
                "options",
                List.of(
                        Map.of("id", opt1.toString(), "position", 1, "body", "go"),
                        Map.of("id", opt2.toString(), "position", 2, "body", "goes"),
                        Map.of("id", opt3.toString(), "position", 3, "body", "going"),
                        Map.of("id", opt4.toString(), "position", 4, "body", "gone")));
        qData.put("answer_key", Map.of("correctOptionId", opt2.toString()));

        Map<String, Object> draftBody = new LinkedHashMap<>();
        draftBody.put("data", qData);
        draftBody.put("sourceIds", List.of());
        draftBody.put("changeSummary", "Tạo nháp thiếu nguồn và chủ điểm");

        MvcResult createdRes =
                mockMvc.perform(
                                post("/api/v1/admin/content/questions")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsString(draftBody)))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode created = mapper.readTree(createdRes.getResponse().getContentAsString());
        UUID itemId = UUID.fromString(created.get("id").asText());
        UUID rev1Id = UUID.fromString(created.get("latestRevisionId").asText());

        // Submit -> Approve -> trạng thái APPROVED nhưng thiếu nguồn & topic_ids
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/submit", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/approve", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // Validate ở trạng thái APPROVED chỉ rõ thiếu sources và topic_ids
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/validate", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(
                        jsonPath("$.errors[*].field")
                                .value(org.hamcrest.Matchers.hasItems("topic_ids", "sources")));

        // Sửa bản APPROVED -> đưa về DRAFT
        ContentRevision rev1 = revisionRepository.findById(rev1Id).orElseThrow();
        JsonNode detailNode =
                mapper.readTree(
                        mockMvc.perform(
                                        get("/api/v1/admin/content/items/{id}", itemId)
                                                .with(user(UserPrincipal.create(contentAdmin))))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());

        Map<String, Object> fixedData =
                mapper.convertValue(
                        detailNode.get("data"),
                        new com.fasterxml.jackson.core.type.TypeReference<
                                Map<String, Object>>() {});
        fixedData.put("topic_ids", List.of(topicId.toString()));

        mockMvc.perform(
                        put("/api/v1/admin/content/revisions/{id}", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "expectedVersion",
                                                        rev1.getVersion(),
                                                        "data",
                                                        fixedData,
                                                        "sourceIds",
                                                        List.of(activeSource.getId()),
                                                        "changeSummary",
                                                        "Bổ sung nguồn và chủ điểm"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));

        // Duyệt lại và xuất bản v1
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/submit", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/approve", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/publish", rev1Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // Tạo v2 bị thiếu topic_ids -> xuất bản v2 thất bại nhưng v1 vẫn phục vụ người học
        MvcResult v2Res =
                mockMvc.perform(
                                post("/api/v1/admin/content/items/{id}/revisions", itemId)
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin))))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID v2Id =
                UUID.fromString(
                        mapper.readTree(v2Res.getResponse().getContentAsString())
                                .get("revisionId")
                                .asText());
        ContentRevision v2 = revisionRepository.findById(v2Id).orElseThrow();
        Map<String, Object> badV2Data = new LinkedHashMap<>(fixedData);
        badV2Data.put("topic_ids", List.of());

        mockMvc.perform(
                        put("/api/v1/admin/content/revisions/{id}", v2Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "expectedVersion",
                                                        v2.getVersion(),
                                                        "data",
                                                        badV2Data,
                                                        "sourceIds",
                                                        List.of(activeSource.getId())))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/submit", v2Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/approve", v2Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/publish", v2Id)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(
                        get("/api/v1/grammar/topics/{topicId}/exercises", topicId)
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuestions").value(1));
    }

    @Test
    void sixPresentSimpleQuestionsWithDefaultTopicAndExplicitTopicOverridePublishAndServeLearners()
            throws Exception {
        UUID presentSimpleTopicId = createAndPublishTopic("thi-hien-tai-don", "Thì hiện tại đơn");
        UUID otherTopicId =
                createAndPublishTopic("thi-hien-tai-tiep-dien", "Thì hiện tại tiếp diễn");

        // 5 câu chưa khai topic_ids (áp dụng defaultTopicId), câu 6 đã khai topic riêng (giữ
        // nguyên)
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            items.add(grammarQuestionItem("ps-q" + i, "Câu hiện tại đơn số " + i, null));
        }
        items.add(
                grammarQuestionItem(
                        "ps-q6", "Câu có chủ điểm riêng số 6", List.of(otherTopicId.toString())));

        byte[] payloadBytes = mapper.writeValueAsBytes(Map.of("schema_version", 1, "items", items));
        MockMultipartFile file =
                new MockMultipartFile(
                        "file", "present-simple-6.json", "application/json", payloadBytes);

        // Thử truyền defaultTopicId chưa tồn tại -> 400
        mockMvc.perform(
                        multipart("/api/v1/admin/import/jobs")
                                .file(file)
                                .param("module", "QUESTION_BANK")
                                .param("requestId", UUID.randomUUID().toString())
                                .param("namespace", "grammar-ps-bad")
                                .param("sourceId", activeSource.getId().toString())
                                .param("defaultTopicId", UUID.randomUUID().toString())
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isBadRequest());

        MvcResult createRes =
                mockMvc.perform(
                                multipart("/api/v1/admin/import/jobs")
                                        .file(file)
                                        .param("module", "QUESTION_BANK")
                                        .param("requestId", UUID.randomUUID().toString())
                                        .param("namespace", "grammar-ps-6")
                                        .param("sourceId", activeSource.getId().toString())
                                        .param("defaultTopicId", presentSimpleTopicId.toString())
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin))))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("READY"))
                        .andExpect(jsonPath("$.totalRows").value(6))
                        .andReturn();
        UUID jobId =
                UUID.fromString(
                        mapper.readTree(createRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Dry-run rows không còn lỗi xuất bản
        mockMvc.perform(
                        get("/api/v1/admin/import/jobs/{id}/rows", jobId)
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].publishIssues").isEmpty())
                .andExpect(
                        jsonPath("$.items[0].preview.topic_ids[0]")
                                .value(presentSimpleTopicId.toString()))
                .andExpect(
                        jsonPath("$.items[5].preview.topic_ids[0]").value(otherTopicId.toString()));

        // Confirm -> Submit -> Approve -> Publish cả đợt
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/confirm", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.successRows").value(6));

        for (String action : List.of("submit", "approve", "publish")) {
            User actor = "submit".equals(action) ? contentAdmin : reviewerAdmin;
            mockMvc.perform(
                            post("/api/v1/admin/import/jobs/{id}/review/{action}", jobId, action)
                                    .with(csrf())
                                    .with(user(UserPrincipal.create(actor))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.processed").value(6));
        }

        // 5 câu phục vụ dưới Thì hiện tại đơn, 1 câu phục vụ dưới chủ điểm riêng
        mockMvc.perform(
                        get("/api/v1/grammar/topics/{topicId}/exercises", presentSimpleTopicId)
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuestions").value(5));
        mockMvc.perform(
                        get("/api/v1/grammar/topics/{topicId}/exercises", otherTopicId)
                                .with(user(UserPrincipal.create(learner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuestions").value(1));
    }

    @Test
    void rowPublishIssuesDetectInvalidOrUnpublishedTopicsAndBatchPublishPrevalidatesAllPages()
            throws Exception {
        UUID publishedTopicId = createAndPublishTopic("thi-qua-khu-don", "Thì quá khứ đơn");
        UUID unpublishedTopicId = createDraftTopic("chu-diem-chua-xuat-ban", "Chưa xuất bản");

        List<Map<String, Object>> items = new ArrayList<>();
        // 54 câu hợp lệ để vượt qua phân trang 50/trang
        for (int i = 1; i <= 54; i++) {
            Map<String, Object> item =
                    grammarQuestionItem(
                            "batch-ok-" + i,
                            "Câu hợp lệ " + i,
                            List.of(publishedTopicId.toString()));
            item.put("source_id", activeSource.getId().toString());
            items.add(item);
        }
        // Dòng 55 (trang 2) trỏ tới chủ điểm chưa xuất bản
        Map<String, Object> row55 =
                grammarQuestionItem(
                        "batch-unpublished-topic",
                        "Câu trỏ chủ điểm chưa xuất bản",
                        List.of(unpublishedTopicId.toString()));
        row55.put("source_id", activeSource.getId().toString());
        items.add(row55);

        MockMultipartFile file =
                new MockMultipartFile(
                        "file",
                        "grammar-multipage.json",
                        "application/json",
                        mapper.writeValueAsBytes(Map.of("schema_version", 1, "items", items)));

        MvcResult createRes =
                mockMvc.perform(
                                multipart("/api/v1/admin/import/jobs")
                                        .file(file)
                                        .param("module", "QUESTION_BANK")
                                        .param("requestId", UUID.randomUUID().toString())
                                        .param("namespace", "grammar-multipage")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin))))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID jobId =
                UUID.fromString(
                        mapper.readTree(createRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Trang 2 báo đúng publishIssues cho dòng 55 thiếu chủ điểm đã xuất bản
        mockMvc.perform(
                        get("/api/v1/admin/import/jobs/{id}/rows?page=1&size=50", jobId)
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[4].publishIssues[0].field").value("topic_ids"));

        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/confirm", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/submit", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/approve", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());

        // Publish cả đợt phải chặn khi dòng trang 2 lỗi, giữ nguyên toàn bộ trang 1 ở APPROVED
        mockMvc.perform(
                        post("/api/v1/admin/import/jobs/{id}/review/publish", jobId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.processed").value(0))
                .andExpect(jsonPath("$.issues[0].code").value("Dòng 55 · batch-unpublished-topic"));

        mockMvc.perform(
                        get("/api/v1/admin/import/jobs/{id}/rows?page=0&size=50", jobId)
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].reviewItems[0].status").value("APPROVED"));
    }

    private UUID createDraftTopic(String slug, String name) throws Exception {
        Map<String, Object> topicData =
                Map.of(
                        "slug",
                        slug,
                        "name",
                        name,
                        "description",
                        "Mô tả chủ điểm " + name,
                        "difficulty",
                        "BASIC",
                        "sort_order",
                        1);
        Map<String, Object> body =
                Map.of(
                        "data",
                        topicData,
                        "sourceIds",
                        List.of(activeSource.getId()),
                        "changeSummary",
                        "Tạo chủ điểm thử");
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/admin/content/grammar/topics")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsString(body)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                mapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private UUID createAndPublishTopic(String slug, String name) throws Exception {
        UUID itemId = createDraftTopic(slug, name);
        UUID revId =
                UUID.fromString(
                        mapper.readTree(
                                        mockMvc.perform(
                                                        get(
                                                                        "/api/v1/admin/content/items/{id}",
                                                                        itemId)
                                                                .with(
                                                                        user(
                                                                                UserPrincipal
                                                                                        .create(
                                                                                                contentAdmin))))
                                                .andExpect(status().isOk())
                                                .andReturn()
                                                .getResponse()
                                                .getContentAsString())
                                .get("revisionId")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/submit", revId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(contentAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/approve", revId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/admin/content/revisions/{id}/publish", revId)
                                .with(csrf())
                                .with(user(UserPrincipal.create(reviewerAdmin))))
                .andExpect(status().isOk());
        return itemId;
    }

    private UUID createDraftGrammarQuestion(UUID topicId, boolean withSource) throws Exception {
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();
        UUID opt3 = UUID.randomUUID();
        UUID opt4 = UUID.randomUUID();
        Map<String, Object> qData = new LinkedHashMap<>();
        qData.put("category", "GRAMMAR");
        qData.put("question_type_code", "SINGLE_CHOICE");
        qData.put("practice_mode", "STANDARD");
        qData.put("difficulty", "EASY");
        qData.put("question_kind", "STANDARD");
        qData.put("option_order", "FIXED");
        qData.put("prompt", "Water ____ at 100 degrees Celsius.");
        qData.put("explanation", "Sự thật hiển nhiên dùng thì Hiện tại đơn.");
        qData.put("materials", List.of());
        qData.put("topic_ids", topicId != null ? List.of(topicId.toString()) : List.of());
        qData.put("word_sense_ids", List.of());
        qData.put(
                "options",
                List.of(
                        Map.of("id", opt1.toString(), "position", 1, "body", "boil"),
                        Map.of("id", opt2.toString(), "position", 2, "body", "boils"),
                        Map.of("id", opt3.toString(), "position", 3, "body", "boiled"),
                        Map.of("id", opt4.toString(), "position", 4, "body", "boiling")));
        qData.put("answer_key", Map.of("correctOptionId", opt2.toString()));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("data", qData);
        body.put("sourceIds", withSource ? List.of(activeSource.getId()) : List.of());
        body.put("changeSummary", "Tạo câu hỏi ngữ pháp thử");
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/admin/content/questions")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(contentAdmin)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsString(body)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                mapper.readTree(res.getResponse().getContentAsString())
                        .get("latestRevisionId")
                        .asText());
    }

    private static Map<String, Object> grammarQuestionItem(
            String key, String prompt, List<String> topicIds) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("external_key", key);
        item.put("category", "GRAMMAR");
        item.put("difficulty", "EASY");
        item.put("prompt", prompt);
        item.put("options", List.of("go", "goes", "going", "gone"));
        item.put("correct", "B");
        item.put("explanation", "Giải thích thì Hiện tại đơn.");
        if (topicIds != null) {
            item.put("topic_ids", topicIds);
        }
        return item;
    }
}
