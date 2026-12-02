package com.masterenglish.api.modules.results.dto.response;

import java.util.List;

public record PartStatisticsResponse(
        StatisticsPeriodResponse period,
        StatisticsFiltersResponse filters,
        String view,
        List<PartItem> items) {
    public record PartItem(
            int partNumber,
            long attemptCount,
            long questionCount,
            long correctCount,
            long wrongCount,
            long unansweredCount,
            Integer accuracyPercent,
            long sampleSize,
            boolean insufficientData) {}
}
