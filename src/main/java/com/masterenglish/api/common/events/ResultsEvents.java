package com.masterenglish.api.common.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Events published by the results module (ADR-12). Payloads carry ids and counts only, never
 * content.
 */
public final class ResultsEvents {

    private ResultsEvents() {}

    /**
     * Published once, when an attempt moves from IN_PROGRESS to SUBMITTED. Consumers must be
     * idempotent per (attemptId, questionId) because the publication registry delivers at least
     * once.
     */
    public record AttemptSubmitted(
            UUID eventId,
            UUID attemptId,
            UUID userId,
            String category,
            String sourceType,
            String submitReason,
            Instant submittedAt,
            Instant effectiveFinishedAt,
            List<QuestionOutcome> outcomes) {
        public AttemptSubmitted {
            outcomes = List.copyOf(outcomes);
        }
    }

    public record QuestionOutcome(
            UUID questionId, Integer partNumber, boolean correct, boolean unanswered) {
        public QuestionOutcome {
            if (correct && unanswered) {
                throw new IllegalArgumentException("An unanswered question cannot be correct.");
            }
        }
    }
}
