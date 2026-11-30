package com.masterenglish.api.modules.results.dto.request;

import java.time.LocalDate;
import java.util.UUID;

public record AttemptHistoryQuery(
        String status,
        String sourceType,
        String category,
        Integer partNumber,
        UUID topicId,
        LocalDate from,
        LocalDate to,
        String timezone) {}
