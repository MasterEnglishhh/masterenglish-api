package com.masterenglish.api.modules.results.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ResultsEvents.TutorQuestionContext;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.TutorOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.TutorQuestionRow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Builds the AI-safe projection for one sealed, submitted question. */
@Service
class TutorContextService {

    private static final Set<String> IDENTIFIER_FIELD_NAMES =
            Set.of(
                    "id",
                    "uuid",
                    "userid",
                    "attemptid",
                    "snapshotid",
                    "revisionid",
                    "contentitemid",
                    "mediaassetid",
                    "sourceid");

    private final AttemptRepository attempts;
    private final ObjectMapper json;

    TutorContextService(AttemptRepository attempts, ObjectMapper json) {
        this.attempts = attempts;
        this.json = json;
    }

    @Transactional(readOnly = true)
    TutorQuestionContext getTutorContext(UUID userId, UUID attemptId, UUID snapshotId) {
        TutorQuestionRow row =
                attempts.findTutorQuestion(userId, attemptId, snapshotId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Attempt or question snapshot not found."));
        if (!"SUBMITTED".equals(row.getStatus())) {
            throw new BusinessException(
                    ErrorCode.ATTEMPT_NOT_SUBMITTED,
                    "AI explanations are available only after the attempt is submitted.",
                    Map.of("attemptStatus", row.getStatus()));
        }
        return build(attemptId, snapshotId, row, attempts.findTutorOptions(attemptId, snapshotId));
    }

    private TutorQuestionContext build(
            UUID attemptId, UUID snapshotId, TutorQuestionRow row, List<TutorOptionRow> options) {
        JsonNode question = readSnapshot(row.getQuestionJson());
        JsonNode answerKey = readSnapshot(row.getAnswerKeyJson());
        List<String> limitations = new ArrayList<>();
        List<UUID> sourceRevisionIds = sourceRevisionIds(row);
        if (sourceRevisionIds.isEmpty()) {
            limitations.add("SOURCE_REVISION_PROVENANCE_UNAVAILABLE");
        }

        ObjectNode context = json.createObjectNode();
        context.put("schemaVersion", 2);
        context.put("category", row.getCategory());
        putNullable(context, "partNumber", row.getPartNumber());
        putNullable(context, "questionKind", text(question, "question_kind"));
        putNullable(context, "prompt", text(question, "prompt"));
        putNullable(context, "blankKey", text(question, "blank_key"));
        putNullable(context, "insertSentence", text(question, "insert_sentence"));

        Map<UUID, String> labels = new HashMap<>();
        ArrayNode optionNodes = context.putArray("options");
        for (TutorOptionRow option : options) {
            labels.put(option.getId(), option.getLabel());
            ObjectNode node = optionNodes.addObject();
            node.put("label", option.getLabel());
            node.put("body", option.getBody());
        }

        String selectedLabel = labels.get(row.getSelectedOptionId());
        putNullable(context, "selectedOptionLabel", selectedLabel);
        context.put(
                "answerOutcome",
                row.getSelectedOptionId() == null
                        ? "UNANSWERED"
                        : Boolean.TRUE.equals(row.getIsCorrect()) ? "CORRECT" : "INCORRECT");
        UUID correctOptionId = uuid(answerKey, "correct_option_snapshot_id");
        String correctLabel = labels.get(correctOptionId);
        putNullable(context, "correctOptionLabel", correctLabel);
        if (correctLabel == null) {
            limitations.add("CORRECT_OPTION_LABEL_UNAVAILABLE");
        }
        putNullable(context, "canonicalExplanation", text(answerKey, "explanation"));
        ArrayNode questionRefs = references(question.path("refs"));
        context.set("questionRefs", questionRefs);
        context.set("evidence", references(answerKey.path("evidence")));
        JsonNode promptTranscript = transcript(answerKey.path("prompt_transcript"));
        context.set("promptTranscript", promptTranscript);
        int part = row.getPartNumber() == null ? 0 : row.getPartNumber();
        if (part == 1) limitations.add("Chỉ có dữ liệu chữ, AI chưa quan sát ảnh.");
        if (part == 2 && promptTranscript.isNull()) limitations.add("Thiếu transcript câu hỏi.");
        ArrayNode optionsSpoken = optionTranscripts(answerKey.path("option_transcripts"));
        context.set("optionTranscripts", optionsSpoken);
        if ((part == 1 || part == 2) && optionsSpoken.isEmpty())
            limitations.add("Thiếu transcript các phương án.");
        ArrayNode questionMaterials = materials(question.path("materials"));
        context.set("questionMaterials", questionMaterials);
        if ("VOCABULARY".equals(row.getCategory())) {
            String practiceMode = text(question, "practice_mode");
            putNullable(context, "practiceMode", practiceMode);
            if ("LISTEN_AND_CHOOSE".equals(practiceMode)) {
                limitations.add(
                        "AI không nghe audio. Phần giải thích chỉ dựa vào dữ liệu chữ đã lưu.");
                if (promptTranscript.isNull()
                        && !containsMaterial(questionMaterials, "TRANSCRIPT")) {
                    limitations.add("Snapshot không có transcript của câu nghe.");
                }
            }
        }
        ArrayNode group = groupMaterials(row);
        context.set("groupMaterials", group);
        if ((part == 3 || part == 4) && !containsMaterial(group, "TRANSCRIPT"))
            limitations.add("Thiếu transcript của nhóm câu.");
        if ((part == 6 || part == 7) && questionRefs.isEmpty()) {
            limitations.add("QUESTION_REFERENCES_UNAVAILABLE");
        }
        if ((part == 6 || part == 7)
                && !containsMaterial(group, "RICH_TEXT", "CHAT", "TABLE", "FORM", "EMAIL"))
            limitations.add("Thiếu đoạn đọc của nhóm câu.");
        ArrayNode limitationNodes = context.putArray("contextLimitations");
        limitations.forEach(limitationNodes::add);

        return new TutorQuestionContext(
                context,
                sourceRevisionIds,
                uuidList(question.path("meta").path("topic_ids")),
                uuidList(question.path("meta").path("word_sense_ids")));
    }

    private static boolean containsMaterial(ArrayNode materials, String... types) {
        for (JsonNode item : materials) {
            if (List.of(types).contains(item.path("materialType").asText())
                    && !item.path("body").isMissingNode()
                    && !item.path("body").isNull()) return true;
        }
        return false;
    }

    private ArrayNode groupMaterials(TutorQuestionRow row) {
        ArrayNode materials = json.createArrayNode();
        if (row.getGroupPublicJson() == null) {
            return materials;
        }
        appendMaterials(materials, readSnapshot(row.getGroupPublicJson()).path("materials"));
        if (row.getGroupPrivateJson() != null) {
            appendMaterials(materials, readSnapshot(row.getGroupPrivateJson()).path("materials"));
        }
        return materials;
    }

    private static List<UUID> sourceRevisionIds(TutorQuestionRow row) {
        // A set or group license cannot authorize a question whose own origin is missing.
        if (row.getSourceRevisionId() == null
                || (row.getGroupSourceRevisionId() == null
                        && (row.getGroupPublicJson() != null
                                || row.getGroupPrivateJson() != null))) {
            return List.of();
        }
        Set<UUID> revisions = new HashSet<>();
        if (row.getAttemptSourceRevisionId() != null) {
            revisions.add(row.getAttemptSourceRevisionId());
        }
        revisions.add(row.getSourceRevisionId());
        if (row.getGroupSourceRevisionId() != null) {
            revisions.add(row.getGroupSourceRevisionId());
        }
        return revisions.stream().sorted().toList();
    }

    private ArrayNode materials(JsonNode source) {
        ArrayNode result = json.createArrayNode();
        appendMaterials(result, source);
        return result;
    }

    private void appendMaterials(ArrayNode destination, JsonNode source) {
        if (!source.isArray()) {
            return;
        }
        for (JsonNode material : source) {
            ObjectNode node = destination.addObject();
            putNullable(node, "materialKey", text(material, "material_key"));
            putNullable(node, "materialType", text(material, "material_type"));
            node.put("position", material.path("position").asInt(0));
            node.set("body", withoutIdentifiers(material.path("body")));
        }
    }

    private ArrayNode references(JsonNode source) {
        ArrayNode result = json.createArrayNode();
        if (!source.isArray()) {
            return result;
        }
        for (JsonNode reference : source) {
            String key = reference.path("material_key").asText(null);
            if (!reference.path("material_key").isTextual() || key.isBlank()) {
                continue;
            }
            ObjectNode node = result.addObject();
            putNullable(node, "materialKey", key);
            JsonNode anchor = reference.path("anchor");
            putNullable(node, "anchor", anchor.textValue());
        }
        return result;
    }

    private JsonNode transcript(JsonNode source) {
        if (!source.isObject()) {
            return json.getNodeFactory().nullNode();
        }
        ObjectNode result = json.createObjectNode();
        putNullable(result, "speaker", text(source, "speaker"));
        putNullable(result, "text", text(source, "text"));
        return result;
    }

    private ArrayNode optionTranscripts(JsonNode source) {
        ArrayNode result = json.createArrayNode();
        if (!source.isArray()) {
            return result;
        }
        for (JsonNode transcript : source) {
            ObjectNode node = result.addObject();
            putNullable(node, "label", text(transcript, "label"));
            putNullable(node, "speaker", text(transcript, "speaker"));
            putNullable(node, "text", text(transcript, "text"));
        }
        return result;
    }

    private JsonNode withoutIdentifiers(JsonNode source) {
        if (source.isObject()) {
            ObjectNode copy = json.createObjectNode();
            source.fields()
                    .forEachRemaining(
                            entry -> {
                                if (!IDENTIFIER_FIELD_NAMES.contains(
                                        normalizeFieldName(entry.getKey()))) {
                                    copy.set(entry.getKey(), withoutIdentifiers(entry.getValue()));
                                }
                            });
            return copy;
        }
        if (source.isArray()) {
            ArrayNode copy = json.createArrayNode();
            source.forEach(item -> copy.add(withoutIdentifiers(item)));
            return copy;
        }
        return source.deepCopy();
    }

    private JsonNode readSnapshot(String snapshot) {
        try {
            return json.readTree(snapshot);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Malformed sealed attempt snapshot", exception);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String normalizeFieldName(String field) {
        return field == null ? "" : field.replace("_", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : UUID.fromString(value);
    }

    private static List<UUID> uuidList(JsonNode source) {
        if (!source.isArray()) {
            return List.of();
        }
        Set<UUID> ids = new HashSet<>();
        for (JsonNode value : source) {
            if (value.isTextual()) {
                ids.add(UUID.fromString(value.asText()));
            }
        }
        return ids.stream().sorted().toList();
    }

    private static void putNullable(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    private static void putNullable(ObjectNode node, String field, Integer value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }
}
