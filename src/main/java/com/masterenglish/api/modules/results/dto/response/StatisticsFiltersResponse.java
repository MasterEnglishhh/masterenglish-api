package com.masterenglish.api.modules.results.dto.response;

import java.util.UUID;

public record StatisticsFiltersResponse(
        String category, String sourceType, Integer partNumber, UUID topicId) {}
