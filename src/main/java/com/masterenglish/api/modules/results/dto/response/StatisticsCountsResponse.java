package com.masterenglish.api.modules.results.dto.response;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record StatisticsCountsResponse(
        long attemptCount,
        long questionCount,
        long correctCount,
        long wrongCount,
        long unansweredCount,
        Integer accuracyPercent,
        long sampleSize,
        boolean insufficientData) {
    public static StatisticsCountsResponse of(
            long attempts, long total, long correct, long wrong, long unanswered) {
        return new StatisticsCountsResponse(
                attempts,
                total,
                correct,
                wrong,
                unanswered,
                total == 0
                        ? null
                        : BigDecimal.valueOf(correct)
                                .multiply(BigDecimal.valueOf(100))
                                .divide(BigDecimal.valueOf(total), 0, RoundingMode.HALF_UP)
                                .intValueExact(),
                total,
                total < 20);
    }
}
