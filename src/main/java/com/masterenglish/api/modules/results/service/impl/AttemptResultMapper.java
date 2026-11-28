package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.MaterialResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SourceResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.AnswerResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.GroupResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.OptionTranscriptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.PromptTranscriptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.QuestionResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.ReviewResponse;
import com.masterenglish.api.modules.results.dto.response.PartBreakdownResultResponse;
import com.masterenglish.api.modules.results.dto.response.ResultSummaryResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PartBreakdownRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultAnswerRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultQuestionRow;
import com.masterenglish.api.modules.results.service.GradingOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Maps grading outcomes and Q1–Q5 result projections to response DTOs (T4 §3.M4–M6). */
final class AttemptResultMapper {

    private AttemptResultMapper() {}

    static ResultSummaryResponse toSummary(GradingOutcome outcome) {
        List<PartBreakdownResultResponse> parts =
                outcome.parts().stream()
                        .map(
                                p ->
                                        PartBreakdownResultResponse.of(
                                                p.partNumber(),
                                                p.total(),
                                                p.correct(),
                                                p.answered()))
                        .toList();
        return ResultSummaryResponse.of(
                outcome.totalCount(),
                outcome.correctCount(),
                outcome.answeredCount(),
                AttemptGradingEngine.percent(outcome.correctCount(), outcome.totalCount()),
                outcome.listeningCorrect(),
                outcome.readingCorrect(),
                parts,
                outcome.submittedAt(),
                outcome.effectiveFinishedAt(),
                outcome.reason().name(),
                outcome.durationSeconds());
    }

    static ResultSummaryResponse toSummary(
            ResultHeaderRow header, List<PartBreakdownRow> partRows) {
        int correct = header.getCorrectCount() != null ? header.getCorrectCount() : 0;
        int answered = header.getAnsweredCount() != null ? header.getAnsweredCount() : 0;
        int duration = header.getDurationSeconds() != null ? header.getDurationSeconds() : 0;
        List<PartBreakdownResultResponse> parts =
                "TOEIC".equals(header.getCategory())
                        ? partRows.stream()
                                .map(
                                        r ->
                                                PartBreakdownResultResponse.of(
                                                        r.getPartNumber(),
                                                        (int) r.getTotalCount(),
                                                        (int) r.getCorrectCount(),
                                                        (int) r.getAnsweredCount()))
                                .toList()
                        : List.of();
        return ResultSummaryResponse.of(
                header.getTotalCount(),
                correct,
                answered,
                AttemptGradingEngine.percent(correct, header.getTotalCount()),
                header.getListeningCorrect(),
                header.getReadingCorrect(),
                parts,
                header.getSubmittedAt(),
                header.getEffectiveFinishedAt(),
                header.getSubmitReason(),
                duration);
    }

