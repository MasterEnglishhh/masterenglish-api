package com.masterenglish.api.modules.results.dto.response;

import java.util.UUID;

public record TopicStatisticsResponse(
        UUID topicId,
        long attemptCount,
        long questionCount,
        long correctCount,
        Integer accuracyPercent,
        String view) {}
