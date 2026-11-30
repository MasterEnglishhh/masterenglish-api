package com.masterenglish.api.modules.practice.service.impl;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.RevisionPublished;
import com.masterenglish.api.modules.practice.entity.GroupMaterial;
import com.masterenglish.api.modules.practice.entity.Question;
import com.masterenglish.api.modules.practice.entity.QuestionGroup;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionGroupRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Projects published QUESTION_GROUP revisions into question_groups and group_materials. */
@Component
public class QuestionGroupProjectionListener {

    private static final String QUESTION_GROUP = QuestionGroupSnapshotValidator.QUESTION_GROUP;

    private final QuestionGroupRepository questionGroups;
    private final GroupMaterialRepository groupMaterials;
    private final QuestionRepository questions;
    private final ObjectMapper mapper;
    private final ContentEvents contentEvents;
    private final StoredUnitValidator storedUnits;
    private final Clock clock;

    public QuestionGroupProjectionListener(
            QuestionGroupRepository questionGroups,
            GroupMaterialRepository groupMaterials,
            QuestionRepository questions,
            ObjectMapper mapper,
            ContentEvents contentEvents,
            StoredUnitValidator storedUnits,
            Clock clock) {
        this.questionGroups = questionGroups;
        this.groupMaterials = groupMaterials;
        this.questions = questions;
        this.mapper = mapper;
        this.contentEvents = contentEvents;
        this.storedUnits = storedUnits;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(RevisionPublished event) {
        if (!QUESTION_GROUP.equals(event.type())) {
            return;
        }
        JsonNode root = root(event.snapshot());
        JsonNode data = root.has("data") ? root.path("data") : root;

        UUID id = event.itemId();
        UUID revisionId = event.revisionId();
        String category = data.path("category").asText();
        Integer partNumber =
                data.hasNonNull("part_number") ? data.path("part_number").asInt() : null;
        String title = data.path("title").asText();
        String groupType = data.path("group_type").asText();
        var now = clock.instant();

        questionGroups
                .findById(id)
                .ifPresentOrElse(
                        g -> g.replaceWith(revisionId, category, partNumber, title, groupType, now),
                        () ->
                                questionGroups.save(
                                        new QuestionGroup(
                                                id,
                                                revisionId,
                                                category,
                                                partNumber,
                                                title,
                                                groupType,
                                                now)));

        groupMaterials.deleteByGroupId(id);
        groupMaterials.flush();

        JsonNode materialsNode = data.path("materials");
        if (materialsNode.isArray()) {
            List<GroupMaterial> materials = new ArrayList<>();
            for (JsonNode mat :
                    AuthoringContentAdapter.materials(
                            materialsNode, contentEvents::describeMedia)) {
                String key = mat.path("material_key").asText();
                String matType = mat.path("material_type").asText();
                String visibility = mat.path("visibility").asText();
                String usageRole =
                        "TRANSCRIPT".equals(matType)
                                ? "TRANSCRIPT"
                                : ("AFTER_SUBMIT".equals(visibility) ? "EXPLANATION" : "STIMULUS");
                UUID mediaId =
                        mat.hasNonNull("media_asset_id")
                                ? UUID.fromString(mat.path("media_asset_id").asText())
                                : null;
                materials.add(
                        new GroupMaterial(
                                UUID.nameUUIDFromBytes((id + ":gmat:" + key).getBytes(UTF_8)),
                                id,
                                mat.path("position").asInt(),
                                key,
                                matType,
                                usageRole,
                                mediaId,
                                mat.path("body").toString()));
            }
            groupMaterials.saveAll(materials);
            groupMaterials.flush();
        }

        if (data.hasNonNull("children") && data.path("children").isArray()) {
            // Free every current position and blank_key before children claim them again, so the
            // partial unique indexes on current members never see a stale slot.
            for (Question current :
                    questions.findByGroupIdAndInCurrentGroupTrueOrderByGroupPositionAsc(id)) {
                current.retireFromGroup();
            }
            questions.flush();
            for (JsonNode child : data.path("children")) {
                UUID qId = UUID.fromString(child.path("question_id").asText());
                int pos = child.path("position").asInt();
                String blankKey =
                        child.hasNonNull("blank_key") ? child.path("blank_key").asText() : null;
                Question question = questions.findByIdForUpdate(qId).orElseThrow();
                if ("TOEIC".equals(category)
                        && !Objects.equals(question.getPartNumber(), partNumber)) {
                    // Checked before the flush: a wrong Part would otherwise trip questions_c13 as
                    // a 500.
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            "Câu con không cùng Part với nhóm (V-14): " + qId);
                }
                question.assignGroup(id, pos, blankKey);
                questions.save(question);
            }
            questions.flush();
            if ("TOEIC".equals(category)) {
                List<String> violations =
                        storedUnits.violations(
                                questionGroups.findById(id).orElseThrow(),
                                questions.findByGroupIdAndInCurrentGroupTrueOrderByGroupPositionAsc(
                                        id));
                if (!violations.isEmpty()) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            "Nhóm câu hỏi TOEIC không đạt luật tạo đề: " + violations);
                }
            }
        }
    }

    private JsonNode root(String snapshot) {
        try {
            return mapper.readTree(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(
                    "Published question group snapshot is not valid JSON.", ex);
        }
    }
}
