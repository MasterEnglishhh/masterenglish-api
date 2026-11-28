package com.masterenglish.api.modules.practice.service.impl;

import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.SnapshotValidationRequested;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Validates QUESTION_GROUP snapshots before CMS publication. */
@Component
public class QuestionGroupSnapshotValidator {

    static final String QUESTION_GROUP = "QUESTION_GROUP";

    private static final Set<String> FIELDS =
            Set.of("category", "part_number", "group_type", "title", "materials", "children");
    private static final Map<Integer, String> TOEIC_GROUP_TYPES =
            Map.of(
                    3, "CONVERSATION",
                    4, "TALK",
                    6, "TEXT_COMPLETION",
                    7, "PASSAGE");
    private static final Set<String> M08_MATERIAL_FIELDS =
            Set.of(
                    "id",
                    "position",
                    "document_key",
                    "material_type",
                    "usage_role",
                    "media_id",
                    "body");
    private static final Set<String> CHILD_FIELDS =
            Set.of("question_id", "revision_id", "position", "blank_key");
    private static final Pattern BLANK_PATTERN = Pattern.compile("\\{\\{blank:([^}]+)\\}\\}");

    private final ContentEvents contentEvents;
    private final SourceIntegrityValidator integrityValidator;

    public QuestionGroupSnapshotValidator(
            ContentEvents contentEvents, SourceIntegrityValidator integrityValidator) {
        this.contentEvents = contentEvents;
        this.integrityValidator = integrityValidator;
    }

    @EventListener
    void on(SnapshotValidationRequested event) {
        if (!QUESTION_GROUP.equals(event.type())) {
            return;
        }
        validate(event.itemId(), event.data());
        event.reply().complete(null);
    }

    public void validate(UUID groupId, JsonNode data) {
        if (data == null || !data.isObject()) {
            throw fail("Snapshot nhóm câu hỏi phải là một object JSON.");
        }
        rejectUnknown(data, FIELDS, "question group field");

        String category = text(data, "category");
        if (category == null || !Set.of("TOEIC", "GRAMMAR", "VOCABULARY").contains(category)) {
            throw fail("category phải là TOEIC, GRAMMAR hoặc VOCABULARY.");
        }

        Integer partNumber = null;
        String expectedType;
        if ("TOEIC".equals(category)) {
            JsonNode partNode = data.path("part_number");
            if (!partNode.isInt() || !TOEIC_GROUP_TYPES.containsKey(partNode.asInt())) {
                throw fail("part_number cho TOEIC QUESTION_GROUP phải thuộc {3, 4, 6, 7}.");
            }
            partNumber = partNode.asInt();
            expectedType = TOEIC_GROUP_TYPES.get(partNumber);
        } else {
            requireAbsentOrNull(
                    data, "part_number", "part_number phải là null với " + category + ".");
            expectedType = "GENERAL";
        }

        requireText(data, "group_type", "group_type là bắt buộc.");
        String groupType = text(data, "group_type");
        if (!expectedType.equals(groupType)) {
            throw fail("group_type phải là " + expectedType + ".");
        }

        plainText(data, "title", 200);

        JsonNode materialsNode = data.path("materials");
        if (data.has("children") || isM08Materials(materialsNode)) {
            String stimulusBody = validateM08Materials(materialsNode, category, partNumber);
            validateM08Children(data.path("children"), category, partNumber, stimulusBody);
            return;
        }

        if (!materialsNode.isArray() || materialsNode.isEmpty()) {
            throw fail("QUESTION_GROUP phải có ít nhất 1 material.");
        }
        ParsedMaterials parsed =
                parseAndValidateMaterials(materialsNode, contentEvents, "materials");

        RawGroup rawGroup =
                new RawGroup(
                        groupId,
                        UUID.randomUUID(),
                        category,
                        partNumber,
                        groupType,
                        text(data, "title"),
                        true,
                        parsed.materials());
        List<String> violations =
                integrityValidator.validateGroupMaterialsOnly(rawGroup, parsed.media());
        if (!violations.isEmpty()) {
            throw fail("Nhóm câu hỏi vi phạm quy tắc toàn vẹn: " + violations);
        }
    }

