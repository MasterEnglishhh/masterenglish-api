package com.masterenglish.api.modules.results.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Lightweight summary row for a learner's practice attempt history without snapshot payloads. */
public record AttemptSummaryResponse(
        UUID id,
        String category,
        String sourceType,
        UUID sourceSetId,
        List<UUID> topicIds,
        String status,
        int totalCount,
        Integer correctCount,
        Integer score,
        Instant startedAt,
        Instant submittedAt,
        Instant historyAt,
        Instant effectiveFinishedAt,
        Integer answeredCount,
        Integer wrongCount,
        Integer unansweredCount,
        Integer accuracyPercent,
        Integer durationSeconds,
        List<Integer> partNumbers,
        String attemptMode,
        Integer listeningCorrect,
        Integer readingCorrect) {
    public AttemptSummaryResponse(
            UUID id,
            String category,
            String sourceType,
            UUID sourceSetId,
            List<UUID> topicIds,
            String status,
            int totalCount,
            Integer correctCount,
            Integer score,
            Instant startedAt,
            Instant submittedAt,
            Instant historyAt,
            Instant effectiveFinishedAt,
            Integer answeredCount,
            Integer wrongCount,
            Integer unansweredCount,
            Integer accuracyPercent,
            Integer durationSeconds,
            List<Integer> partNumbers) {
        this(
                id,
                category,
                sourceType,
                sourceSetId,
                topicIds,
                status,
                totalCount,
                correctCount,
                score,
                startedAt,
                submittedAt,
                historyAt,
                effectiveFinishedAt,
                answeredCount,
                wrongCount,
                unansweredCount,
                accuracyPercent,
                durationSeconds,
                partNumbers,
                null,
                null,
                null);
    }
}
