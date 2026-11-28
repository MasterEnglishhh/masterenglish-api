package com.masterenglish.api.modules.results.service;

import java.time.Instant;
import java.util.List;

public record GradingOutcome(
        int totalCount,
        int answeredCount,
        int correctCount,
        Integer listeningCorrect,
        Integer readingCorrect,
        List<PartTally> parts,
        Instant submittedAt,
        Instant effectiveFinishedAt,
        SubmitReason reason,
        int durationSeconds) {}
