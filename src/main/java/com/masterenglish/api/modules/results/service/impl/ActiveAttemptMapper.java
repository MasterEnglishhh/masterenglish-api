package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.GroupResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.MaterialResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.QuestionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SavedAnswerResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SourceResponse;
import com.masterenglish.api.modules.results.dto.response.RefResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.SavedAnswerRow;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Maps public R1–R5 projections to {@link ActiveAttemptResponse} (brief T3 §3.M6). */
final class ActiveAttemptMapper {

    private static final SavedAnswerResponse EMPTY_SAVED_ANSWER = new SavedAnswerResponse(null, 0);
    private static final int TEMPLATE_CACHE_MAX_ENTRIES = 1024;
    private static final BoundedTemplateCache<String, ParsedGroupPublic> GROUP_PUBLIC_CACHE =
            new BoundedTemplateCache<>(TEMPLATE_CACHE_MAX_ENTRIES);
    private static final BoundedTemplateCache<String, List<MaterialTemplate>> GROUP_PRIVATE_CACHE =
            new BoundedTemplateCache<>(TEMPLATE_CACHE_MAX_ENTRIES);
    private static final BoundedTemplateCache<String, ParsedQuestionPublic> QUESTION_PUBLIC_CACHE =
            new BoundedTemplateCache<>(TEMPLATE_CACHE_MAX_ENTRIES);

    record MaterialTemplate(
            String materialKey,
            String materialType,
            int position,
            UUID mediaAssetId,
            JsonNode body) {}

    record ParsedGroupPublic(
            String groupType,
            String title,
            Integer speakerCount,
            List<MaterialTemplate> materials) {}

    record ParsedQuestionPublic(
            String questionKind,
            String optionDisplay,
            String prompt,
            String blankKey,
            String insertSentence,
            List<RefResponse> refs,
            List<MaterialTemplate> materials) {}

    private ActiveAttemptMapper() {}

    static List<UUID> sourceMistakeIds(String type, String config, JsonMapper mapper) {
        if (!"MISTAKES".equals(type)) return List.of();
        List<UUID> ids = new ArrayList<>();
        for (JsonNode id : mapper.readTree(config).path("mistakeIds"))
            ids.add(UUID.fromString(id.asText()));
        return List.copyOf(ids);
    }

    static ActiveAttemptResponse map(
            AttemptHeaderRow header,
            List<PublicGroupRow> groupRows,
            List<PublicQuestionRow> questionRows,
            List<PublicOptionRow> optionRows,
            List<SavedAnswerRow> answerRows,
            JsonMapper jsonMapper) {
        UUID attemptId = header.getId();
        String mediaUrlPrefix = SnapshotBuilder.mediaUrlPrefix(attemptId);

        List<UUID> topicIds =
                resolveSourceTopics(
                        header.getSourceType(), header.getSourceTopicId(), header.getTopicIds());
        SourceResponse source =
                new SourceResponse(
                        header.getSourceType(),
                        header.getSourceSetId(),
                        topicIds,
                        sourceMistakeIds(
                                header.getSourceType(), header.getSourceConfigJson(), jsonMapper));

        List<GroupResponse> groups = new ArrayList<>(groupRows.size());
        for (PublicGroupRow row : groupRows) {
            ParsedGroupPublic parsed = parseGroupPublic(row.getPublicJson(), jsonMapper);
            List<MaterialResponse> materials =
                    toMaterialResponses(mediaUrlPrefix, parsed.materials());
            groups.add(
                    new GroupResponse(
                            row.getId(),
                            row.getOrdinal(),
                            row.getPartNumber(),
                            parsed.groupType(),
                            parsed.title(),
                            parsed.speakerCount(),
                            materials));
        }

        Map<UUID, List<OptionResponse>> optionsBySnapshot = HashMap.newHashMap(questionRows.size());
        for (PublicOptionRow row : optionRows) {
            optionsBySnapshot
                    .computeIfAbsent(row.getSnapshotId(), k -> new ArrayList<>(4))
                    .add(new OptionResponse(row.getId(), row.getLabel(), row.getBody()));
        }

        Map<UUID, SavedAnswerResponse> answerBySnapshot = HashMap.newHashMap(answerRows.size());
        for (SavedAnswerRow row : answerRows) {
            answerBySnapshot.put(
                    row.getSnapshotId(),
                    new SavedAnswerResponse(row.getSelectedOptionId(), row.getVersion()));
        }

        List<QuestionResponse> questions = new ArrayList<>(questionRows.size());
        Map<UUID, SavedAnswerResponse> orderedSavedAnswers =
                LinkedHashMap.newLinkedHashMap(questionRows.size());
        for (PublicQuestionRow row : questionRows) {
            ParsedQuestionPublic parsed = parseQuestionPublic(row.getQuestionJson(), jsonMapper);
            List<MaterialResponse> materials =
                    toMaterialResponses(mediaUrlPrefix, parsed.materials());
            List<OptionResponse> opts = optionsBySnapshot.getOrDefault(row.getId(), List.of());

            questions.add(
                    new QuestionResponse(
                            row.getId(),
                            row.getPosition(),
                            row.getDisplayNumber(),
                            row.getGroupSnapshotId(),
                            row.getPartNumber(),
                            parsed.questionKind(),
                            parsed.optionDisplay(),
                            parsed.prompt(),
                            parsed.blankKey(),
                            parsed.insertSentence(),
                            parsed.refs(),
                            materials,
                            opts));
            orderedSavedAnswers.put(
                    row.getId(), answerBySnapshot.getOrDefault(row.getId(), EMPTY_SAVED_ANSWER));
        }

        return new ActiveAttemptResponse(
                attemptId,
                header.getCategory(),
                header.getAttemptMode(),
                header.getStatus(),
                source,
                header.getTotalCount(),
                header.getStartedAt(),
                header.getLastActiveAt(),
                header.getDeadlineAt(),
                groups,
                questions,
                orderedSavedAnswers);
    }

