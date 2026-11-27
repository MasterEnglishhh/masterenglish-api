package com.masterenglish.api.modules.practice.dto.response;

public record PartBreakdownResponse(
        int partNumber,
        String section,
        String title,
        String description,
        Integer questionCount,
        Integer groupCount) {}
