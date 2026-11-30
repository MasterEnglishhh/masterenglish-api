package com.masterenglish.api.modules.learning.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MistakeResponse(
        UUID id,
        UUID questionId,
        String category,
        Integer partNumber,
        List<UUID> topicIds,
        int displayNumber,
        String prompt,
        String status,
        int wrongCount,
        int consecutiveCorrectCount,
        UUID sourceAttemptId,
        UUID sourceSnapshotId,
        Instant lastWrongAt,
        Instant lastEvaluatedAt,
        Instant resolvedAt,
        boolean canPractice,
        String unavailableReason) {}