    static AttemptResultResponse map(
            ResultHeaderRow header,
            List<ResultGroupRow> groupRows,
            List<ResultQuestionRow> questionRows,
            List<ResultOptionRow> optionRows,
            List<ResultAnswerRow> answerRows,
            JsonMapper jsonMapper) {
        UUID attemptId = header.getId();
        String mediaUrlPrefix = SnapshotBuilder.mediaUrlPrefix(attemptId);
        List<UUID> topicIds =
                ActiveAttemptMapper.resolveSourceTopics(
                        header.getSourceType(), header.getSourceTopicId(), header.getTopicIds());
        SourceResponse source =
                new SourceResponse(header.getSourceType(), header.getSourceSetId(), topicIds);

        List<GroupResultResponse> groups = new ArrayList<>(groupRows.size());
        for (ResultGroupRow row : groupRows) {
            JsonNode pub = ActiveAttemptMapper.readTree(jsonMapper, row.getPublicJson());
            List<MaterialResponse> pubMaterials =
                    ActiveAttemptMapper.mapMaterials(
                            mediaUrlPrefix, pub.path("materials"), jsonMapper);
            List<MaterialResponse> reviewMaterials = List.of();
            if (row.getPrivateJson() != null) {
                JsonNode priv = ActiveAttemptMapper.readTree(jsonMapper, row.getPrivateJson());
                reviewMaterials =
                        ActiveAttemptMapper.mapMaterials(
                                mediaUrlPrefix, priv.path("materials"), jsonMapper);
            }
            groups.add(
                    new GroupResultResponse(
                            row.getId(),
                            row.getOrdinal(),
                            row.getPartNumber(),
                            ActiveAttemptMapper.textOrNull(pub, "group_type"),
                            ActiveAttemptMapper.textOrNull(pub, "title"),
                            ActiveAttemptMapper.intOrNull(pub, "speaker_count"),
                            pubMaterials,
                            reviewMaterials));
        }

        Map<UUID, List<OptionResponse>> optionsBySnapshot = HashMap.newHashMap(questionRows.size());
        Map<UUID, Map<UUID, String>> optionLabelsBySnapshot =
                HashMap.newHashMap(questionRows.size());
        for (ResultOptionRow row : optionRows) {
            optionsBySnapshot
                    .computeIfAbsent(row.getSnapshotId(), k -> new ArrayList<>(4))
                    .add(new OptionResponse(row.getId(), row.getLabel(), row.getBody()));
            optionLabelsBySnapshot
                    .computeIfAbsent(row.getSnapshotId(), k -> HashMap.newHashMap(4))
                    .put(row.getId(), row.getLabel());
        }

        Map<UUID, ResultAnswerRow> answerBySnapshot = HashMap.newHashMap(answerRows.size());
        for (ResultAnswerRow row : answerRows) {
            answerBySnapshot.put(row.getSnapshotId(), row);
        }

        boolean isToeic = "TOEIC".equals(header.getCategory());
        Map<Integer, int[]> partCounters = isToeic ? new TreeMap<>() : Map.of();
        List<QuestionResultResponse> questions = new ArrayList<>(questionRows.size());

        for (ResultQuestionRow row : questionRows) {
            JsonNode qJson = ActiveAttemptMapper.readTree(jsonMapper, row.getQuestionJson());
            JsonNode keyJson = ActiveAttemptMapper.readTree(jsonMapper, row.getAnswerKeyJson());

            List<OptionResponse> opts = optionsBySnapshot.getOrDefault(row.getId(), List.of());
            ResultAnswerRow ans = answerBySnapshot.get(row.getId());
            UUID selectedOptionId = ans != null ? ans.getSelectedOptionId() : null;
            boolean isCorrect = ans != null && Boolean.TRUE.equals(ans.getIsCorrect());

            if (isToeic && row.getPartNumber() != null) {
                int[] counts = partCounters.computeIfAbsent(row.getPartNumber(), k -> new int[3]);
                counts[0]++;
                if (isCorrect) {
                    counts[1]++;
                }
                if (selectedOptionId != null) {
                    counts[2]++;
                }
            }

            UUID correctOptionId =
                    UUID.fromString(keyJson.path("correct_option_snapshot_id").asString());
            Map<UUID, String> labels = optionLabelsBySnapshot.get(row.getId());
            String correctOptionLabel = labels != null ? labels.get(correctOptionId) : null;
            if (correctOptionLabel == null) {
                correctOptionLabel =
                        ordinalToLabel(keyJson.path("correct_option_ordinal").asInt(0));
            }

            ReviewResponse review =
                    new ReviewResponse(
                            correctOptionId,
                            correctOptionLabel,
                            ActiveAttemptMapper.textOrNull(keyJson, "explanation"),
                            ActiveAttemptMapper.mapRefs(keyJson.path("evidence")),
                            mapOptionTranscripts(keyJson.path("option_transcripts")),
                            mapPromptTranscript(keyJson.path("prompt_transcript")));

            questions.add(
                    new QuestionResultResponse(
                            row.getId(),
                            row.getPosition(),
                            row.getDisplayNumber(),
                            row.getGroupSnapshotId(),
                            row.getPartNumber(),
                            ActiveAttemptMapper.textOrNull(qJson, "question_kind"),
                            ActiveAttemptMapper.textOrNull(qJson, "option_display"),
                            ActiveAttemptMapper.textOrNull(qJson, "prompt"),
                            ActiveAttemptMapper.textOrNull(qJson, "blank_key"),
                            ActiveAttemptMapper.textOrNull(qJson, "insert_sentence"),
                            ActiveAttemptMapper.mapRefs(qJson.path("refs")),
                            ActiveAttemptMapper.mapMaterials(
                                    mediaUrlPrefix, qJson.path("materials"), jsonMapper),
                            opts,
                            new AnswerResultResponse(selectedOptionId, isCorrect),
                            review));
        }

        int correct = header.getCorrectCount() != null ? header.getCorrectCount() : 0;
        int answered = header.getAnsweredCount() != null ? header.getAnsweredCount() : 0;
        int duration = header.getDurationSeconds() != null ? header.getDurationSeconds() : 0;
        List<PartBreakdownResultResponse> parts =
                isToeic
                        ? partCounters.entrySet().stream()
                                .map(
                                        e ->
                                                PartBreakdownResultResponse.of(
                                                        e.getKey(),
                                                        e.getValue()[0],
                                                        e.getValue()[1],
                                                        e.getValue()[2]))
                                .toList()
                        : List.of();

        ResultSummaryResponse summary =
                ResultSummaryResponse.of(
                        header.getTotalCount(),
                        correct,
                        answered,
                        AttemptGradingEngine.percent(correct, header.getTotalCount()),
                        header.getListeningCorrect(),
                        header.getReadingCorrect(),
                        parts,
                        header.getSubmittedAt(),
                        header.getEffectiveFinishedAt(),
                        header.getSubmitReason(),
                        duration);

        return new AttemptResultResponse(
                attemptId,
                header.getCategory(),
                header.getAttemptMode(),
                header.getStatus(),
                source,
                summary,
                groups,
                questions);
    }

    private static List<OptionTranscriptResponse> mapOptionTranscripts(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<OptionTranscriptResponse> out = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            out.add(
                    new OptionTranscriptResponse(
                            ActiveAttemptMapper.textOrNull(item, "label"),
                            ActiveAttemptMapper.textOrNull(item, "speaker"),
                            ActiveAttemptMapper.textOrNull(item, "text")));
        }
        return out;
    }

    private static PromptTranscriptResponse mapPromptTranscript(JsonNode node) {
        if (!node.isObject()) {
            return null;
        }
        return new PromptTranscriptResponse(
                ActiveAttemptMapper.textOrNull(node, "speaker"),
                ActiveAttemptMapper.textOrNull(node, "text"));
    }

    private static String ordinalToLabel(int ordinal) {
        return ordinal >= 1 ? String.valueOf((char) ('A' + ordinal - 1)) : null;
    }
}
