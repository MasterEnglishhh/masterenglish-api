package com.masterenglish.api.modules.results.dto.request;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;

public record ResultsReportQuery(
        String category,
        String sourceType,
        Integer partNumber,
        UUID topicId,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        String timezone) {}