    private static boolean isM08Materials(JsonNode materials) {
        if (!materials.isArray()) {
            return false;
        }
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

    private String validateM08Materials(JsonNode materials, String category, Integer partNumber) {
        if (!materials.isArray() || materials.isEmpty() || materials.size() > 10) {
            throw fail("materials phải là mảng từ 1 đến 10 phần tử.");
        }
        Set<Integer> positions = new HashSet<>();
        Set<String> documentKeys = new HashSet<>();
        boolean hasStimulusAudio = false;
        String stimulusText = null;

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
            if (!Set.of("TEXT", "IMAGE", "AUDIO").contains(type)) {
                throw fail("material_type chỉ nhận TEXT, IMAGE hoặc AUDIO.");
            }
            String role = mat.hasNonNull("usage_role") ? text(mat, "usage_role") : "STIMULUS";
            if (!Set.of("STIMULUS", "TRANSCRIPT", "EXPLANATION").contains(role)) {
                throw fail("usage_role chỉ nhận STIMULUS, TRANSCRIPT hoặc EXPLANATION.");
            }
            if ("AUDIO".equals(type) && "STIMULUS".equals(role)) {
                hasStimulusAudio = true;
            }
            if ("TEXT".equals(type)) {
                if (mat.hasNonNull("media_id")) {
                    throw fail("material TEXT không được chứa media_id.");
                }
                plainText(mat, "body", 50000);
                if ("STIMULUS".equals(role)) {
                    stimulusText = text(mat, "body");
                }
            } else {
                if (mat.hasNonNull("body")) {
                    throw fail("material IMAGE/AUDIO không được chứa body.");
                }
                uuid(mat.path("media_id"), "material.media_id phải là UUID.");
            }
            if (mat.hasNonNull("document_key")) {
                String docKey = text(mat, "document_key");
                if (docKey == null || docKey.isBlank() || docKey.length() > 80) {
                    throw fail("document_key không được trống hoặc vượt quá 80 ký tự.");
                }
                documentKeys.add(docKey);
            }
        }

        if ("TOEIC".equals(category)) {
            if ((partNumber == 3 || partNumber == 4) && !hasStimulusAudio) {
                throw fail(
                        "TOEIC Part " + partNumber + " yêu cầu học liệu AUDIO vai trò STIMULUS.");
            }
            if (partNumber == 6 && stimulusText == null) {
                throw fail("TOEIC Part 6 yêu cầu học liệu TEXT vai trò STIMULUS.");
            }
            if (partNumber == 7 && (documentKeys.isEmpty() || documentKeys.size() > 3)) {
                throw fail("TOEIC Part 7 yêu cầu từ 1 đến 3 document_key phân biệt.");
            }
        }
        return stimulusText;
    }

    private void validateM08Children(
            JsonNode children, String category, Integer partNumber, String stimulusBody) {
        if (!children.isArray()) {
            throw fail("children phải là mảng.");
        }
        int count = children.size();
        if ("TOEIC".equals(category)) {
            if ((partNumber == 3 || partNumber == 4) && count != 3) {
                throw fail("TOEIC Part " + partNumber + " yêu cầu đúng 3 câu hỏi.");
            }
            if (partNumber == 6 && count != 4) {
                throw fail("TOEIC Part 6 yêu cầu đúng 4 câu hỏi.");
            }
            if (partNumber == 7 && (count < 2 || count > 5)) {
                throw fail("TOEIC Part 7 yêu cầu từ 2 đến 5 câu hỏi.");
            }
        } else {
            if (count < 1 || count > 10) {
                throw fail("Nhóm câu hỏi yêu cầu từ 1 đến 10 câu con.");
            }
        }

        Set<UUID> questionIds = new HashSet<>();
        Set<Integer> positions = new HashSet<>();
        Set<String> blankKeys = new HashSet<>();

        for (JsonNode child : children) {
            if (!child.isObject()) {
                throw fail("Mỗi child question phải là object.");
            }
            rejectUnknown(child, CHILD_FIELDS, "child field");
            UUID qId = uuid(child.path("question_id"), "child.question_id phải là UUID.");
            if (!questionIds.add(qId)) {
                throw fail("child.question_id không được trùng nhau: " + qId);
            }
            if (child.hasNonNull("revision_id")) {
                uuid(child.path("revision_id"), "child.revision_id phải là UUID.");
            }
            JsonNode posNode = child.path("position");
            if (!posNode.isInt() || posNode.asInt() < 1 || !positions.add(posNode.asInt())) {
                throw fail("child.position phải là số nguyên dương duy nhất.");
            }
            if ("TOEIC".equals(category) && partNumber == 6) {
                requireText(child, "blank_key", "blank_key là bắt buộc trong TOEIC Part 6.");
                String bKey = text(child, "blank_key");
                if (!blankKeys.add(bKey)) {
                    throw fail("blank_key bị trùng: " + bKey);
                }
            } else {
                if (child.hasNonNull("blank_key")) {
                    throw fail("blank_key chỉ áp dụng cho TOEIC Part 6.");
                }
            }
        }

        if ("TOEIC".equals(category) && partNumber == 6 && stimulusBody != null) {
            Set<String> markersInText = new HashSet<>();
            Matcher matcher = BLANK_PATTERN.matcher(stimulusBody);
            while (matcher.find()) {
                String marker = matcher.group(1).trim();
                if (!markersInText.add(marker)) {
                    throw fail("Marker {{blank:" + marker + "}} xuất hiện nhiều hơn 1 lần.");
                }
            }
            if (!markersInText.equals(blankKeys)) {
                throw fail(
                        "Tập vị trí trống {{blank:<key>}} phải khớp chính xác với blank_key của các câu hỏi con.");
            }
        }
    }
}
