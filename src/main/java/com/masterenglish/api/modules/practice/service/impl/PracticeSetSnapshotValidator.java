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
import com.masterenglish.api.modules.practice.entity.QuestionMaterial;
import com.masterenglish.api.modules.practice.entity.QuestionOption;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionGroupRepository;
import com.masterenglish.api.modules.practice.repository.QuestionMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionOptionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Validates PRACTICE_SET snapshots before CMS publication. */
@Component
public class PracticeSetSnapshotValidator {

    static final String PRACTICE_SET = "PRACTICE_SET";

    private static final Set<String> FIELDS =
            Set.of(
                    "category",
                    "title",
                    "description",
                    "difficulty",
                    "part_number",
                    "selection_mode",
                    "selection_config",
                    "time_limit_seconds",
                    "deck_id",
                    "topic_id",
                    "items",
                    "entries");
    private static final Set<String> ITEM_FIELDS = Set.of("position", "question_id", "group_id");
    private static final Set<String> ENTRY_FIELDS =
            Set.of("position", "question_id", "group_id", "pinned_revision_id");
    static final String LEARNER_SELECTS_COUNT = "learnerSelectsQuestionCount";
    static final int MAX_LEARNER_QUESTION_COUNT = 20;

    private static final Set<String> DYNAMIC_FIELDS =
            Set.of(
                    "version",
                    "deck_id",
                    "mode",
                    "topic_ids",
                    "part_number",
                    "difficulty",
                    "question_count");
    private static final Set<String> VOCABULARY_MODES =
            Set.of("FLASHCARD", "MULTIPLE_CHOICE", "MIXED");
    private static final Set<String> CATEGORIES = Set.of("TOEIC", "VOCABULARY", "GRAMMAR");
    private static final Set<String> SELECTION_MODES = Set.of("FIXED", "DYNAMIC");

    private final QuestionRepository questions;
    private final QuestionOptionRepository questionOptions;
    private final QuestionMaterialRepository questionMaterials;
    private final QuestionGroupRepository questionGroups;
    private final GroupMaterialRepository groupMaterials;
    private final GrammarEvents grammarEvents;
    private final VocabularyEvents vocabularyEvents;
    private final ContentEvents contentEvents;
    private final SourceIntegrityValidator integrityValidator;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    public PracticeSetSnapshotValidator(
            QuestionRepository questions,
            QuestionOptionRepository questionOptions,
            QuestionMaterialRepository questionMaterials,
            QuestionGroupRepository questionGroups,
            GroupMaterialRepository groupMaterials,
            GrammarEvents grammarEvents,
            VocabularyEvents vocabularyEvents,
            ContentEvents contentEvents,
            SourceIntegrityValidator integrityValidator,
            com.fasterxml.jackson.databind.ObjectMapper mapper) {
        this.questions = questions;
        this.questionOptions = questionOptions;
        this.questionMaterials = questionMaterials;
        this.questionGroups = questionGroups;
        this.groupMaterials = groupMaterials;
        this.grammarEvents = grammarEvents;
        this.vocabularyEvents = vocabularyEvents;
        this.contentEvents = contentEvents;
        this.integrityValidator = integrityValidator;
        this.mapper = mapper;
    }

    @EventListener
    void on(SnapshotValidationRequested event) {
        if (!PRACTICE_SET.equals(event.type())) {
            return;
        }
        validate(event.data());
        event.reply().complete(null);
    }

    public void validate(UUID setId, JsonNode data) {
        validate(data);
    }

