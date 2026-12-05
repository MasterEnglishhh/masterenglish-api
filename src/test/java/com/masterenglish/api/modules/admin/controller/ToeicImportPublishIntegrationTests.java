package com.masterenglish.api.modules.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Một đề nhỏ đủ 7 Part TOEIC: import, duyệt, xuất bản rồi bắt đầu làm bài. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ToeicImportPublishIntegrationTests {

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private ContentSourceRepository sourceRepository;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private MediaStorage mediaStorage;

    private MockMvc mockMvc;
    private User author;
    private UserPrincipal authorPrincipal;
    private UserPrincipal reviewerPrincipal;
    private UserPrincipal learnerPrincipal;
    private UUID sourceId;

    @BeforeEach
    void setUp() {
        ImportStorageFixture.stub(mediaStorage);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        author = createUser("author", RoleCode.CONTENT_ADMIN);
        authorPrincipal = UserPrincipal.create(author);
        reviewerPrincipal = UserPrincipal.create(createUser("reviewer", RoleCode.CONTENT_ADMIN));
        learnerPrincipal = UserPrincipal.create(createUser("learner", RoleCode.LEARNER));
        sourceId =
                sourceRepository
                        .saveAndFlush(
                                new ContentSource(
                                        UUID.randomUUID(),
                                        "Đề tự soạn " + UUID.randomUUID(),
                                        "EXTERNAL",
                                        "https://example.com/mini",
                                        "MasterEnglish",
                                        "CC-BY-4.0",
                                        null,
                                        "MasterEnglish",
                                        null,
                                        "ACTIVE",
                                        author.getId()))
                        .getId();
    }

    @Test
    void importedMiniToeicTestPublishesAllSevenParts() throws Exception {
        String namespace = "mini-" + UUID.randomUUID().toString().substring(0, 8);
        importAndConfirm(namespace, miniTest());

        List<Map<String, Object>> created =
                jdbc.queryForList(
                        "SELECT i.id, i.content_type, i.external_key, r.id AS revision_id"
                                + " FROM content_items i JOIN content_revisions r"
                                + " ON r.content_item_id = i.id WHERE i.import_namespace = ?",
                        namespace);
        assertThat(created).hasSize(3 + 4 + 12);

        // Nhóm phải xuất bản trước vì câu con trỏ về nhóm
        for (String type : List.of("QUESTION_GROUP", "QUESTION")) {
            for (Map<String, Object> item : created) {
                if (type.equals(item.get("content_type"))) {
                    publish((UUID) item.get("revision_id"));
                }
            }
        }

        UUID setRevisionId = createPracticeSet(setItems(namespace));
        publish(setRevisionId);
        UUID setId = itemOf(setRevisionId);
        MvcResult attempt =
                perform(
                        post("/api/v1/attempts")
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"source\":{\"type\":\"PRACTICE_SET\",\"practiceSetId\":\""
                                                + setId
                                                + "\"}}"),
                        learnerPrincipal,
                        201);
        assertThat(
                        mapper.readTree(attempt.getResponse().getContentAsString())
                                .path("totalCount")
                                .asInt())
                .isEqualTo(15);
    }

    private User createUser(String prefix, RoleCode role) {
        User created =
                new User(
                        prefix + "-" + UUID.randomUUID() + "@example.com",
                        "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe",
                        "Test",
                        prefix);
        created.addRole(roleRepository.findByCode(role).orElseThrow());
        created.markEmailVerified(Instant.now());
        return userRepository.saveAndFlush(created);
    }

    private MvcResult perform(
            AbstractMockHttpServletRequestBuilder<?> request,
            UserPrincipal principal,
            int expectedStatus)
            throws Exception {
        MvcResult result = mockMvc.perform(request.with(user(principal)).with(csrf())).andReturn();
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(expectedStatus);
        return result;
    }

    private void publish(UUID revisionId) throws Exception {
        String base = "/api/v1/admin/content/revisions/" + revisionId;
        perform(post(base + "/submit"), authorPrincipal, 200);
        perform(post(base + "/approve"), reviewerPrincipal, 200);
        perform(post(base + "/publish"), reviewerPrincipal, 200);
    }

    @Test
    void authorCannotApproveOwnRevisionButReviewerPublishesWholeSet() throws Exception {
        String namespace = "bundle-" + UUID.randomUUID().toString().substring(0, 8);
        importAndConfirm(namespace, miniTest());
        UUID setRevisionId = createPracticeSet(setItems(namespace));
        UUID setId = itemOf(setRevisionId);
        String bundle = "/api/v1/admin/content/practice-sets/" + setId + "/bundle";

        var submitted = body(perform(post(bundle + "/submit"), authorPrincipal, 200));
        assertThat(submitted.path("processed").asInt()).isEqualTo(20);

        perform(
                post("/api/v1/admin/content/revisions/" + setRevisionId + "/approve"),
                authorPrincipal,
                403);
        var own = body(perform(post(bundle + "/publish"), authorPrincipal, 200));
        assertThat(own.path("success").asBoolean()).isFalse();
        assertThat(own.path("issues")).hasSize(20);

        var published = body(perform(post(bundle + "/publish"), reviewerPrincipal, 200));
        assertThat(published.path("success").asBoolean()).as(published.toString()).isTrue();
        assertThat(published.path("processed").asInt()).isEqualTo(20);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM set_items WHERE set_id = ?",
                                Integer.class,
                                setId))
                .isEqualTo(7);
    }

    @Test
    void bundlePublishReportsTheBrokenItemAndPublishesNothing() throws Exception {
        String namespace = "broken-" + UUID.randomUUID().toString().substring(0, 8);
        List<Map<String, Object>> items = new ArrayList<>(miniTest());
        // Part 4 thiếu audio
        items.get(3).put("materials", List.of(transcript(1, "N", "W-Br")));
        importAndConfirm(namespace, items);
        UUID setId = itemOf(createPracticeSet(setItems(namespace)));
        String bundle = "/api/v1/admin/content/practice-sets/" + setId + "/bundle";
        perform(post(bundle + "/submit"), authorPrincipal, 200);

        var result = body(perform(post(bundle + "/publish"), reviewerPrincipal, 200));

        assertThat(result.path("success").asBoolean()).isFalse();
        assertThat(result.path("issues").path(0).path("code").asText()).isEqualTo("g4");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM content_items WHERE import_namespace = ?"
                                        + " AND published_revision_id IS NOT NULL",
                                Integer.class,
                                namespace))
                .isZero();
    }

    @Test
    void simplifiedJsonResolvesFilenamesCreatesTheSetAndPublishes() throws Exception {
        String namespace = "short-" + UUID.randomUUID().toString().substring(0, 8);
        String photo = namespace + "-p1.jpg";
        String audio = namespace + "-p1.mp3";
        String talk = namespace + "-g3.mp3";
        asset("IMAGE", photo);
        asset("AUDIO", audio);
        asset("AUDIO", talk);

        List<String> choices = List.of("One", "Two", "Three", "Four");
        Map<String, Object> p1 =
                Map.of(
                        "external_key",
                        "p1",
                        "part",
                        1,
                        "audio",
                        audio,
                        "image",
                        photo,
                        "image_alt",
                        "A desk",
                        "speaker",
                        "W-Am",
                        "options",
                        choices,
                        "correct",
                        "B",
                        "explanation",
                        "Two is right.");
        Map<String, Object> child =
                Map.of(
                        "prompt",
                        "Why?",
                        "options",
                        choices,
                        "correct",
                        "A",
                        "explanation",
                        "Vì A.");
        Map<String, Object> g3 =
                Map.of(
                        "external_key",
                        "g3",
                        "part",
                        3,
                        "audio",
                        talk,
                        "transcript",
                        List.of(
                                Map.of("speaker", "W-Am", "text", "Hello."),
                                Map.of("speaker", "M-Cn", "text", "Hi.")),
                        "children",
                        List.of(child, child, child));
        Map<String, Object> blank =
                Map.of("options", choices, "correct", "C", "explanation", "Vì C.");
        Map<String, Object> g6 =
                Map.of(
                        "external_key",
                        "g6",
                        "part",
                        6,
                        "documents",
                        List.of(
                                Map.of(
                                        "kind",
                                        "NOTICE",
                                        "text",
                                        "A {{blank:b1}} B {{blank:b2}}\n\nC {{blank:b3}} D"
                                                + " {{blank:b4}}")),
                        "children",
                        List.of(blank, blank, blank, blank));

        importFile(
                namespace,
                "short.json",
                mapper.writeValueAsBytes(
                        Map.of(
                                "schema_version", 1,
                                "source_id", sourceId.toString(),
                                "set", Map.of("title", "Short set", "time_limit_minutes", 10),
                                "items", List.of(p1, g3, g6))));

        publishBundle(importedSet(namespace), 1 + 2 + 7 + 1);

        var found =
                body(
                        perform(
                                get("/api/v1/admin/media/assets")
                                        .param("mediaType", "AUDIO")
                                        .param("search", namespace.toUpperCase()),
                                reviewerPrincipal,
                                200));
        assertThat(found.path("totalItems").asInt()).isEqualTo(2);
    }

    @Test
    void excelWorkbookImportsQuestionsAndSet() throws Exception {
        String namespace = "xlsx-" + UUID.randomUUID().toString().substring(0, 8);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var workbook = new org.dhatim.fastexcel.Workbook(bytes, "test", "1.0")) {
            sheet(
                    workbook.newWorksheet("SetInfo"),
                    List.of(
                            List.of("title", "Excel set"),
                            List.of("source_id", sourceId.toString())));
            sheet(
                    workbook.newWorksheet("Questions"),
                    List.of(
                            List.of(
                                    "external_key",
                                    "part",
                                    "prompt",
                                    "A",
                                    "B",
                                    "C",
                                    "D",
                                    "correct",
                                    "explanation"),
                            List.of(
                                    "x1",
                                    "5",
                                    "She ------- early.",
                                    "a",
                                    "b",
                                    "c",
                                    "d",
                                    "D",
                                    "Chọn d.")));
        }

        importFile(namespace, "test.xlsx", bytes.toByteArray());

        publishBundle(importedSet(namespace), 2);
    }

    @Test
    void adminLookupsNeedNoLearnerRoleAndWordsTakeExtraSenses() throws Exception {
        String lemma = "lookup" + UUID.randomUUID().toString().substring(0, 6);
        Map<String, Object> extra =
                Map.of(
                        "partOfSpeech", "VERB",
                        "cefrLevel", "B2",
                        "meaningVi", "nghĩa hai",
                        "examplesEn", List.of("Example."));
        Map<String, Object> request =
                Map.of(
                        "lemma",
                        lemma,
                        "partOfSpeech",
                        "NOUN",
                        "cefrLevel",
                        "B1",
                        "meaningVi",
                        "nghĩa một",
                        "sourceId",
                        sourceId,
                        "extraSenses",
                        List.of(extra));
        var word =
                body(
                        perform(
                                post("/api/v1/admin/content/words")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsString(request)),
                                authorPrincipal,
                                201));
        UUID wordId = UUID.fromString(word.path("id").asText());
        var senses =
                body(perform(get("/api/v1/admin/content/items/" + wordId), authorPrincipal, 200))
                        .path("data")
                        .path("senses");
        assertThat(senses).hasSize(2);
        assertThat(senses.get(1).path("sense_no").asInt()).isEqualTo(2);
        assertThat(senses.get(1).path("examples")).hasSize(1);

        String lookup = "/api/v1/admin/content/lookup";
        assertThat(body(perform(get(lookup + "/topics"), authorPrincipal, 200)).isArray()).isTrue();
        assertThat(
                        body(perform(
                                        get(lookup + "/senses").param("q", lemma),
                                        authorPrincipal,
                                        200))
                                .isArray())
                .isTrue();
        perform(get(lookup + "/senses").param("q", " "), authorPrincipal, 400);
        perform(get(lookup + "/topics"), learnerPrincipal, 403);

        var refs =
                body(
                        perform(
                                post(lookup + "/refs")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                mapper.writeValueAsString(
                                                        Map.of(
                                                                "ids",
                                                                List.of(
                                                                        wordId,
                                                                        UUID.randomUUID())))),
                                authorPrincipal,
                                200));
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).path("title").asText()).isEqualTo(lemma);
        assertThat(refs.get(0).path("kind").asText()).isEqualTo("ITEM");

        perform(
                get("/api/v1/admin/media/assets/" + UUID.randomUUID() + "/content"),
                authorPrincipal,
                404);
    }

    private static void sheet(org.dhatim.fastexcel.Worksheet sheet, List<List<String>> rows) {
        for (int row = 0; row < rows.size(); row++) {
            for (int column = 0; column < rows.get(row).size(); column++) {
                sheet.value(row, column, rows.get(row).get(column));
            }
        }
    }

    private void asset(String type, String filename) {
        UUID id = UUID.fromString((String) media("x", type, 1, Map.of()).get("media_asset_id"));
        jdbc.update("UPDATE media_assets SET original_filename = ? WHERE id = ?", filename, id);
    }

    private UUID importedSet(String namespace) {
        return jdbc.queryForObject(
                "SELECT id FROM content_items WHERE import_namespace = ?"
                        + " AND content_type = 'PRACTICE_SET'",
                UUID.class,
                namespace);
    }

    private void publishBundle(UUID setId, int expectedItems) throws Exception {
        String bundle = "/api/v1/admin/content/practice-sets/" + setId + "/bundle";
        perform(post(bundle + "/submit"), authorPrincipal, 200);
        var published = body(perform(post(bundle + "/publish"), reviewerPrincipal, 200));
        assertThat(published.path("success").asBoolean()).as(published.toString()).isTrue();
        assertThat(published.path("processed").asInt()).isEqualTo(expectedItems);
    }

    private com.fasterxml.jackson.databind.JsonNode body(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private UUID itemOf(UUID revisionId) {
        return jdbc.queryForObject(
                "SELECT content_item_id FROM content_revisions WHERE id = ?",
                UUID.class,
                revisionId);
    }

    private List<Map<String, Object>> setItems(String namespace) {
        List<Map<String, Object>> setItems = new ArrayList<>();
        for (String key : List.of("p1", "p2", "g3", "g4", "p5", "g6", "g7")) {
            UUID id =
                    jdbc.queryForObject(
                            "SELECT id FROM content_items WHERE import_namespace = ?"
                                    + " AND external_key = ?",
                            UUID.class,
                            namespace,
                            key);
            setItems.add(
                    Map.of(
                            "position",
                            setItems.size() + 1,
                            key.startsWith("g") ? "group_id" : "question_id",
                            id.toString()));
        }
        return setItems;
    }

    private void importAndConfirm(String namespace, List<Map<String, Object>> items)
            throws Exception {
        importFile(
                namespace,
                "mini.json",
                mapper.writeValueAsBytes(Map.of("schema_version", 1, "items", items)));
    }

    private void importFile(String namespace, String filename, byte[] content) throws Exception {
        MvcResult created =
                perform(
                        multipart("/api/v1/admin/import/jobs")
                                .file(
                                        new MockMultipartFile(
                                                "file",
                                                filename,
                                                "application/octet-stream",
                                                content))
                                .param("module", "QUESTION_BANK")
                                .param("requestId", UUID.randomUUID().toString())
                                .param("namespace", namespace),
                        authorPrincipal,
                        201);
        var job = mapper.readTree(created.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(job.path("invalidRows").asInt()).as(job.toString()).isZero();
        MvcResult confirmed =
                perform(
                        post("/api/v1/admin/import/jobs/" + job.path("id").asText() + "/confirm"),
                        authorPrincipal,
                        200);
        assertThat(confirmed.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("COMPLETED");
    }

    private UUID createPracticeSet(List<Map<String, Object>> items) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "TOEIC");
        data.put("title", "Mini TOEIC 7 Part");
        data.put("difficulty", "MEDIUM");
        data.put("selection_mode", "FIXED");
        data.put("selection_config", Map.of());
        data.put("time_limit_seconds", 900);
        data.put("items", items);
        MvcResult result =
                perform(
                        post("/api/v1/admin/content/practice-sets")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        mapper.writeValueAsString(
                                                Map.of(
                                                        "data",
                                                        data,
                                                        "sourceIds",
                                                        List.of(sourceId),
                                                        "changeSummary",
                                                        "Mini set"))),
                        authorPrincipal,
                        201);
        return UUID.fromString(
                mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .path("latestRevisionId")
                        .asText());
    }

    // ---------- nội dung đề mẫu ----------

    private List<Map<String, Object>> miniTest() {
        Map<String, Object> p1 = question("p1", 1, null, 4, "W-Am");
        p1.put(
                "materials",
                List.of(
                        media("photo", "IMAGE", 1, Map.of("alt_text", "Bàn làm việc")),
                        media("audio", "AUDIO", 2, Map.of("duration_seconds", 18))));
        Map<String, Object> p2 = question("p2", 2, null, 3, "M-Cn");
        p2.put("prompt_transcript", Map.of("speaker", "W-Br", "text", "When is the meeting?"));
        p2.put("materials", List.of(media("audio", "AUDIO", 1, Map.of("duration_seconds", 10))));
        Map<String, Object> p5 =
                question("p5", 5, "All visitors must sign in ------- entering.", 4, null);

        Map<String, Object> g3 =
                group(
                        "g3",
                        3,
                        "CONVERSATION",
                        List.of(
                                media("audio", "AUDIO", 1, Map.of("duration_seconds", 30)),
                                material(
                                        "graphic",
                                        "TABLE",
                                        "BEFORE_SUBMIT",
                                        2,
                                        Map.of(
                                                "headers", List.of("Room", "Seats"),
                                                "rows", List.of(List.of("Cedar", "6")))),
                                transcript(3, "W-Am", "M-Cn")),
                        children(3, 3));
        @SuppressWarnings("unchecked")
        Map<String, Object> graphic = ((List<Map<String, Object>>) g3.get("children")).getFirst();
        graphic.put("question_kind", "GRAPHIC");
        graphic.put("refs", List.of(Map.of("material_key", "graphic")));

        Map<String, Object> g4 =
                group(
                        "g4",
                        4,
                        "TALK",
                        List.of(
                                media("audio", "AUDIO", 1, Map.of("duration_seconds", 30)),
                                transcript(2, "N", "W-Br")),
                        children(4, 3));

        List<Map<String, Object>> inlines = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            inlines.add(Map.of("type", "text", "text", "Sentence " + i + " "));
            inlines.add(Map.of("type", "blank", "blank_key", "b" + i));
        }
        List<Map<String, Object>> blanks = children(6, 4);
        for (int i = 0; i < 4; i++) {
            blanks.get(i).remove("prompt");
            blanks.get(i).put("blank_key", "b" + (i + 1));
            blanks.get(i).put("refs", List.of(Map.of("material_key", "doc1")));
        }
        blanks.get(2).put("question_kind", "SENTENCE_INSERTION");
        Map<String, Object> g6 =
                group("g6", 6, "TEXT_COMPLETION", List.of(document(inlines)), blanks);

        Map<String, Object> g7 =
                group(
                        "g7",
                        7,
                        "PASSAGE",
                        List.of(
                                document(
                                        List.of(
                                                Map.of(
                                                        "type", "text",
                                                        "text", "The kitchen is closed.")))),
                        children(7, 2));
        return List.of(p1, p2, g3, g4, p5, g6, g7);
    }

    private Map<String, Object> question(
            String key, int part, String prompt, int optionCount, String speaker) {
        List<Map<String, Object>> options = new ArrayList<>();
        for (int i = 1; i <= optionCount; i++) {
            Map<String, Object> option = new LinkedHashMap<>();
            option.put("id", UUID.randomUUID().toString());
            option.put("position", i);
            option.put("body", "Choice " + i);
            if (speaker != null) {
                option.put("speaker", speaker);
            }
            options.add(option);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (key != null) {
            data.put("external_key", key);
            data.put("source_id", sourceId.toString());
        }
        data.put("category", "TOEIC");
        data.put("part_number", part);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("question_kind", "STANDARD");
        data.put("option_order", "FIXED");
        if (prompt != null) {
            data.put("prompt", prompt);
        }
        data.put("options", options);
        data.put("answer_key", Map.of("correctOptionId", options.getFirst().get("id")));
        data.put("explanation", "Giải thích");
        data.put("materials", List.of());
        data.put("topic_ids", List.of());
        data.put("word_sense_ids", List.of());
        return data;
    }

    private List<Map<String, Object>> children(int part, int count) {
        List<Map<String, Object>> children = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> child = question(null, part, "Question " + i + "?", 4, null);
            if (part <= 4) {
                child.put("evidence", List.of(Map.of("material_key", "transcript")));
            }
            children.add(child);
        }
        return children;
    }

    private Map<String, Object> group(
            String key,
            int part,
            String type,
            List<Map<String, Object>> materials,
            List<Map<String, Object>> children) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("external_key", key);
        data.put("source_id", sourceId.toString());
        data.put("category", "TOEIC");
        data.put("part_number", part);
        data.put("group_type", type);
        data.put("title", "Group " + key);
        data.put("materials", materials);
        data.put("children", children);
        return data;
    }

    private static Map<String, Object> material(
            String key, String type, String visibility, int position, Map<String, Object> body) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("material_key", key);
        data.put("material_type", type);
        data.put("visibility", visibility);
        data.put("position", position);
        data.put("body", body);
        return data;
    }

    private Map<String, Object> media(
            String key, String type, int position, Map<String, Object> body) {
        UUID id = UUID.randomUUID();
        String hex = id.toString().replace("-", "");
        boolean image = "IMAGE".equals(type);
        jdbc.update(
                "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key,"
                        + " original_filename, mime_type, file_size_bytes, duration_ms, width,"
                        + " height, checksum_sha256, uploaded_by, status) VALUES (?, ?,"
                        + " 'CONTENT', 'bench-test', ?, ?, ?, 4096, ?, ?, ?, ?, ?, 'READY')",
                id,
                type,
                "content/mini/" + id,
                id + (image ? ".jpg" : ".mp3"),
                image ? "image/jpeg" : "audio/mpeg",
                image ? null : 5000,
                image ? 800 : null,
                image ? 600 : null,
                hex + hex,
                author.getId());
        Map<String, Object> data = material(key, type, "BEFORE_SUBMIT", position, body);
        data.put("media_asset_id", id.toString());
        return data;
    }

    private static Map<String, Object> transcript(int position, String... speakers) {
        List<Map<String, Object>> segments = new ArrayList<>();
        for (String speaker : speakers) {
            segments.add(Map.of("type", "speech", "speaker", speaker, "text", "Hello there."));
        }
        return material(
                "transcript", "TRANSCRIPT", "AFTER_SUBMIT", position, Map.of("segments", segments));
    }

    private static Map<String, Object> document(List<Map<String, Object>> inlines) {
        return material(
                "doc1",
                "RICH_TEXT",
                "BEFORE_SUBMIT",
                1,
                Map.of(
                        "document_kind",
                        "NOTICE",
                        "blocks",
                        List.of(Map.of("type", "paragraph", "inlines", inlines))));
    }
}
