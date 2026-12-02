package com.masterenglish.api.modules.practice.service.impl;

import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.modules.practice.entity.GroupMaterial;
import com.masterenglish.api.modules.practice.entity.Question;
import com.masterenglish.api.modules.practice.entity.QuestionGroup;
import com.masterenglish.api.modules.practice.entity.QuestionMaterial;
import com.masterenglish.api.modules.practice.entity.QuestionOption;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionOptionRepository;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Checks a unit as it is stored (a group with its current children, or one standalone question)
 * against the same rules the seal uses, so a publication cannot store a unit that cannot be
 * practised.
 */
@Component
final class StoredUnitValidator {

    private final QuestionOptionRepository questionOptions;
    private final QuestionMaterialRepository questionMaterials;
    private final GroupMaterialRepository groupMaterials;
    private final ContentEvents contentEvents;
    private final SourceIntegrityValidator integrityValidator;
    private final ObjectMapper mapper;

    StoredUnitValidator(
            QuestionOptionRepository questionOptions,
            QuestionMaterialRepository questionMaterials,
            GroupMaterialRepository groupMaterials,
            ContentEvents contentEvents,
            SourceIntegrityValidator integrityValidator,
            ObjectMapper mapper) {
        this.questionOptions = questionOptions;
        this.questionMaterials = questionMaterials;
        this.groupMaterials = groupMaterials;
        this.contentEvents = contentEvents;
        this.integrityValidator = integrityValidator;
        this.mapper = mapper;
    }

    /** Rule codes violated by the unit; empty when it can be practised as stored. */
    List<String> violations(QuestionGroup group, List<Question> unitQuestions) {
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
        return integrityValidator.validateUnit(unit, media);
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
}
