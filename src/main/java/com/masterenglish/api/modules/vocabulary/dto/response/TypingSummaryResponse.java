package com.masterenglish.api.modules.vocabulary.dto.response;

public record TypingSummaryResponse(
        int bestScore, int bestWpm, int avgAccuracy, int totalSessions) {}
