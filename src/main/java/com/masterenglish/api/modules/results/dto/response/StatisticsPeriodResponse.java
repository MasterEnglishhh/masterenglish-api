package com.masterenglish.api.modules.results.dto.response;

import java.time.Instant;
import java.time.LocalDate;

public record StatisticsPeriodResponse(
        LocalDate from,
        LocalDate to,
        String timezone,
        Instant startInclusive,
        Instant endExclusive) {}
