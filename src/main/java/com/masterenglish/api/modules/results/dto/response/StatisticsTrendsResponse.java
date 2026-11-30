package com.masterenglish.api.modules.results.dto.response;

import java.time.LocalDate;
import java.util.List;

public record StatisticsTrendsResponse(
        StatisticsPeriodResponse period,
        StatisticsFiltersResponse filters,
        String view,
        String granularity,
        List<Point> points,
        Comparison comparison) {
    public record Point(
            LocalDate from,
            LocalDate to,
            long attemptCount,
            long questionCount,
            long correctCount,
            long wrongCount,
            long unansweredCount,
            Integer accuracyPercent,
            long sampleSize,
            boolean insufficientData) {}

    public record Comparison(
            StatisticsPeriodResponse period,
            StatisticsCountsResponse current,
            StatisticsCountsResponse previous,
            Integer accuracyDeltaPoints) {}
}
