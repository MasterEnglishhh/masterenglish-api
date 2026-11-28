package com.masterenglish.api.modules.practice.dto.response;

import java.util.UUID;

public record PracticeSetSummaryResponse(
        UUID id,
        String category,
        String title,
        Integer partNumber,
        String difficulty,
        String selectionMode,
        Integer questionCount,
        int groupCount,
        Integer timeLimitSeconds) {}