    static ParsedGroupPublic parseGroupPublic(String publicJson, JsonMapper jsonMapper) {
        return GROUP_PUBLIC_CACHE.getOrCompute(
                publicJson,
                json -> {
                    JsonNode node = readTree(jsonMapper, json);
                    return new ParsedGroupPublic(
                            textOrNull(node, "group_type"),
                            textOrNull(node, "title"),
                            intOrNull(node, "speaker_count"),
                            parseMaterialTemplates(node.path("materials"), jsonMapper));
                });
    }

    static List<MaterialTemplate> parseGroupPrivateMaterials(
            String privateJson, JsonMapper jsonMapper) {
        if (privateJson == null) {
            return List.of();
        }
        return GROUP_PRIVATE_CACHE.getOrCompute(
                privateJson,
                json -> {
                    JsonNode node = readTree(jsonMapper, json);
                    return parseMaterialTemplates(node.path("materials"), jsonMapper);
                });
    }

    static ParsedQuestionPublic parseQuestionPublic(String questionJson, JsonMapper jsonMapper) {
        return QUESTION_PUBLIC_CACHE.getOrCompute(
                questionJson,
                json -> {
                    JsonNode node = readTree(jsonMapper, json);
                    return new ParsedQuestionPublic(
                            textOrNull(node, "question_kind"),
                            textOrNull(node, "option_display"),
                            textOrNull(node, "prompt"),
                            textOrNull(node, "blank_key"),
                            textOrNull(node, "insert_sentence"),
                            List.copyOf(mapRefs(node.path("refs"))),
                            parseMaterialTemplates(node.path("materials"), jsonMapper));
                });
    }

    static List<MaterialResponse> toMaterialResponses(
            String mediaUrlPrefix, List<MaterialTemplate> templates) {
        if (templates.isEmpty()) {
            return List.of();
        }
        List<MaterialResponse> out = new ArrayList<>(templates.size());
        for (MaterialTemplate mat : templates) {
            String mediaUrl =
                    mat.mediaAssetId() != null ? mediaUrlPrefix + mat.mediaAssetId() : null;
            out.add(
                    new MaterialResponse(
                            mat.materialKey(),
                            mat.materialType(),
                            mat.position(),
                            mediaUrl,
                            mat.body()));
        }
        return out;
    }

    private static List<MaterialTemplate> parseMaterialTemplates(
            JsonNode matsNode, JsonMapper mapper) {
        if (!matsNode.isArray() || matsNode.isEmpty()) {
            return List.of();
        }
        List<MaterialTemplate> out = new ArrayList<>(matsNode.size());
        for (JsonNode m : matsNode) {
            String key = textOrNull(m, "material_key");
            String type = textOrNull(m, "material_type");
            int position = m.path("position").asInt(0);
            String mediaIdStr = textOrNull(m, "media_asset_id");
            UUID mediaAssetId = mediaIdStr != null ? UUID.fromString(mediaIdStr) : null;
            out.add(
                    new MaterialTemplate(
                            key, type, position, mediaAssetId, toBody(mapper, m.path("body"))));
        }
        return List.copyOf(out);
    }

    static List<UUID> resolveSourceTopics(
            String sourceType, UUID sourceTopicId, UUID[] rawTopicIds) {
        if ("GRAMMAR_TOPIC".equals(sourceType) && sourceTopicId != null) {
            return List.of(sourceTopicId);
        }
        if (rawTopicIds == null || rawTopicIds.length == 0) {
            return List.of();
        }
        return Arrays.asList(rawTopicIds);
    }

    static List<RefResponse> mapRefs(JsonNode refsNode) {
        if (!refsNode.isArray() || refsNode.isEmpty()) {
            return List.of();
        }
        List<RefResponse> out = new ArrayList<>(refsNode.size());
        for (JsonNode ref : refsNode) {
            String key = textOrNull(ref, "material_key");
            String anchor = textOrNull(ref, "anchor");
            out.add(new RefResponse(key, anchor));
        }
        return out;
    }

    static List<MaterialResponse> mapMaterials(
            String mediaUrlPrefix, JsonNode matsNode, JsonMapper mapper) {
        if (!matsNode.isArray() || matsNode.isEmpty()) {
            return List.of();
        }
        List<MaterialResponse> out = new ArrayList<>(matsNode.size());
        for (JsonNode m : matsNode) {
            String key = textOrNull(m, "material_key");
            String type = textOrNull(m, "material_type");
            int position = m.path("position").asInt(0);
            String mediaIdStr = textOrNull(m, "media_asset_id");
            String mediaUrl =
                    mediaIdStr != null ? mediaUrlPrefix + UUID.fromString(mediaIdStr) : null;
            out.add(
                    new MaterialResponse(
                            key, type, position, mediaUrl, toBody(mapper, m.path("body"))));
        }
        return out;
    }

    static JsonNode toBody(JsonMapper mapper, JsonNode body) {
        return body.isObject() ? body : mapper.createObjectNode();
    }

    static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && !value.isNull() ? value.asString() : null;
    }

    static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && !value.isNull() ? value.asInt() : null;
    }

    static JsonNode readTree(JsonMapper mapper, String json) {
        try {
            return mapper.readTree(json);
        } catch (JacksonException e) {
            throw new IllegalStateException("Malformed snapshot JSON", e);
        }
    }
}
