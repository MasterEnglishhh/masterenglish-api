package com.masterenglish.api.modules.results.dto.response;

public record PartBreakdownResultResponse(
        int partNumber, int totalCount, int correctCount, int wrongCount, int unansweredCount) {

    public static PartBreakdownResultResponse of(
            int partNumber, int totalCount, int correctCount, int answeredCount) {
        return new PartBreakdownResultResponse(
                partNumber,
                totalCount,
                correctCount,
                answeredCount - correctCount,
                totalCount - answeredCount);
    }
}
