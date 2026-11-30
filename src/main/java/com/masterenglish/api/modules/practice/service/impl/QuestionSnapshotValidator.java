package com.masterenglish.api.modules.practice.service.impl;

import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.ContentEvents.SnapshotValidationRequested;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.modules.practice.entity.GroupMaterial;
import com.masterenglish.api.modules.practice.entity.Question;
import com.masterenglish.api.modules.practice.entity.QuestionGroup;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionGroupRepository;
import com.masterenglish.api.modules.practice.repository.QuestionOptionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Validates the data of a QUESTION revision (SCHEMA section 4) across GRAMMAR, VOCABULARY and TOEIC
 * before publication.
 */
@Component
public class QuestionSnapshotValidator {

    static final String QUESTION = "QUESTION";

    private static final Set<String> FIELDS =
            Set.of(
                    "category",
                    "part_number",
                    "question_type_code",
                    "practice_mode",
                    "difficulty",
                    "question_kind",
                    "option_order",
                    "prompt",
                    "prompt_transcript",
                    "insert_sentence",
                    "blank_key",
                    "group",
                    "options",
                    "answer_key",
                    "explanation",
                    "refs",
                    "evidence",
                    "materials",
                    "topic_ids",
                    "word_sense_ids");
    private static final Set<String> OPTION_FIELDS = Set.of("id", "position", "body", "speaker");
    private static final Set<String> GROUP_REF_FIELDS = Set.of("group_id", "group_position");
    private static final Set<String> PROMPT_TRANSCRIPT_FIELDS = Set.of("speaker", "text");
    private static final Set<String> ANSWER_KEY_FIELDS = Set.of("correctOptionId");
    private static final Set<String> CATEGORIES = Set.of("GRAMMAR", "VOCABULARY", "TOEIC");
    private static final Set<String> GRAMMAR_MODES = Set.of("STANDARD", "FILL_OPTION");
    private static final Set<String> VOCAB_MODES =
            Set.of("STANDARD", "TRANSLATE_EN_VI", "TRANSLATE_VI_EN", "LISTEN_AND_CHOOSE");
    private static final Set<String> OPTION_ORDERS = Set.of("FIXED", "SHUFFLED");
    private static final Set<String> QUESTION_KINDS =
            Set.of(
                    "STANDARD",
                    "GRAPHIC",
                    "INTENT",
                    "SENTENCE_INSERTION",
                    "INSERTION_POSITION",
                    "NOT_EXCEPT");
    private static final Set<String> M08_MATERIAL_FIELDS =
            Set.of(
                    "id",
                    "position",
                    "material_type",
                    "usage_role",
                    "media_id",
                    "body",
                    "document_key");
    private static final Set<String> M08_MATERIAL_TYPES = Set.of("TEXT", "IMAGE", "AUDIO");
    private static final Set<String> M08_USAGE_ROLES =
            Set.of("STIMULUS", "TRANSCRIPT", "EXPLANATION");
    private static final int MAX_PROMPT = 10_000;
    private static final int MAX_EXPLANATION = 20_000;
    private static final int MAX_OPTION_BODY = 2_000;
    private static final int MAX_MATERIAL_BODY = 50_000;
    private static final int MAX_OPTIONS = 6;
    private static final int MAX_TOPICS = 10;
    private static final int MAX_WORD_SENSES = 10;

    private final GrammarEvents grammar;
    private final VocabularyEvents vocabulary;
    private final ContentEvents contentEvents;
    private final QuestionOptionRepository questionOptions;
    private final QuestionRepository questions;
    private final QuestionGroupRepository questionGroups;
    private final GroupMaterialRepository groupMaterials;
    private final SourceIntegrityValidator integrityValidator;

