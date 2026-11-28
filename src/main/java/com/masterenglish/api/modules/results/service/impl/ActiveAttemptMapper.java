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

    private ActiveAttemptMapper() {}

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
                new SourceResponse(header.getSourceType(), header.getSourceSetId(), topicIds);

        List<GroupResponse> groups = new ArrayList<>(groupRows.size());
        for (PublicGroupRow row : groupRows) {
            JsonNode json = readTree(jsonMapper, row.getPublicJson());
            String groupType = textOrNull(json, "group_type");
            String title = textOrNull(json, "title");
            Integer speakerCount = intOrNull(json, "speaker_count");
            List<MaterialResponse> materials =
                    mapMaterials(mediaUrlPrefix, json.path("materials"), jsonMapper);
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
            JsonNode json = readTree(jsonMapper, row.getQuestionJson());
            String questionKind = textOrNull(json, "question_kind");
            String optionDisplay = textOrNull(json, "option_display");
            String prompt = textOrNull(json, "prompt");
            String blankKey = textOrNull(json, "blank_key");
            String insertSentence = textOrNull(json, "insert_sentence");
            List<RefResponse> refs = mapRefs(json.path("refs"));
            List<MaterialResponse> materials =
                    mapMaterials(mediaUrlPrefix, json.path("materials"), jsonMapper);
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
