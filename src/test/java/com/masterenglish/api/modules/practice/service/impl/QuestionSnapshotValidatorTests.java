package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.WordSenseCardDto;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.ContentEvents.SnapshotValidationRequested;
import com.masterenglish.api.common.events.EventReply;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionGroupRepository;
import com.masterenglish.api.modules.practice.repository.QuestionOptionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuestionSnapshotValidatorTests {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID topic = UUID.randomUUID();
    private final UUID itemId = UUID.randomUUID();
    private final UUID correctId = UUID.randomUUID();
    private final UUID wrongId = UUID.randomUUID();
    private GrammarEvents grammar;
    private VocabularyEvents vocabulary;
    private ContentEvents contentEvents;
    private QuestionOptionRepository questionOptions;
    private QuestionRepository questions;
    private QuestionGroupRepository questionGroups;
    private GroupMaterialRepository groupMaterials;
    private QuestionSnapshotValidator validator;

    @BeforeEach
    void setUp() {
        grammar = mock(GrammarEvents.class);
        when(grammar.isVisibleTopic(any())).thenReturn(false);
        when(grammar.isVisibleTopic(topic)).thenReturn(true);
        vocabulary = mock(VocabularyEvents.class);
        when(vocabulary.getCardBySenseId(any())).thenReturn(Optional.empty());
        contentEvents = mock(ContentEvents.class);
        when(contentEvents.describeMedia(any())).thenReturn(Map.of());
        questionOptions = mock(QuestionOptionRepository.class);
        questions = mock(QuestionRepository.class);
        when(questions.isEnabledQuestionType("SINGLE_CHOICE")).thenReturn(true);
        questionGroups = mock(QuestionGroupRepository.class);
        groupMaterials = mock(GroupMaterialRepository.class);
        validator =
                new QuestionSnapshotValidator(
                        grammar,
                        vocabulary,
                        contentEvents,
                        questionOptions,
                        questions,
                        questionGroups,
                        groupMaterials,
                        new SourceIntegrityValidator(mapper));
    }

    @Test
    void acceptsSchemaConformantQuestionAndCompletesTheReply() {
        EventReply<Void> reply = new EventReply<>();
        validator.on(event("QUESTION", valid(), reply));

        assertThat(reply.get("SnapshotValidationRequested")).isNull();
    }

    @Test
    void requiresTypeModeAndDifficultyAtPublication() {
        Map<String, Object> noType = valid();
        noType.remove("question_type_code");
        assertRejected(noType, "question_type_code là bắt buộc khi publish.");

        Map<String, Object> noMode = valid();
        noMode.remove("practice_mode");
        assertRejected(noMode, "practice_mode là bắt buộc khi publish.");

        Map<String, Object> noDifficulty = valid();
        noDifficulty.remove("difficulty");
        assertRejected(noDifficulty, "difficulty là bắt buộc khi publish.");
    }

    @Test
    void nonTextDifficultyIsRejectedWithoutThrowingAnUnexpectedError() {
        Map<String, Object> data = valid();
        data.put("difficulty", 3);
        assertRejected(data, "difficulty là bắt buộc khi publish.");
    }

    @Test
    void leavesOtherContentTypesUnanswered() {
        EventReply<Void> reply = new EventReply<>();
        validator.on(event("GRAMMAR_TOPIC", valid(), reply));

        assertThatThrownBy(() -> reply.get("SnapshotValidationRequested"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsUnknownSnapshotFieldsIncludingTheLegacyQuestionType() {
        Map<String, Object> data = valid();
        data.put("question_type", "SINGLE_CHOICE");
        assertRejected(data, "Unsupported snapshot field: question_type");
    }

    @Test
    void rejectsTheLegacyIsCorrectFlagOnOptions() {
        Map<String, Object> data = valid();
        data.put(
                "options",
                List.of(
                        Map.of(
                                "id",
                                correctId.toString(),
                                "position",
                                1,
                                "body",
                                "goes",
                                "is_correct",
                                true),
                        option(wrongId, 2, "go")));
        assertRejected(data, "Unsupported option field: is_correct");
    }

    @Test
    void answerKeyMustPointAtAnOptionOfThisQuestion() {
        Map<String, Object> data = valid();
        data.put("answer_key", Map.of("correctOptionId", UUID.randomUUID().toString()));
        assertRejected(data, "answer_key.correctOptionId phải là một lựa chọn của câu hỏi.");
    }

    @Test
    void answerKeyRejectsExtraFields() {
        Map<String, Object> data = valid();
        data.put("answer_key", Map.of("correctOptionId", correctId.toString(), "note", "extra"));
        assertRejected(data, "Unsupported answer_key field: note");
    }

    @Test
    void rejectsDuplicateOptionIds() {
        Map<String, Object> data = valid();
        data.put("options", List.of(option(correctId, 1, "goes"), option(correctId, 2, "go")));
        assertRejected(data, "options.id không được trùng nhau.");
    }

    @Test
    void rejectsOptionIdThatBelongsToAnotherQuestion() {
        when(questionOptions.existsByIdAndQuestionIdNot(correctId, itemId)).thenReturn(true);
        assertRejected(valid(), "options.id đã thuộc câu hỏi khác.");
    }

    @Test
    void rejectsDuplicatePositionsAndPositionsOutsideOneToSix() {
        Map<String, Object> duplicate = valid();
        duplicate.put("options", List.of(option(correctId, 1, "goes"), option(wrongId, 1, "go")));
        assertRejected(duplicate, "position phải là số nguyên duy nhất từ 1 đến 6.");

        Map<String, Object> outside = valid();
        outside.put("options", List.of(option(correctId, 1, "goes"), option(wrongId, 7, "go")));
        assertRejected(outside, "position phải là số nguyên duy nhất từ 1 đến 6.");
    }

    @Test
    void rejectsOptionCountOutsideTwoToSix() {
        Map<String, Object> data = valid();
        data.put("options", List.of(option(correctId, 1, "goes")));
        assertRejected(data, "options phải là mảng từ 2 đến 6 phần tử.");
    }

    @Test
    void rejectsNonEmptyFieldsThatGrammarPracticeDoesNotStore() {
        Map<String, Object> group = valid();
        group.put("group", "some-group");
        assertRejected(group, "group phải là null khi câu hỏi đứng độc lập.");

        Map<String, Object> part = valid();
        part.put("part_number", 1);
        assertRejected(part, "part_number phải là null với GRAMMAR.");

        Map<String, Object> materials = valid();
        materials.put("materials", List.of(Map.of("id", UUID.randomUUID().toString())));
        assertRejected(materials, "materials phải là mảng rỗng cho GRAMMAR.");

        Map<String, Object> senses = valid();
        senses.put("word_sense_ids", List.of(UUID.randomUUID().toString()));
        assertRejected(senses, "word_sense_ids phải là mảng rỗng với GRAMMAR.");
    }

    @Test
    void rejectsUnknownDifficulty() {
        Map<String, Object> data = valid();
        data.put("difficulty", "BASIC");
        assertRejected(data, "difficulty chỉ nhận EASY, MEDIUM hoặc HARD.");
    }

    @Test
    void rejectsHtmlInPrompt() {
        Map<String, Object> data = valid();
        data.put("prompt", "She <b>goes</b> to school.");
        assertRejected(data, "prompt không được chứa thẻ HTML.");
    }

    @Test
    void rejectsTopicThatIsNotVisible() {
        Map<String, Object> data = valid();
        data.put("topic_ids", List.of(UUID.randomUUID().toString()));
        assertRejected(data, "topic_ids phải tham chiếu chủ điểm đã xuất bản.");
    }

    @Test
    void rejectsWrongCategory() {
        Map<String, Object> data = valid();
        data.put("category", "INVALID");
        assertRejected(data, "category phải là GRAMMAR, VOCABULARY hoặc TOEIC.");
    }

    @Test
    void acceptsValidToeicPart5Question() {
        Map<String, Object> data = validToeicPart5();
        EventReply<Void> reply = new EventReply<>();
        validator.on(event("QUESTION", data, reply));

        assertThat(reply.get("SnapshotValidationRequested")).isNull();
    }

    @Test
    void acceptsValidToeicPart1QuestionWithMedia() {
        UUID imgId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        when(contentEvents.describeMedia(any()))
                .thenReturn(
                        Map.of(
                                imgId,
                                new MediaDescriptor(
                                        imgId, "IMAGE", "image/jpeg", 32_000, null, "READY"),
                                audioId,
                                new MediaDescriptor(
                                        audioId, "AUDIO", "audio/mpeg", 120_000, 18_000, "READY")));

        UUID optA = UUID.randomUUID();
        UUID optB = UUID.randomUUID();
        UUID optC = UUID.randomUUID();
        UUID optD = UUID.randomUUID();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "TOEIC");
        data.put("part_number", 1);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("question_kind", "STANDARD");
        data.put("option_order", "FIXED");
        data.put("prompt", null);
        data.put(
                "options",
                List.of(
                        Map.of(
                                "id",
                                optA.toString(),
                                "position",
                                1,
                                "body",
                                "Option A",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                optB.toString(),
                                "position",
                                2,
                                "body",
                                "Option B",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                optC.toString(),
                                "position",
                                3,
                                "body",
                                "Option C",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                optD.toString(),
                                "position",
                                4,
                                "body",
                                "Option D",
                                "speaker",
                                "M-Au")));
        data.put("answer_key", Map.of("correctOptionId", optC.toString()));
        data.put("explanation", "Statement C describes the photo.");
        data.put(
                "materials",
                List.of(
                        Map.of(
                                "material_key",
                                "photo",
                                "material_type",
                                "IMAGE",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                1,
                                "media_asset_id",
                                imgId.toString(),
                                "body",
                                Map.of("alt_text", "Desk scene")),
                        Map.of(
                                "material_key",
                                "audio",
                                "material_type",
                                "AUDIO",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                2,
                                "media_asset_id",
                                audioId.toString(),
                                "body",
                                Map.of("duration_seconds", 18))));
        data.put("topic_ids", List.of());
        data.put("word_sense_ids", List.of());

        EventReply<Void> reply = new EventReply<>();
        validator.on(event("QUESTION", data, reply));

        assertThat(reply.get("SnapshotValidationRequested")).isNull();
    }

    @Test
    void acceptsValidVocabularyListenAndChooseWithWordSenseAndAudio() {
        UUID senseId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        when(vocabulary.getCardBySenseId(senseId))
                .thenReturn(Optional.of(mock(WordSenseCardDto.class)));
        when(contentEvents.describeMedia(any()))
                .thenReturn(
                        Map.of(
                                audioId,
                                new MediaDescriptor(
                                        audioId, "AUDIO", "audio/mpeg", 48_000, 3_000, "READY")));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "VOCABULARY");
        data.put("part_number", null);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "LISTEN_AND_CHOOSE");
        data.put("difficulty", "EASY");
        data.put("option_order", "SHUFFLED");
        data.put("prompt", null);
        data.put("group", null);
        data.put(
                "options",
                List.of(option(correctId, 1, "resilient"), option(wrongId, 2, "fragile")));
        data.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        data.put("explanation", "Matches the pronunciation of resilient.");
        data.put(
                "materials",
                List.of(
                        Map.of(
                                "material_key",
                                "audio",
                                "material_type",
                                "AUDIO",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                1,
                                "media_asset_id",
                                audioId.toString(),
                                "body",
                                Map.of("duration_seconds", 3))));
        data.put("topic_ids", List.of());
        data.put("word_sense_ids", List.of(senseId.toString()));

        EventReply<Void> reply = new EventReply<>();
        validator.on(event("QUESTION", data, reply));

        assertThat(reply.get("SnapshotValidationRequested")).isNull();
    }

    @Test
    void rejectsToeicViolationsAcrossPromptOrderOptionsAndKind() {
        Map<String, Object> noPrompt = validToeicPart5();
        noPrompt.put("prompt", null);
        assertRejected(noPrompt, "prompt là bắt buộc.");

        Map<String, Object> shuffled = validToeicPart5();
        shuffled.put("option_order", "SHUFFLED");
        assertRejected(shuffled, "option_order cho TOEIC bắt buộc là FIXED.");

        Map<String, Object> wrongKind = validToeicPart5();
        wrongKind.put("question_kind", "GRAPHIC");
        assertRejected(wrongKind, "question_kind GRAPHIC chỉ dùng cho Part 3 hoặc Part 4.");

        UUID optA = UUID.randomUUID();
        UUID optB = UUID.randomUUID();
        UUID optC = UUID.randomUUID();
        UUID optD = UUID.randomUUID();
        Map<String, Object> part2FourOpts = new LinkedHashMap<>();
        part2FourOpts.put("category", "TOEIC");
        part2FourOpts.put("part_number", 2);
        part2FourOpts.put("question_type_code", "SINGLE_CHOICE");
        part2FourOpts.put("practice_mode", "STANDARD");
        part2FourOpts.put("difficulty", "MEDIUM");
        part2FourOpts.put("question_kind", "STANDARD");
        part2FourOpts.put("option_order", "FIXED");
        part2FourOpts.put("prompt", null);
        part2FourOpts.put("prompt_transcript", Map.of("speaker", "W-Br", "text", "Where?"));
        part2FourOpts.put(
                "options",
                List.of(
                        option(optA, 1, "A"),
                        option(optB, 2, "B"),
                        option(optC, 3, "C"),
                        option(optD, 4, "D")));
        part2FourOpts.put("answer_key", Map.of("correctOptionId", optA.toString()));
        part2FourOpts.put("explanation", "Because");
        part2FourOpts.put("materials", List.of());
        part2FourOpts.put("topic_ids", List.of());
        part2FourOpts.put("word_sense_ids", List.of());
        assertRejected(part2FourOpts, "TOEIC Part 2 yêu cầu đúng 3 lựa chọn.");
    }

    @Test
    void rejectsHtmlAndMissingAltTextInMaterialBodies() {
        UUID imgId = UUID.randomUUID();
        UUID audioId = UUID.randomUUID();
        when(contentEvents.describeMedia(any()))
                .thenReturn(
                        Map.of(
                                imgId,
                                new MediaDescriptor(
                                        imgId, "IMAGE", "image/jpeg", 32_000, null, "READY"),
                                audioId,
                                new MediaDescriptor(
                                        audioId, "AUDIO", "audio/mpeg", 48_000, 12_000, "READY")));

        UUID optA = UUID.randomUUID();
        Map<String, Object> missingAltText = new LinkedHashMap<>();
        missingAltText.put("category", "TOEIC");
        missingAltText.put("part_number", 1);
        missingAltText.put("question_type_code", "SINGLE_CHOICE");
        missingAltText.put("practice_mode", "STANDARD");
        missingAltText.put("difficulty", "MEDIUM");
        missingAltText.put("question_kind", "STANDARD");
        missingAltText.put("option_order", "FIXED");
        missingAltText.put("prompt", null);
        missingAltText.put(
                "options",
                List.of(
                        Map.of(
                                "id",
                                optA.toString(),
                                "position",
                                1,
                                "body",
                                "A",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                UUID.randomUUID().toString(),
                                "position",
                                2,
                                "body",
                                "B",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                UUID.randomUUID().toString(),
                                "position",
                                3,
                                "body",
                                "C",
                                "speaker",
                                "M-Au"),
                        Map.of(
                                "id",
                                UUID.randomUUID().toString(),
                                "position",
                                4,
                                "body",
                                "D",
                                "speaker",
                                "M-Au")));
        missingAltText.put("answer_key", Map.of("correctOptionId", optA.toString()));
        missingAltText.put("explanation", "Explanation");
        missingAltText.put(
                "materials",
                List.of(
                        Map.of(
                                "material_key",
                                "photo",
                                "material_type",
                                "IMAGE",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                1,
                                "media_asset_id",
                                imgId.toString(),
                                "body",
                                Map.of()),
                        Map.of(
                                "material_key",
                                "audio",
                                "material_type",
                                "AUDIO",
                                "visibility",
                                "BEFORE_SUBMIT",
                                "position",
                                2,
                                "media_asset_id",
                                audioId.toString(),
                                "body",
                                Map.of("duration_seconds", 12))));
        missingAltText.put("topic_ids", List.of());
        missingAltText.put("word_sense_ids", List.of());
        assertRejected(missingAltText, "alt_text là bắt buộc.");

        QuestionGroupSnapshotValidator groupValidator =
                new QuestionGroupSnapshotValidator(
                        contentEvents, new SourceIntegrityValidator(mapper));

        assertGroupMaterialRejected(
                groupValidator,
                Map.of(
                        "material_key",
                        "tbl",
                        "material_type",
                        "TABLE",
                        "visibility",
                        "BEFORE_SUBMIT",
                        "position",
                        1,
                        "body",
                        Map.of(
                                "headers",
                                List.of("Col"),
                                "rows",
                                List.of(List.of("<img src=x onerror=alert(1)>")))),
                "TableBody.rows không được chứa thẻ HTML.");

        assertGroupMaterialRejected(
                groupValidator,
                Map.of(
                        "material_key",
                        "chat",
                        "material_type",
                        "CHAT",
                        "visibility",
                        "BEFORE_SUBMIT",
                        "position",
                        1,
                        "body",
                        Map.of(
                                "channel",
                                "ONLINE_CHAT",
                                "messages",
                                List.of(
                                        Map.of(
                                                "anchor",
                                                "m1",
                                                "author",
                                                "Alice",
                                                "time",
                                                "9:00 A.M.",
                                                "text",
                                                "<script>alert(1)</script>"),
                                        Map.of(
                                                "anchor",
                                                "m2",
                                                "author",
                                                "Bob",
                                                "time",
                                                "9:01 A.M.",
                                                "text",
                                                "Hi")))),
                "text không được chứa thẻ HTML.");

        assertGroupMaterialRejected(
                groupValidator,
                Map.of(
                        "material_key",
                        "doc",
                        "material_type",
                        "RICH_TEXT",
                        "visibility",
                        "BEFORE_SUBMIT",
                        "position",
                        1,
                        "body",
                        Map.of(
                                "document_kind",
                                "NOTICE",
                                "blocks",
                                List.of(
                                        Map.of(
                                                "type",
                                                "paragraph",
                                                "inlines",
                                                List.of(
                                                        Map.of(
                                                                "type",
                                                                "text",
                                                                "text",
                                                                "<b>Unsafe</b>")))))),
                "text không được chứa thẻ HTML.");
    }

    private void assertGroupMaterialRejected(
            QuestionGroupSnapshotValidator groupValidator,
            Map<String, Object> material,
            String message) {
        Map<String, Object> groupData =
                Map.of(
                        "category",
                        "TOEIC",
                        "part_number",
                        7,
                        "group_type",
                        "PASSAGE",
                        "title",
                        "Passage",
                        "materials",
                        List.of(material));
        assertThatThrownBy(
                        () ->
                                groupValidator.on(
                                        event("QUESTION_GROUP", groupData, new EventReply<>())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).isEqualTo(message);
                        });
    }

    private Map<String, Object> validToeicPart5() {
        UUID opt3 = UUID.randomUUID();
        UUID opt4 = UUID.randomUUID();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "TOEIC");
        data.put("part_number", 5);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("question_kind", "STANDARD");
        data.put("option_order", "FIXED");
        data.put("prompt", "The report must be submitted ___ Friday.");
        data.put("group", null);
        data.put(
                "options",
                List.of(
                        option(correctId, 1, "by"),
                        option(wrongId, 2, "since"),
                        option(opt3, 3, "among"),
                        option(opt4, 4, "into")));
        data.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        data.put("explanation", "'By' indicates a deadline.");
        data.put("materials", List.of());
        data.put("topic_ids", List.of());
        data.put("word_sense_ids", List.of());
        return data;
    }

    private void assertRejected(Map<String, Object> data, String message) {
        assertThatThrownBy(() -> validator.on(event("QUESTION", data, new EventReply<>())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).isEqualTo(message);
                        });
    }

    private SnapshotValidationRequested event(
            String type, Map<String, Object> data, EventReply<Void> reply) {
        JsonNode node = mapper.valueToTree(data);
        return new SnapshotValidationRequested(itemId, type, node, reply);
    }

    /** The data object of a QUESTION revision, as ContentPublication passes it to validators. */
    private Map<String, Object> valid() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("category", "GRAMMAR");
        data.put("part_number", null);
        data.put("question_type_code", "SINGLE_CHOICE");
        data.put("practice_mode", "STANDARD");
        data.put("difficulty", "MEDIUM");
        data.put("prompt", "She ___ to school every day.");
        data.put("group", null);
        data.put("options", List.of(option(correctId, 1, "goes"), option(wrongId, 2, "go")));
        data.put("answer_key", Map.of("correctOptionId", correctId.toString()));
        data.put("explanation", "Third person singular takes -s.");
        data.put("materials", List.of());
        data.put("topic_ids", List.of(topic.toString()));
        data.put("word_sense_ids", List.of());
        return data;
    }

    private static Map<String, Object> option(UUID id, int position, String body) {
        return Map.of("id", id.toString(), "position", position, "body", body);
    }
}
