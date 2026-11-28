package com.masterenglish.api.modules.practice.service.impl;

import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.SnapshotValidationRequested;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Validates QUESTION_GROUP snapshots before CMS publication. */
@Component
public class QuestionGroupSnapshotValidator {

    static final String QUESTION_GROUP = "QUESTION_GROUP";

    private static final Set<String> FIELDS =
            Set.of("category", "part_number", "group_type", "title", "materials");
    private static final Map<Integer, String> TOEIC_GROUP_TYPES =
            Map.of(
                    3, "CONVERSATION",
                    4, "TALK",
                    6, "TEXT_COMPLETION",
                    7, "PASSAGE");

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

    private void validate(UUID groupId, JsonNode data) {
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
}