    public QuestionSnapshotValidator(
            GrammarEvents grammar,
            VocabularyEvents vocabulary,
            ContentEvents contentEvents,
            QuestionOptionRepository questionOptions,
            QuestionRepository questions,
            QuestionGroupRepository questionGroups,
            GroupMaterialRepository groupMaterials,
            SourceIntegrityValidator integrityValidator) {
        this.grammar = grammar;
        this.vocabulary = vocabulary;
        this.contentEvents = contentEvents;
        this.questionOptions = questionOptions;
        this.questions = questions;
        this.questionGroups = questionGroups;
        this.groupMaterials = groupMaterials;
        this.integrityValidator = integrityValidator;
    }

    @EventListener
    void on(SnapshotValidationRequested event) {
        if (!QUESTION.equals(event.type())) {
            return;
        }
        validate(event.itemId(), event.data());
        event.reply().complete(null);
    }

    private void validate(UUID questionId, JsonNode data) {
        if (data == null || !data.isObject()) {
            throw fail("Snapshot câu hỏi phải là một object JSON.");
        }
        rejectUnknown(data, FIELDS, "snapshot field");

        String category = text(data, "category");
        if (category == null || !CATEGORIES.contains(category)) {
            throw fail("category phải là GRAMMAR, VOCABULARY hoặc TOEIC.");
        }

        Integer partNumber = validatePartNumber(data, category);
        requireText(data, "question_type_code", "question_type_code là bắt buộc khi publish.");
        String questionTypeCode = text(data, "question_type_code");
        if (!"SINGLE_CHOICE".equals(questionTypeCode)
                || !questions.isEnabledQuestionType(questionTypeCode)) {
            throw fail("question_type_code chỉ nhận SINGLE_CHOICE.");
        }

        requireText(data, "practice_mode", "practice_mode là bắt buộc khi publish.");
        String practiceMode = validatePracticeMode(category, text(data, "practice_mode"));

        requireText(data, "difficulty", "difficulty là bắt buộc khi publish.");
        String difficulty = text(data, "difficulty");
        if (!DIFFICULTIES.contains(difficulty)) {
            throw fail("difficulty chỉ nhận EASY, MEDIUM hoặc HARD.");
        }

        String optionOrder = validateOptionOrder(data, category);
        String questionKind = validateQuestionKind(data, category, partNumber);
        String insertSentence = validateInsertSentence(data, questionKind);
        // Membership a question keeps when its revision names no group (group publication owns it).
        Question member =
                questions
                        .findById(questionId)
                        .filter(Question::isGrouped)
                        .filter(q -> !data.path("group").isObject())
                        .orElse(null);
        String blankKey = validateBlankKey(data, category, partNumber, member);
        String prompt = validatePrompt(data, category, partNumber, practiceMode);
        PromptTranscript promptTranscript = validatePromptTranscript(data, category, partNumber);
        plainText(data, "explanation", MAX_EXPLANATION);

        GroupContext groupCtx =
                validateGroup(questionId, data, category, partNumber, blankKey, member);
        Set<UUID> topicIds = validateTopics(data.path("topic_ids"), "GRAMMAR".equals(category));
        Set<UUID> wordSenseIds = validateWordSenses(data, category);

        List<RawOption> rawOptions =
                validateOptions(questionId, data.path("options"), category, partNumber);
        Set<UUID> optionIds = new HashSet<>();
        for (RawOption o : rawOptions) {
            optionIds.add(o.id());
        }
        UUID correctId = validateAnswerKey(data.path("answer_key"), optionIds);
        List<RawOption> finalizedOptions =
                rawOptions.stream()
                        .map(
                                o ->
                                        new RawOption(
                                                o.id(),
                                                o.position(),
                                                o.body(),
                                                o.speaker(),
                                                o.id().equals(correctId)))
                        .toList();

        ParsedMaterials parsedMats = validateQuestionMaterials(data, category, partNumber);
        List<SealRef> refs = parseRefs(data.get("refs"), "refs");
        List<SealRef> evidence = parseRefs(data.get("evidence"), "evidence");

        Map<UUID, MediaDescriptor> allMedia = new HashMap<>(parsedMats.media());
        if (groupCtx != null && !groupCtx.mediaIds().isEmpty()) {
            allMedia.putAll(contentEvents.describeMedia(groupCtx.mediaIds()));
        }

        RawQuestion rawQuestion =
                new RawQuestion(
                        questionId,
                        UUID.randomUUID(),
                        category,
                        partNumber,
                        groupCtx != null ? groupCtx.group().groupId() : null,
                        groupCtx != null ? groupCtx.groupPosition() : null,
                        questionTypeCode,
                        practiceMode,
                        difficulty,
                        questionKind,
                        optionOrder,
                        blankKey,
                        prompt,
                        insertSentence,
                        promptTranscript != null ? promptTranscript.speaker() : null,
                        promptTranscript != null ? promptTranscript.text() : null,
                        text(data, "explanation"),
                        refs,
                        evidence,
                        true,
                        topicIds,
                        wordSenseIds,
                        null,
                        finalizedOptions,
                        parsedMats.materials());

        boolean deferredGroupAttachment =
                groupCtx == null
                        && "TOEIC".equals(category)
                        && partNumber != null
                        && (partNumber == 3
                                || partNumber == 4
                                || partNumber == 6
                                || partNumber == 7);
        if (!deferredGroupAttachment) {
            List<String> violations =
                    integrityValidator.validateQuestionForPublication(
                            groupCtx != null ? groupCtx.group() : null, rawQuestion, allMedia);
            if (!violations.isEmpty()) {
                throw fail("Câu hỏi vi phạm quy tắc toàn vẹn: " + violations);
            }
        }
    }