    private void validate(JsonNode data) {
        if (data == null || !data.isObject()) {
            throw fail("Snapshot bộ đề phải là một object JSON.");
        }
        rejectUnknown(data, FIELDS, "practice set field");

        String category = text(data, "category");
        if (category == null || !CATEGORIES.contains(category)) {
            throw fail("category phải là TOEIC, VOCABULARY hoặc GRAMMAR.");
        }
        plainText(data, "title", 200);
        optionalPlainText(data, "description", 2000);

        String difficulty = nullableText(data, "difficulty");
        if (difficulty != null && !DIFFICULTIES.contains(difficulty)) {
            throw fail("difficulty chỉ nhận EASY, MEDIUM hoặc HARD.");
        }

        Integer partNumber = validatePartNumber(data, category);
        validateTimeLimit(data);
        UUID deckId = validateDeckId(data, category);
        UUID topicId = validateTopicId(data, category);

        requireText(data, "selection_mode", "selection_mode là bắt buộc.");
        String selectionMode = text(data, "selection_mode");
        if (!SELECTION_MODES.contains(selectionMode)) {
            throw fail("selection_mode phải là FIXED hoặc DYNAMIC.");
        }

        JsonNode config = data.get("selection_config");
        if (config != null && !config.isNull() && !config.isObject()) {
            throw fail("selection_config phải là JSON object.");
        }

        if ("FIXED".equals(selectionMode)) {
            if (config != null && !config.isNull() && !config.isEmpty()) {
                if (data.has("entries")) {
                    throw fail("selection_mode FIXED không nhận selection_config.");
                }
                throw fail("FIXED practice set phải có selection_config rỗng.");
            }
            if (data.hasNonNull("entries") && !data.path("entries").isEmpty()) {
                validateFixedEntries(data.path("entries"));
            } else {
                validateFixedItems(data.path("items"), category, partNumber);
            }
        } else {
            requireAbsentOrEmptyArray(data, "items", "DYNAMIC practice set phải có items rỗng.");
            requireAbsentOrEmptyArray(
                    data, "entries", "selection_mode DYNAMIC không nhận entries.");
            if (config != null && config.hasNonNull("version")) {
                validateM08DynamicFilters(category, data, config);
            } else {
                validateDynamicConfig(config, category, partNumber, deckId, topicId);
            }
        }
    }

    private static Integer validatePartNumber(JsonNode data, String category) {
        JsonNode node = data.get("part_number");
        if (node == null || node.isNull()) {
            return null;
        }
        if (!"TOEIC".equals(category)) {
            throw fail("part_number chỉ hợp lệ cho TOEIC.");
        }
        if (!node.isInt() || node.asInt() < 1 || node.asInt() > 7) {
            throw fail("part_number phải nằm trong khoảng 1 đến 7.");
        }
        return node.asInt();
    }

