package com.masterenglish.api.modules.results.dto.response;

import java.time.Instant;
import java.util.List;

public record ResultSummaryResponse(
        int totalCount,
        int correctCount,
        int wrongCount,
        int unansweredCount,
        int accuracyPercent,
        Integer listeningCorrect,
        Integer readingCorrect,
        List<PartBreakdownResultResponse> partBreakdown,
        Instant submittedAt,
        Instant effectiveFinishedAt,
        String submitReason,
        int durationSeconds) {

    public static ResultSummaryResponse of(
            int totalCount,
            int correctCount,
            int answeredCount,
            int accuracyPercent,
            Integer listeningCorrect,
            Integer readingCorrect,
            List<PartBreakdownResultResponse> partBreakdown,
            Instant submittedAt,
            Instant effectiveFinishedAt,
            String submitReason,
            int durationSeconds) {
        return new ResultSummaryResponse(
                totalCount,
                correctCount,
                answeredCount - correctCount,
                totalCount - answeredCount,
                accuracyPercent,
                listeningCorrect,
                readingCorrect,
                List.copyOf(partBreakdown),
                submittedAt,
                effectiveFinishedAt,
                submitReason,
                durationSeconds);
    }
}