    private static Integer validatePartNumber(JsonNode data, String category) {
        if (!"TOEIC".equals(category)) {
            requireAbsentOrNull(
                    data, "part_number", "part_number phải là null với " + category + ".");
            return null;
        }
        JsonNode p = data.path("part_number");
        if (!p.isInt() || p.asInt() < 1 || p.asInt() > 7) {
            throw fail("part_number phải là số nguyên từ 1 đến 7 cho TOEIC.");
        }
        return p.asInt();
    }

    private static String validatePracticeMode(String category, String mode) {
        boolean valid =
                switch (category) {
                    case "GRAMMAR" -> GRAMMAR_MODES.contains(mode);
                    case "TOEIC" -> "STANDARD".equals(mode);
                    case "VOCABULARY" -> VOCAB_MODES.contains(mode);
                    default -> false;
                };
        if (!valid) {
            throw fail("practice_mode không hợp lệ.");
        }
        return mode;
    }

    private static String validateOptionOrder(JsonNode data, String category) {
        JsonNode node = data.get("option_order");
        if (node == null || node.isNull()) {
            return "FIXED";
        }
        if (!node.isTextual() || !OPTION_ORDERS.contains(node.asText())) {
            throw fail("option_order phải là FIXED hoặc SHUFFLED.");
        }
        String order = node.asText();
        if ("TOEIC".equals(category) && !"FIXED".equals(order)) {
            throw fail("option_order cho TOEIC bắt buộc là FIXED.");
        }
        return order;
    }

    private static String validateQuestionKind(JsonNode data, String category, Integer partNumber) {
        JsonNode node = data.get("question_kind");
        if (!"TOEIC".equals(category)) {
            if (node == null || node.isNull()) {
                return null;
            }
            if (!node.isTextual() || !"STANDARD".equals(node.asText())) {
                throw fail("question_kind của " + category + " chỉ nhận null hoặc STANDARD.");
            }
            return node.asText();
        }
        if (node == null || !node.isTextual() || !QUESTION_KINDS.contains(node.asText())) {
            if ((node == null || node.isNull())
                    && !data.has("option_order")
                    && !data.has("prompt_transcript")
                    && !data.has("insert_sentence")
                    && !data.has("refs")
                    && !data.has("evidence")
                    && !data.hasNonNull("group")) {
                return "STANDARD";
            }
            throw fail("question_kind cho TOEIC không hợp lệ.");
        }
        String kind = node.asText();
        if ("GRAPHIC".equals(kind) && partNumber != 3 && partNumber != 4) {
            throw fail("question_kind GRAPHIC chỉ dùng cho Part 3 hoặc Part 4.");
        }
        if ("SENTENCE_INSERTION".equals(kind) && partNumber != 6) {
            throw fail("question_kind SENTENCE_INSERTION chỉ dùng cho Part 6.");
        }
        if ("INSERTION_POSITION".equals(kind) && partNumber != 7) {
            throw fail("question_kind INSERTION_POSITION chỉ dùng cho Part 7.");
        }
        return kind;
    }