    private static void validateTimeLimit(JsonNode data) {
        JsonNode node = data.get("time_limit_seconds");
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isInt() || node.asInt() <= 0) {
            throw fail("time_limit_seconds phải là số nguyên dương.");
        }
    }

    private UUID validateDeckId(JsonNode data, String category) {
        JsonNode node = data.get("deck_id");
        if (node == null || node.isNull()) {
            return null;
        }
        if (!"VOCABULARY".equals(category)) {
            throw fail("deck_id chỉ hợp lệ cho VOCABULARY.");
        }
        UUID deckId = uuid(node, "deck_id phải là UUID.");
        if (vocabularyEvents.findActiveDecksByIds(Set.of(deckId)).size() != 1) {
            throw fail("deck_id phải tham chiếu bộ từ vựng đang hoạt động.");
        }
        return deckId;
    }

    private UUID validateTopicId(JsonNode data, String category) {
        JsonNode node = data.get("topic_id");
        if (node == null || node.isNull()) {
            return null;
        }
        if (!"GRAMMAR".equals(category)) {
            throw fail("topic_id chỉ hợp lệ cho GRAMMAR.");
        }
        UUID topicId = uuid(node, "topic_id phải là UUID.");
        if (!grammarEvents.isVisibleTopic(topicId)) {
            throw fail("topic_id phải tham chiếu chủ điểm ngữ pháp đã xuất bản.");
        }
        return topicId;
    }

    private void validateFixedItems(JsonNode items, String category, Integer setPartNumber) {
        if (!items.isArray()
                || items.isEmpty()
                || items.size() > SourceIntegrityValidator.MAX_SEAL_QUESTIONS) {
            throw fail("FIXED practice set phải có từ 1 đến 200 items.");
        }

        Set<Integer> positions = new HashSet<>();
        Set<UUID> seenQuestions = new HashSet<>();
        Set<UUID> seenGroups = new HashSet<>();
        int totalQuestions = 0;

        for (JsonNode item : items) {
            if (!item.isObject()) {
                throw fail("Mỗi item trong bộ đề phải là object.");
            }
            rejectUnknown(item, ITEM_FIELDS, "set item field");
            JsonNode posNode = item.path("position");
            if (!posNode.isInt()
                    || posNode.asInt() < 1
                    || posNode.asInt() > SourceIntegrityValidator.MAX_SEAL_QUESTIONS
                    || !positions.add(posNode.asInt())) {
                throw fail("items.position phải là số nguyên duy nhất từ 1 đến 200.");
            }
            JsonNode qNode = item.get("question_id");
            JsonNode gNode = item.get("group_id");
            boolean hasQ = qNode != null && !qNode.isNull();
            boolean hasG = gNode != null && !gNode.isNull();
            if (hasQ == hasG) {
                throw fail("Mỗi set item phải chỉ định đúng một trong question_id hoặc group_id.");
            }
            if (hasQ) {
                UUID qId = uuid(qNode, "items.question_id phải là UUID.");
                if (!seenQuestions.add(qId)) {
                    throw fail("question_id bị trùng trong practice set.");
                }
                Question q =
                        questions
                                .findById(qId)
                                .orElseThrow(() -> fail("question_id không tồn tại: " + qId));
                if (!category.equals(q.getCategory())) {
                    throw fail("Câu hỏi trong bộ đề phải cùng category: " + qId);
                }
                if (q.getGroupId() != null) {
                    throw fail("Không thể thêm lẻ câu hỏi đã thuộc question group: " + qId);
                }
                if (setPartNumber != null && !Objects.equals(setPartNumber, q.getPartNumber())) {
                    throw fail("part_number của câu hỏi không khớp với bộ đề: " + qId);
                }
                validateUnitIntegrity(null, List.of(q));
                totalQuestions += 1;
            } else {
                UUID gId = uuid(gNode, "items.group_id phải là UUID.");
                if (!seenGroups.add(gId)) {
                    throw fail("group_id bị trùng trong practice set.");
                }
                if (!"TOEIC".equals(category)) {
                    throw fail("Set hiện chỉ hỗ trợ question_group thuộc category TOEIC.");
                }
                QuestionGroup group =
                        questionGroups
                                .findById(gId)
                                .orElseThrow(() -> fail("group_id không tồn tại: " + gId));
                if (!category.equals(group.getCategory())) {
                    throw fail("Nhóm câu hỏi trong bộ đề phải cùng category: " + gId);
                }
                if (setPartNumber != null
                        && !Objects.equals(setPartNumber, group.getPartNumber())) {
                    throw fail("part_number của nhóm không khớp với bộ đề: " + gId);
                }
                List<Question> groupQs = questions.findByGroupIdOrderByGroupPositionAsc(gId);
                if (groupQs.isEmpty()) {
                    throw fail("Nhóm câu hỏi chưa có câu hỏi nào được xuất bản: " + gId);
                }
                validateUnitIntegrity(group, groupQs);
                totalQuestions += groupQs.size();
            }
        }
        if (totalQuestions > SourceIntegrityValidator.MAX_SEAL_QUESTIONS) {
            throw fail("Tổng số câu hỏi của practice set vượt quá 200 (V-17).");
        }
    }

    private void validateUnitIntegrity(QuestionGroup group, List<Question> unitQuestions) {
        Set<UUID> mediaIds = new LinkedHashSet<>();
        RawGroup rawGroup = null;
        if (group != null) {
            List<GroupMaterial> gmList =
                    groupMaterials.findByGroupIdOrderByPositionAsc(group.getId());
            List<RawMaterial> rawGm = new ArrayList<>(gmList.size());
            for (GroupMaterial gm : gmList) {
                rawGm.add(
                        new RawMaterial(
                                gm.getDocumentKey(),
                                gm.getMaterialType(),
                                "STIMULUS".equals(gm.getUsageRole())
                                        ? "BEFORE_SUBMIT"
                                        : "AFTER_SUBMIT",
                                gm.getPosition(),
                                gm.getMediaId(),
                                gm.getBody()));
                if (gm.getMediaId() != null) {
                    mediaIds.add(gm.getMediaId());
                }
            }
            rawGroup =
                    new RawGroup(
                            group.getId(),
                            group.getPublishedRevisionId(),
                            group.getCategory(),
                            group.getPartNumber() != null ? group.getPartNumber().intValue() : null,
                            group.getGroupType(),
                            group.getTitle(),
                            true,
                            rawGm);
        }

        List<RawQuestion> rawQs = new ArrayList<>(unitQuestions.size());
        for (Question q : unitQuestions) {
            List<QuestionOption> optEntities =
                    questionOptions.findByQuestionIdOrderByPositionAsc(q.getId());
            List<RawOption> rawOpts =
                    optEntities.stream()
                            .map(
                                    o ->
                                            new RawOption(
                                                    o.getId(),
                                                    o.getPosition(),
                                                    o.getBody(),
                                                    o.getSpeaker(),
                                                    o.isCorrect()))
                            .toList();
            List<QuestionMaterial> qmEntities =
                    questionMaterials.findByQuestionIdOrderByPositionAsc(q.getId());
            List<RawMaterial> rawQm = new ArrayList<>(qmEntities.size());
            for (QuestionMaterial qm : qmEntities) {
                rawQm.add(
                        new RawMaterial(
                                qm.getDocumentKey(),
                                qm.getMaterialType(),
                                "STIMULUS".equals(qm.getUsageRole())
                                        ? "BEFORE_SUBMIT"
                                        : "AFTER_SUBMIT",
                                qm.getPosition(),
                                qm.getMediaId(),
                                qm.getBody()));
                if (qm.getMediaId() != null) {
                    mediaIds.add(qm.getMediaId());
                }
            }
            rawQs.add(
                    new RawQuestion(
                            q.getId(),
                            q.getPublishedRevisionId(),
                            q.getCategory(),
                            q.getPartNumber() != null ? q.getPartNumber().intValue() : null,
                            q.getGroupId(),
                            q.getGroupPosition() != null ? q.getGroupPosition().intValue() : null,
                            q.getQuestionTypeCode(),
                            q.getPracticeMode(),
                            q.getDifficulty(),
                            q.getQuestionKind(),
                            q.getOptionOrder(),
                            q.getBlankKey(),
                            q.getPrompt(),
                            q.getInsertSentence(),
                            q.getPromptSpeaker(),
                            q.getPromptTranscript(),
                            q.getExplanation(),
                            parseStoredRefs(q.getRefs()),
                            parseStoredRefs(q.getEvidence()),
                            true,
                            Set.of(),
                            Set.of(),
                            null,
                            rawOpts,
                            rawQm));
        }

        Map<UUID, MediaDescriptor> media =
                mediaIds.isEmpty() ? Map.of() : contentEvents.describeMedia(mediaIds);
        RawUnit unit =
                new RawUnit(
                        group != null ? group.getId() : unitQuestions.getFirst().getId(),
                        rawGroup,
                        rawQs);
        List<String> violations = integrityValidator.validateUnit(unit, media);
        if (!violations.isEmpty()) {
            throw fail(
                    "Đơn vị câu hỏi trong bộ đề chưa hoàn chỉnh hoặc không hợp lệ: " + violations);
        }
    }

    private List<SealRef> parseStoredRefs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode arr = mapper.readTree(json);
            return parseRefs(arr, "refs");
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void validateDynamicConfig(
            JsonNode config, String category, Integer partNumber, UUID deckId, UUID topicId) {
        if (config == null || !config.isObject()) {
            throw fail("DYNAMIC practice set phải có selection_config.");
        }
        JsonNode countNode = config.path("questionCount");
        if (!countNode.isInt()
                || countNode.asInt() < 1
                || countNode.asInt() > SourceIntegrityValidator.MAX_SEAL_QUESTIONS) {
            throw fail("selection_config.questionCount phải từ 1 đến 200.");
        }
        JsonNode learnerSelectsCount = config.get(LEARNER_SELECTS_COUNT);
        if (learnerSelectsCount != null
                && (!learnerSelectsCount.isBoolean()
                        || !"VOCABULARY".equals(category)
                        || deckId == null)) {
            throw fail(
                    "learnerSelectsQuestionCount chỉ nhận boolean cho DYNAMIC VOCABULARY theo deck.");
        }
        if (learnerSelectsCount != null
                && learnerSelectsCount.booleanValue()
                && countNode.intValue() > MAX_LEARNER_QUESTION_COUNT) {
            throw fail("Bộ luyện cho chọn số câu phải công bố questionCount từ 1 đến 20.");
        }
        switch (category) {
            case "TOEIC" -> {
                JsonNode parts = config.path("partNumbers");
                if (!parts.isArray() || parts.isEmpty()) {
                    throw fail("DYNAMIC TOEIC phải có selection_config.partNumbers khác rỗng.");
                }
                for (JsonNode p : parts) {
                    if (!p.isInt() || p.asInt() < 1 || p.asInt() > 7) {
                        throw fail("selection_config.partNumbers phải chứa số nguyên 1..7.");
                    }
                    if (partNumber != null && p.asInt() != partNumber.intValue()) {
                        throw fail("selection_config.partNumbers phải khớp part_number của bộ đề.");
                    }
                }
                String cfgDiff = nullableText(config, "difficulty");
                if (cfgDiff != null && !DIFFICULTIES.contains(cfgDiff)) {
                    throw fail("selection_config.difficulty không hợp lệ.");
                }
            }
            case "VOCABULARY" -> {
                JsonNode senses = config.path("wordSenseIds");
                boolean hasDeck = deckId != null;
                boolean hasSenses = senses.isArray() && !senses.isEmpty();
                if (hasDeck == hasSenses) {
                    throw fail(
                            "DYNAMIC VOCABULARY phải khai báo đúng một trong deck_id hoặc wordSenseIds.");
                }
                if (hasSenses) {
                    for (JsonNode s : senses) {
                        UUID id = uuid(s, "wordSenseIds phải là UUID.");
                        if (vocabularyEvents.getCardBySenseId(id).isEmpty()) {
                            throw fail("wordSenseIds chứa nghĩa không tồn tại.");
                        }
                    }
                }
            }
            case "GRAMMAR" -> {
                JsonNode gTopics = config.path("grammarTopicIds");
                boolean hasSingle = topicId != null;
                boolean hasMulti = gTopics.isArray() && !gTopics.isEmpty();
                if (hasSingle == hasMulti) {
                    throw fail(
                            "DYNAMIC GRAMMAR phải khai báo đúng một trong topic_id hoặc grammarTopicIds.");
                }
                if (hasMulti) {
                    for (JsonNode t : gTopics) {
                        UUID tid = uuid(t, "grammarTopicIds phải là UUID.");
                        if (!grammarEvents.isVisibleTopic(tid)) {
                            throw fail("grammarTopicIds phải tham chiếu chủ điểm đã xuất bản.");
                        }
                    }
                }
            }
            default -> throw fail("Unsupported category: " + category);
        }
    }

    private void validateM08DynamicFilters(String category, JsonNode setData, JsonNode config) {
        rejectUnknown(config, DYNAMIC_FIELDS, "selection_config field");
        int supportedVersion = 1;
        if (!config.hasNonNull("version")
                || !config.path("version").isInt()
                || config.path("version").asInt() != supportedVersion) {
            throw fail("selection_config version không được hỗ trợ cho category.");
        }
        JsonNode setPartNumber = setData.path("part_number");
        if (!config.hasNonNull("question_count")
                || !config.path("question_count").isInt()
                || config.path("question_count").asInt() < 1
                || config.path("question_count").asInt() > 100) {
            throw fail("selection_config.question_count phải từ 1 đến 100.");
        }
        if (config.hasNonNull("difficulty")
                && (!config.path("difficulty").isTextual()
                        || !DIFFICULTIES.contains(config.path("difficulty").asText()))) {
            throw fail("selection_config.difficulty không hợp lệ.");
        }
        switch (category) {
            case "VOCABULARY" -> {
                if (config.hasNonNull("topic_ids") || config.hasNonNull("part_number")) {
                    throw fail("Vocabulary DYNAMIC không nhận topic/Part.");
                }
                if (config.hasNonNull("deck_id")) {
                    uuid(config.path("deck_id"), "selection_config.deck_id phải là UUID.");
                }
                if (config.hasNonNull("mode")
                        && (!config.path("mode").isTextual()
                                || !VOCABULARY_MODES.contains(config.path("mode").asText()))) {
                    throw fail("selection_config.mode không hợp lệ.");
                }
            }
            case "GRAMMAR" -> {
                if (config.hasNonNull("deck_id") || config.hasNonNull("part_number")) {
                    throw fail("Grammar DYNAMIC không nhận deck/Part.");
                }
                if (config.hasNonNull("mode")) {
                    throw fail("Grammar DYNAMIC không nhận mode.");
                }
                if (config.hasNonNull("topic_ids")) {
                    validateUuidArray(config.path("topic_ids"), "selection_config.topic_ids");
                }
            }
            case "TOEIC" -> {
                if (!setPartNumber.isInt()
                        || config.hasNonNull("deck_id")
                        || config.hasNonNull("topic_ids")) {
                    throw fail("TOEIC DYNAMIC yêu cầu Part trên set, không nhận deck/topics.");
                }
                if (config.hasNonNull("mode")) {
                    throw fail("TOEIC DYNAMIC không nhận mode.");
                }
                if (config.hasNonNull("part_number")
                        && (!config.path("part_number").isInt()
                                || config.path("part_number").asInt() != setPartNumber.asInt())) {
                    throw fail("selection_config.part_number phải khớp part_number của set.");
                }
            }
            default -> throw fail("category không hỗ trợ cho DYNAMIC Practice Set.");
        }
    }

    private static void validateUuidArray(JsonNode values, String field) {
        if (!values.isArray() || values.isEmpty()) {
            throw fail(field + " phải là mảng UUID không rỗng.");
        }
        Set<UUID> ids = new HashSet<>();
        for (JsonNode value : values) {
            UUID id = uuid(value, field + " phải chứa UUID hợp lệ.");
            if (!ids.add(id)) {
                throw fail(field + " không được trùng UUID.");
            }
        }
    }

    private void validateFixedEntries(JsonNode entries) {
        if (!entries.isArray() || entries.isEmpty()) {
            throw fail("entries phải là mảng không rỗng.");
        }
        Set<Integer> positions = new HashSet<>();
        int totalQuestions = 0;
        for (JsonNode entry : entries) {
            if (!entry.isObject()) {
                throw fail("Mỗi entry phải là object.");
            }
            rejectUnknown(entry, ENTRY_FIELDS, "entry field");
            JsonNode posNode = entry.path("position");
            if (!posNode.isInt() || posNode.asInt() < 1 || !positions.add(posNode.asInt())) {
                throw fail("entry.position phải là số nguyên dương duy nhất.");
            }
            boolean hasQuestion = entry.hasNonNull("question_id");
            boolean hasGroup = entry.hasNonNull("group_id");
            if (hasQuestion == hasGroup) {
                throw fail("Mỗi entry phải chứa đúng một trong question_id hoặc group_id (XOR).");
            }
            if (hasQuestion) {
                uuid(entry.path("question_id"), "entry.question_id phải là UUID.");
            }
            if (hasGroup) {
                uuid(entry.path("group_id"), "entry.group_id phải là UUID.");
            }
            uuid(entry.path("pinned_revision_id"), "entry.pinned_revision_id phải là UUID.");
            totalQuestions++;
        }
        if (totalQuestions < 1 || totalQuestions > 100) {
            throw fail("Tổng số câu hỏi trong entries phải từ 1 đến 100.");
        }
    }
}
