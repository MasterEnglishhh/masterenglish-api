package com.masterenglish.api.modules.results.dto.response;

import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.MaterialResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SourceResponse;
import java.util.List;
import java.util.UUID;

/** Submitted attempt review response; reads 100% from sealed snapshots and answers (T4 §3.M4). */
public record AttemptResultResponse(
        UUID id,
        String category,
        String attemptMode,
        String status,
        SourceResponse source,
        ResultSummaryResponse result,
        List<GroupResultResponse> groups,
        List<QuestionResultResponse> questions) {

    public record GroupResultResponse(
            UUID groupSnapshotId,
            int ordinal,
            int partNumber,
            String groupType,
            String title,
            Integer speakerCount,
            List<MaterialResponse> materials,
            List<MaterialResponse> reviewMaterials) {}

    public record QuestionResultResponse(
            UUID snapshotId,
            int ordinal,
            int displayNumber,
            UUID groupSnapshotId,
            Integer partNumber,
            String questionKind,
            String optionDisplay,
            String prompt,
            String blankKey,
            String insertSentence,
            List<RefResponse> refs,
            List<MaterialResponse> materials,
            List<OptionResponse> options,
            AnswerResultResponse answer,
            ReviewResponse review) {}

    public record AnswerResultResponse(UUID selectedOptionId, boolean isCorrect) {}

    public record ReviewResponse(
            UUID correctOptionId,
            String correctOptionLabel,
            String explanation,
            List<RefResponse> evidence,
            List<OptionTranscriptResponse> optionTranscripts,
            PromptTranscriptResponse promptTranscript) {}

    public record OptionTranscriptResponse(String label, String speaker, String text) {}

    public record PromptTranscriptResponse(String speaker, String text) {}
}