    private static String validateInsertSentence(JsonNode data, String questionKind) {
        if ("INSERTION_POSITION".equals(questionKind)) {
            plainText(data, "insert_sentence", 1000);
            return text(data, "insert_sentence");
        }
        requireAbsentOrNull(
                data, "insert_sentence", "insert_sentence chỉ dùng cho INSERTION_POSITION.");
        return null;
    }

    private static String validateBlankKey(
            JsonNode data, String category, Integer partNumber, Question member) {
        if ("TOEIC".equals(category) && Integer.valueOf(6).equals(partNumber)) {
            String stored = member != null ? member.getBlankKey() : null;
            if (!data.has("question_kind") && !data.has("blank_key")) {
                return stored;
            }
            String key = data.hasNonNull("blank_key") ? text(data, "blank_key") : stored;
            if (key == null || !BLANK_KEY_PATTERN.matcher(key).matches()) {
                throw fail("blank_key phải có dạng b1..b4 cho TOEIC Part 6.");
            }
            return key;
        }
        requireAbsentOrNull(data, "blank_key", "blank_key chỉ dùng cho TOEIC Part 6.");
        return null;
    }

    private static String validatePrompt(
            JsonNode data, String category, Integer partNumber, String practiceMode) {
        if ("TOEIC".equals(category) && (partNumber == 1 || partNumber == 2)) {
            requireAbsentOrNull(data, "prompt", "prompt phải là null cho TOEIC Part 1 và Part 2.");
            return null;
        }
        boolean promptOptional =
                ("TOEIC".equals(category) && partNumber == 6)
                        || ("VOCABULARY".equals(category)
                                && "LISTEN_AND_CHOOSE".equals(practiceMode));
        if (promptOptional && (!data.has("prompt") || data.get("prompt").isNull())) {
            return null;
        }
        plainText(data, "prompt", MAX_PROMPT);
        return text(data, "prompt");
    }

    private record PromptTranscript(String speaker, String text) {}

    private static PromptTranscript validatePromptTranscript(
            JsonNode data, String category, Integer partNumber) {
        if ("TOEIC".equals(category) && Integer.valueOf(2).equals(partNumber)) {
            JsonNode pt = data.path("prompt_transcript");
            if (!pt.isObject()) {
                throw fail("prompt_transcript là bắt buộc cho TOEIC Part 2.");
            }
            rejectUnknown(pt, PROMPT_TRANSCRIPT_FIELDS, "prompt_transcript field");
            String speaker = text(pt, "speaker");
            if (speaker == null || !SPEAKER_PATTERN.matcher(speaker).matches()) {
                throw fail("prompt_transcript.speaker không đúng định dạng nhãn thoại.");
            }
            plainText(pt, "text", 1000);
            return new PromptTranscript(speaker, text(pt, "text"));
        }
        requireAbsentOrNull(
                data, "prompt_transcript", "prompt_transcript chỉ dùng cho TOEIC Part 2.");
        return null;
    }

    private record GroupContext(RawGroup group, int groupPosition, Set<UUID> mediaIds) {}

