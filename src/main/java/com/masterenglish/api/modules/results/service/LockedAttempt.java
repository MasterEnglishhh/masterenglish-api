package com.masterenglish.api.modules.results.service;

import java.time.Instant;
import java.util.UUID;

public record LockedAttempt(
        UUID id,
        UUID userId,
        String category,
        String sourceType,
        int scoringVersion,
        int totalCount,
        Instant startedAt,
        Instant deadlineAt) {}
