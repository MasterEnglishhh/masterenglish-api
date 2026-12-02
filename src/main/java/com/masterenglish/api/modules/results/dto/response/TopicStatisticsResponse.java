package com.masterenglish.api.modules.results.dto.response;

import java.util.UUID;

public record TopicStatisticsResponse(
        UUID topicId,
        long attemptCount,
        long questionCount,
        long correctCount,
        Integer accuracyPercent,
        String view,
        long wrongCount,
        long unansweredCount,
        long sampleSize,
        boolean insufficientData,
        boolean unclassified,
        StatisticsPeriodResponse period) {
    public TopicStatisticsResponse(
            UUID topicId,
            long attemptCount,
            long questionCount,
            long correctCount,
            Integer accuracyPercent,
            String view) {
        this(
                topicId,
                attemptCount,
                questionCount,
                correctCount,
                accuracyPercent,
                view,
                questionCount - correctCount,
                0,
                questionCount,
                questionCount < 20,
                topicId == null,
                null);
    }
}
