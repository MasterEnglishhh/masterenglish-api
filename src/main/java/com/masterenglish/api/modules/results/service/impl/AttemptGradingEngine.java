package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.events.ModuleEvents;
import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.common.events.ResultsEvents.QuestionOutcome;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.GradedRow;
import com.masterenglish.api.modules.results.service.GradingOutcome;
import com.masterenglish.api.modules.results.service.LockedAttempt;
import com.masterenglish.api.modules.results.service.PartTally;
import com.masterenglish.api.modules.results.service.SubmitReason;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AttemptGradingEngine {

    private static final Logger log = LoggerFactory.getLogger(AttemptGradingEngine.class);

    private final AttemptRepository attempts;
    private final ModuleEvents events;

    public AttemptGradingEngine(AttemptRepository attempts, ModuleEvents events) {
        this.attempts = attempts;
        this.events = events;
    }

    /** Caller must hold the attempts row FOR UPDATE and be inside a transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public GradingOutcome grade(LockedAttempt attempt, SubmitReason reason, Instant now) {
        List<GradedRow> rows = attempts.gradeAndReturn(attempt.id(), now);
        if (rows.size() != attempt.totalCount()) {
            log.error(
                    "Answer slots incomplete for attempt {}: expected {}, got {}",
                    attempt.id(),
                    attempt.totalCount(),
                    rows.size());
            throw new IllegalStateException("Answer slots incomplete");
        }

        boolean isToeic = "TOEIC".equals(attempt.category());
        int correct = 0;
        int answered = 0;
        int listening = 0;
        int reading = 0;
        Map<Integer, int[]> partCounters = isToeic ? new TreeMap<>() : Map.of();
        List<QuestionOutcome> outcomes = new ArrayList<>(rows.size());

        for (GradedRow row : rows) {
            boolean rowCorrect = row.getCorrect();
            boolean rowUnanswered = row.getUnanswered();
            Integer partNumber = row.getPartNumber();

            if (rowCorrect) {
                correct++;
            }
            if (!rowUnanswered) {
                answered++;
            }
            if (isToeic && partNumber != null) {
                if (rowCorrect) {
                    if (partNumber >= 1 && partNumber <= 4) {
                        listening++;
                    } else if (partNumber >= 5 && partNumber <= 7) {
                        reading++;
                    }
                }
                int[] counts = partCounters.computeIfAbsent(partNumber, k -> new int[3]);
                counts[0]++;
                if (rowCorrect) {
                    counts[1]++;
                }
                if (!rowUnanswered) {
                    counts[2]++;
                }
            }
            outcomes.add(
                    new QuestionOutcome(
                            row.getQuestionId(), partNumber, rowCorrect, rowUnanswered));
        }

        Integer listeningCorrect = isToeic ? listening : null;
        Integer readingCorrect = isToeic ? reading : null;
        List<PartTally> parts =
                isToeic
                        ? partCounters.entrySet().stream()
                                .map(
                                        e ->
                                                new PartTally(
                                                        e.getKey(),
                                                        e.getValue()[0],
                                                        e.getValue()[1],
                                                        e.getValue()[2]))
                                .toList()
                        : List.of();

        Instant effective = reason == SubmitReason.TIME_LIMIT ? attempt.deadlineAt() : now;
        int duration =
                (int) Math.max(0L, Duration.between(attempt.startedAt(), effective).getSeconds());
        int legacyPercent = percent(correct, attempt.totalCount());

        int updated =
                attempts.finalizeAttempt(
                        attempt.id(),
                        now,
                        effective,
                        reason.name(),
                        correct,
                        answered,
                        legacyPercent,
                        listeningCorrect,
                        readingCorrect,
                        duration);
        if (updated != 1) {
            throw new IllegalStateException(
                    "Expected 1 finalized attempt row for " + attempt.id() + ", got " + updated);
        }

        events.publish(
                new ResultsEvents.AttemptSubmitted(
                        UUID.randomUUID(),
                        attempt.id(),
                        attempt.userId(),
                        attempt.category(),
                        attempt.sourceType(),
                        reason.name(),
                        now,
                        effective,
                        outcomes));

        return new GradingOutcome(
                attempt.totalCount(),
                answered,
                correct,
                listeningCorrect,
                readingCorrect,
                parts,
                now,
                effective,
                reason,
                duration);
    }

    static int percent(long part, long whole) {
        if (whole == 0) {
            return 0;
        }
        return BigDecimal.valueOf(part)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(whole), 0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}
