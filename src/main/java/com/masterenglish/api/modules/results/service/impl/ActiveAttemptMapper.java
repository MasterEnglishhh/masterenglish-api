package com.masterenglish.api.modules.results.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Maps public R1–R5 projections to {@link ActiveAttemptResponse} (brief T3 §3.M6). */
final class ActiveAttemptMapper {

    private ActiveAttemptMapper() {}

    static ActiveAttemptResponse map(
            AttemptHeaderRow header,
            List<PublicGroupRow> groupRows,
            List<PublicQuestionRow> questionRows,
            List<PublicOptionRow> optionRows,
            List<SavedAnswerRow> answerRows,
            ObjectMapper objectMapper) {
        UUID attemptId = header.getId();

        List<UUID> topicIds =
                resolveSourceTopics(
                        header.getSourceType(), header.getSourceTopicId(), header.getTopicIds());
        SourceResponse source =
                new SourceResponse(header.getSourceType(), header.getSourceSetId(), topicIds);

        List<GroupResponse> groups = new ArrayList<>(groupRows.size());
        for (PublicGroupRow row : groupRows) {
            JsonNode json = readTree(objectMapper, row.getPublicJson());
            String groupType = textOrNull(json, "group_type");
            String title = textOrNull(json, "title");
            Integer speakerCount =
                    json.hasNonNull("speaker_count") ? json.get("speaker_count").asInt() : null;
            List<MaterialResponse> materials =
                    mapMaterials(attemptId, json.path("materials"), objectMapper);
            groups.add(
                    new GroupResponse(
                            row.getId(),
                            row.getOrdinal(),
                            row.getPartNumber(),
                            groupType,
                            title,
                            speakerCount,
                            materials));
        }

        Map<UUID, List<OptionResponse>> optionsBySnapshot = new LinkedHashMap<>();
        for (PublicOptionRow row : optionRows) {
            optionsBySnapshot
                    .computeIfAbsent(row.getSnapshotId(), k -> new ArrayList<>())
                    .add(new OptionResponse(row.getId(), row.getLabel(), row.getBody()));
        }

        Map<UUID, SavedAnswerResponse> answerBySnapshot = new LinkedHashMap<>();
        for (SavedAnswerRow row : answerRows) {
            answerBySnapshot.put(
                    row.getSnapshotId(),
                    new SavedAnswerResponse(row.getSelectedOptionId(), row.getVersion()));
        }

        List<QuestionResponse> questions = new ArrayList<>(questionRows.size());
        Map<UUID, SavedAnswerResponse> orderedSavedAnswers = new LinkedHashMap<>();
        for (PublicQuestionRow row : questionRows) {
            JsonNode json = readTree(objectMapper, row.getQuestionJson());
            String questionKind = textOrNull(json, "question_kind");
            String optionDisplay = textOrNull(json, "option_display");
            String prompt = textOrNull(json, "prompt");
            String blankKey = textOrNull(json, "blank_key");
            String insertSentence = textOrNull(json, "insert_sentence");
            List<RefResponse> refs = mapRefs(json.path("refs"));
            List<MaterialResponse> materials =
                    mapMaterials(attemptId, json.path("materials"), objectMapper);
            List<OptionResponse> opts = optionsBySnapshot.getOrDefault(row.getId(), List.of());

            questions.add(
                    new QuestionResponse(
                            row.getId(),
                            row.getPosition(),
                            row.getDisplayNumber(),
                            row.getGroupSnapshotId(),
                            row.getPartNumber(),
                            questionKind,
                            optionDisplay,
                            prompt,
                            blankKey,
                            insertSentence,
                            refs,
                            materials,
                            opts));
            orderedSavedAnswers.put(
                    row.getId(),
                    answerBySnapshot.getOrDefault(row.getId(), new SavedAnswerResponse(null, 0)));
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
            UUID attemptId, JsonNode matsNode, ObjectMapper mapper) {
        if (!matsNode.isArray() || matsNode.isEmpty()) {
            return List.of();
        }
        List<MaterialResponse> out = new ArrayList<>(matsNode.size());
        for (JsonNode m : matsNode) {
            String key = textOrNull(m, "material_key");
            String type = textOrNull(m, "material_type");
            int position = m.path("position").asInt();
            String mediaIdStr = textOrNull(m, "media_asset_id");
            String mediaUrl =
                    mediaIdStr != null
                            ? SnapshotBuilder.mediaUrl(attemptId, UUID.fromString(mediaIdStr))
                            : null;
            out.add(
                    new MaterialResponse(
                            key, type, position, mediaUrl, toBody(mapper, m.path("body"))));
        }
        return out;
    }

    static Map<String, Object> toBody(ObjectMapper mapper, JsonNode body) {
        return body.isObject()
                ? mapper.convertValue(body, new TypeReference<LinkedHashMap<String, Object>>() {})
                : Map.of();
    }

    static String textOrNull(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    static JsonNode readTree(ObjectMapper mapper, String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed snapshot JSON", e);
        }
    }
}