    private GroupContext validateGroup(
            UUID questionId,
            JsonNode data,
            String category,
            Integer partNumber,
            String blankKey,
            Question member) {
        boolean requiresGroup =
                "TOEIC".equals(category)
                        && (partNumber == 3
                                || partNumber == 4
                                || partNumber == 6
                                || partNumber == 7);
        if (!requiresGroup) {
            requireAbsentOrNull(data, "group", "group phải là null khi câu hỏi đứng độc lập.");
            return null;
        }
        JsonNode groupNode = data.path("group");
        UUID groupId;
        int groupPos;
        if (groupNode.isObject()) {
            rejectUnknown(groupNode, GROUP_REF_FIELDS, "group field");
            groupId = uuid(groupNode.path("group_id"), "group.group_id phải là UUID.");
            JsonNode posNode = groupNode.path("group_position");
            if (!posNode.isInt() || posNode.asInt() < 1 || posNode.asInt() > 10) {
                throw fail("group.group_position phải là số nguyên từ 1 đến 10.");
            }
            groupPos = posNode.asInt();
        } else if (member != null) {
            groupId = member.getGroupId();
            groupPos = member.getGroupPosition();
        } else {
            if ((groupNode.isMissingNode() || groupNode.isNull()) && !data.has("question_kind")) {
                return null;
            }
            throw fail("TOEIC Part " + partNumber + " phải thuộc một question group.");
        }

        QuestionGroup group =
                questionGroups
                        .findById(groupId)
                        .orElseThrow(() -> fail("group_id không tồn tại hoặc chưa được xuất bản."));
        if (!category.equals(group.getCategory())
                || !Objects.equals(partNumber, group.getPartNumber())) {
            throw fail("group không khớp category hoặc part_number với câu hỏi.");
        }
        if (questions.existsByGroupIdAndInCurrentGroupTrueAndGroupPositionAndIdNot(groupId, groupPos, questionId)) {
            throw fail("group_position đã được sử dụng bởi câu hỏi khác trong nhóm.");
        }
        if (blankKey != null
                && questions.existsByGroupIdAndInCurrentGroupTrueAndBlankKeyAndIdNot(groupId, blankKey, questionId)) {
            throw fail("blank_key đã được sử dụng bởi câu hỏi khác trong nhóm.");
        }

        List<GroupMaterial> mats = groupMaterials.findByGroupIdOrderByPositionAsc(groupId);
        List<RawMaterial> rawGroupMats = new ArrayList<>(mats.size());
        Set<UUID> groupMediaIds = new LinkedHashSet<>();
        for (GroupMaterial gm : mats) {
            String vis = "STIMULUS".equals(gm.getUsageRole()) ? "BEFORE_SUBMIT" : "AFTER_SUBMIT";
            rawGroupMats.add(
                    new RawMaterial(
                            gm.getDocumentKey(),
                            gm.getMaterialType(),
                            vis,
                            gm.getPosition(),
                            gm.getMediaId(),
                            gm.getBody()));
            if (gm.getMediaId() != null) {
                groupMediaIds.add(gm.getMediaId());
            }
        }
        RawGroup rawGroup =
                new RawGroup(
                        group.getId(),
                        group.getPublishedRevisionId(),
                        group.getCategory(),
                        group.getPartNumber() != null ? group.getPartNumber().intValue() : null,
                        group.getGroupType(),
                        group.getTitle(),
                        true,
                        rawGroupMats);
        return new GroupContext(rawGroup, groupPos, groupMediaIds);
    }

    private Set<UUID> validateTopics(JsonNode topics, boolean requiredNonEmpty) {
        if (!requiredNonEmpty && (topics.isMissingNode() || topics.isNull())) {
            return Set.of();
        }
        if (!topics.isArray()
                || (requiredNonEmpty && topics.isEmpty())
                || topics.size() > MAX_TOPICS) {
            throw fail("topic_ids phải là mảng từ 1 đến " + MAX_TOPICS + " phần tử.");
        }
        Set<UUID> seen = new LinkedHashSet<>();
        for (JsonNode topic : topics) {
            UUID topicId = uuid(topic, "topic_ids chứa UUID không hợp lệ.");
            if (!seen.add(topicId)) {
                throw fail("topic_ids không được trùng nhau.");
            }
            if (!grammar.isVisibleTopic(topicId)) {
                throw fail("topic_ids phải tham chiếu chủ điểm đã xuất bản.");
            }
        }
        return seen;
    }

