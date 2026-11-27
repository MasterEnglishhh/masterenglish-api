package com.masterenglish.api.modules.practice.dto.response;

import java.util.List;
import java.util.UUID;

public record PracticeSetDetailResponse(
        UUID id,
        String category,
        String title,
        String description,
        Integer partNumber,
        String difficulty,
        String selectionMode,
        Integer questionCount,
        int groupCount,
        Integer timeLimitSeconds,
        List<PartBreakdownResponse> partBreakdown) {

    public PracticeSetDetailResponse {
        partBreakdown = List.copyOf(partBreakdown);
    }
}
