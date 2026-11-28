package com.masterenglish.api.modules.practice.service.impl;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ContentEvents.RevisionPublished;
import com.masterenglish.api.modules.practice.entity.GroupMaterial;
import com.masterenglish.api.modules.practice.entity.QuestionGroup;
import com.masterenglish.api.modules.practice.repository.GroupMaterialRepository;
import com.masterenglish.api.modules.practice.repository.QuestionGroupRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Projects published QUESTION_GROUP revisions into question_groups and group_materials. */
@Component
public class QuestionGroupProjectionListener {

    private final QuestionGroupRepository groups;
    private final GroupMaterialRepository groupMaterials;
    private final ObjectMapper mapper;
    private final Clock clock;

    public QuestionGroupProjectionListener(
            QuestionGroupRepository groups,
            GroupMaterialRepository groupMaterials,
            ObjectMapper mapper,
            Clock clock) {
        this.groups = groups;
        this.groupMaterials = groupMaterials;
        this.mapper = mapper;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(RevisionPublished event) {
        if (!QuestionGroupSnapshotValidator.QUESTION_GROUP.equals(event.type())) {
            return;
        }
        JsonNode root = root(event.snapshot());
        JsonNode data = root.has("data") ? root.path("data") : root;
        UUID id = event.itemId();
        UUID revisionId = event.revisionId();
        String category = data.path("category").asText();
        Short partNumber =
                data.hasNonNull("part_number") ? (short) data.path("part_number").asInt() : null;
        String title = data.path("title").asText();
        String groupType = data.path("group_type").asText();
        var now = clock.instant();

        groups.findById(id)
                .ifPresentOrElse(
                        g -> g.replaceWith(revisionId, category, partNumber, title, groupType, now),
                        () ->
                                groups.save(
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
        List<GroupMaterial> mats = new ArrayList<>();
        for (JsonNode m : data.path("materials")) {
            String key = m.path("material_key").asText();
            String matType = m.path("material_type").asText();
            String visibility = m.path("visibility").asText();
            String usageRole =
                    "TRANSCRIPT".equals(matType)
                            ? "TRANSCRIPT"
                            : ("AFTER_SUBMIT".equals(visibility) ? "EXPLANATION" : "STIMULUS");
            UUID mediaId =
                    m.hasNonNull("media_asset_id")
                            ? UUID.fromString(m.path("media_asset_id").asText())
                            : null;
            mats.add(
                    new GroupMaterial(
                            UUID.nameUUIDFromBytes((id + ":gmat:" + key).getBytes(UTF_8)),
                            id,
                            (short) m.path("position").asInt(),
                            key,
                            matType,
                            usageRole,
                            mediaId,
                            m.path("body").toString()));
        }
        groupMaterials.saveAll(mats);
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