    private Set<UUID> validateWordSenses(JsonNode data, String category) {
        JsonNode node = data.get("word_sense_ids");
        if (!"VOCABULARY".equals(category)) {
            requireAbsentOrEmptyArray(
                    data,
                    "word_sense_ids",
                    "word_sense_ids phải là mảng rỗng với " + category + ".");
            return Set.of();
        }
        if (node == null || node.isNull()) {
            return Set.of();
        }
        if (!node.isArray() || node.size() > MAX_WORD_SENSES) {
            throw fail("word_sense_ids phải là mảng tối đa " + MAX_WORD_SENSES + " phần tử.");
        }
        Set<UUID> seen = new LinkedHashSet<>();
        for (JsonNode sense : node) {
            UUID senseId = uuid(sense, "word_sense_ids chứa UUID không hợp lệ.");
            if (!seen.add(senseId)) {
                throw fail("word_sense_ids không được trùng nhau.");
            }
            if (vocabulary.getCardBySenseId(senseId).isEmpty()) {
                throw fail("word_sense_ids phải tham chiếu nghĩa từ vựng đã xuất bản.");
            }
        }
        return seen;
    }

    private ParsedMaterials validateQuestionMaterials(
            JsonNode data, String category, Integer partNumber) {
        JsonNode materialsNode = data.path("materials");
        if ("GRAMMAR".equals(category)) {
            requireAbsentOrEmptyArray(
                    data, "materials", "materials phải là mảng rỗng cho GRAMMAR.");
            return new ParsedMaterials(List.of(), Map.of());
        }
        if ("TOEIC".equals(category) && partNumber >= 3 && partNumber <= 7) {
            requireAbsentOrEmptyArray(
                    data,
                    "materials",
                    "TOEIC Part " + partNumber + " không được có material cấp câu.");
            return new ParsedMaterials(List.of(), Map.of());
        }
        if (materialsNode.isArray() && isM08Materials(materialsNode)) {
            validateM08Materials(materialsNode);
            return new ParsedMaterials(List.of(), Map.of());
        }
        ParsedMaterials parsed =
                parseAndValidateMaterials(materialsNode, contentEvents, "materials");
        if ("VOCABULARY".equals(category) && parsed.materials().size() > 2) {
            throw fail("VOCABULARY chỉ hỗ trợ tối đa 2 materials.");
        }
        return parsed;
    }

    private static boolean isM08Materials(JsonNode materials) {
        for (JsonNode mat : materials) {
            if (mat.isObject()
                    && (mat.has("media_id")
                            || mat.has("usage_role")
                            || mat.has("document_key")
                            || mat.has("id"))) {
                return true;
            }
        }
        return false;
    }

    private static void validateM08Materials(JsonNode materials) {
        if (!materials.isArray() || materials.size() > 10) {
            throw fail("materials phải là mảng tối đa 10 phần tử.");
        }
        Set<Integer> positions = new HashSet<>();
        for (JsonNode mat : materials) {
            if (!mat.isObject()) {
                throw fail("Mỗi material phải là object.");
            }
            rejectUnknown(mat, M08_MATERIAL_FIELDS, "material field");
            if (mat.hasNonNull("id")) {
                uuid(mat.path("id"), "material.id phải là UUID.");
            }
            JsonNode posNode = mat.path("position");
            if (!posNode.isInt() || posNode.asInt() < 1 || !positions.add(posNode.asInt())) {
                throw fail("material.position phải là số nguyên dương duy nhất.");
            }
            requireText(mat, "material_type", "material_type là bắt buộc.");
            String type = text(mat, "material_type");
            if (!M08_MATERIAL_TYPES.contains(type)) {
                throw fail("material_type chỉ nhận TEXT, IMAGE hoặc AUDIO.");
            }
            if (mat.hasNonNull("usage_role")) {
                String role = text(mat, "usage_role");
                if (!M08_USAGE_ROLES.contains(role)) {
                    throw fail("usage_role chỉ nhận STIMULUS, TRANSCRIPT hoặc EXPLANATION.");
                }
            }
            if ("TEXT".equals(type)) {
                if (mat.hasNonNull("media_id")) {
                    throw fail("material TEXT không được chứa media_id.");
                }
                plainText(mat, "body", MAX_MATERIAL_BODY);
            } else {
                if (mat.hasNonNull("body")) {
                    throw fail("material IMAGE/AUDIO không được chứa body.");
                }
                uuid(mat.path("media_id"), "material.media_id phải là UUID.");
            }
            if (mat.hasNonNull("document_key")) {
                String docKey = text(mat, "document_key");
                if (docKey == null || docKey.length() > 80) {
                    throw fail("document_key không được vượt quá 80 ký tự.");
                }
            }
        }
    }

    /**
     * Option ids are stable across revisions, so each must be unique and must not belong to another
     * question.
     */
    private List<RawOption> validateOptions(
            UUID questionId, JsonNode options, String category, Integer partNumber) {
        if (!options.isArray()) {
            throw fail("options phải là mảng.");
        }
        int maxOptions =
                "TOEIC".equals(category)
                        ? (Integer.valueOf(2).equals(partNumber) ? 3 : 4)
                        : MAX_OPTIONS;
        if ("TOEIC".equals(category)) {
            if (options.size() != maxOptions) {
                throw fail(
                        "TOEIC Part " + partNumber + " yêu cầu đúng " + maxOptions + " lựa chọn.");
            }
        } else if (options.size() < 2 || options.size() > MAX_OPTIONS) {
            throw fail("options phải là mảng từ 2 đến 6 phần tử.");
        }

        Set<UUID> ids = new HashSet<>();
        Set<Integer> positions = new HashSet<>();
        List<RawOption> out = new ArrayList<>(options.size());
        boolean requireSpeaker = "TOEIC".equals(category) && (partNumber == 1 || partNumber == 2);

        for (JsonNode option : options) {
            if (!option.isObject()) {
                throw fail("Mỗi lựa chọn phải là object.");
            }
            rejectUnknown(option, OPTION_FIELDS, "option field");
            UUID id = uuid(option.path("id"), "options.id phải là UUID.");
            if (!ids.add(id)) {
                throw fail("options.id không được trùng nhau.");
            }
            if (questionOptions.existsByIdAndQuestionIdNot(id, questionId)) {
                throw fail("options.id đã thuộc câu hỏi khác.");
            }
            JsonNode position = option.path("position");
            if (!position.isInt()
                    || position.asInt() < 1
                    || position.asInt() > maxOptions
                    || !positions.add(position.asInt())) {
                throw fail("position phải là số nguyên duy nhất từ 1 đến " + maxOptions + ".");
            }
            plainText(option, "body", MAX_OPTION_BODY);
            String speaker = nullableText(option, "speaker");
            if (requireSpeaker
                    && (speaker == null || !SPEAKER_PATTERN.matcher(speaker).matches())) {
                throw fail("options.speaker bắt buộc đúng định dạng cho TOEIC Part 1 và Part 2.");
            }
            if (speaker != null && !SPEAKER_PATTERN.matcher(speaker).matches()) {
                throw fail("options.speaker không đúng định dạng nhãn thoại.");
            }
            out.add(new RawOption(id, position.asInt(), text(option, "body"), speaker, false));
        }
        return out;
    }

    private static UUID validateAnswerKey(JsonNode answerKey, Set<UUID> optionIds) {
        if (!answerKey.isObject()) {
            throw fail("answer_key phải là object.");
        }
        rejectUnknown(answerKey, ANSWER_KEY_FIELDS, "answer_key field");
        UUID correct =
                uuid(answerKey.path("correctOptionId"), "answer_key.correctOptionId phải là UUID.");
        if (!optionIds.contains(correct)) {
            throw fail("answer_key.correctOptionId phải là một lựa chọn của câu hỏi.");
        }
        return correct;
    }
}
