package com.masterenglish.api.modules.learning.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MistakeProjectionTests {
    private static final UUID QUESTION = UUID.randomUUID();
    private static final Instant START = Instant.parse("2026-11-01T00:00:00Z");

    private GradedQuestionHistory row(int order, boolean correct) {
        return new GradedQuestionHistory(
                QUESTION,
                UUID.randomUUID(),
                UUID.randomUUID(),
                START.plusSeconds(order),
                "GRAMMAR",
                null,
                List.of(UUID.randomUUID()),
                1,
                "prompt",
                correct,
                !correct);
    }

    @Test
    void noMistakeUntilFirstWrong() {
        assertThat(MistakeProjection.fold(List.of(row(1, true), row(2, true)))).isEmpty();
    }

    @Test
    void correctAnswersResolveThenAWrongReopens() {
        var wrong = row(1, false);
        var right = row(2, true);
        var second = row(3, true);
        var later = row(4, true);
        assertThat(MistakeProjection.fold(List.of(wrong)).getFirst().status()).isEqualTo("OPEN");
        assertThat(MistakeProjection.fold(List.of(wrong, right)).getFirst().status())
                .isEqualTo("IMPROVING");
        var resolved = MistakeProjection.fold(List.of(later, wrong, second, right)).getFirst();
        assertThat(resolved.status()).isEqualTo("RESOLVED");
        assertThat(resolved.consecutiveCorrectCount()).isEqualTo(3);
        assertThat(resolved.resolvedAt()).isEqualTo(second.effectiveFinishedAt());
        var reopened =
                MistakeProjection.fold(List.of(row(5, false), right, second, wrong)).getFirst();
        assertThat(reopened.status()).isEqualTo("OPEN");
        assertThat(reopened.wrongCount()).isEqualTo(2);
        assertThat(reopened.resolvedAt()).isNull();
    }

    @Test
    void equalTimesUsePostgresUuidOrderInsteadOfSignedJavaComparison() {
        var wrong =
                new GradedQuestionHistory(
                        QUESTION,
                        UUID.fromString("70000000-0000-4000-8000-000000000001"),
                        UUID.randomUUID(),
                        START,
                        "GRAMMAR",
                        null,
                        List.of(),
                        1,
                        null,
                        false,
                        true);
        var correct =
                new GradedQuestionHistory(
                        QUESTION,
                        UUID.fromString("80000000-0000-4000-8000-000000000001"),
                        UUID.randomUUID(),
                        START,
                        "GRAMMAR",
                        null,
                        List.of(),
                        1,
                        null,
                        true,
                        false);
        assertThat(MistakeProjection.fold(List.of(correct, wrong)).getFirst().status())
                .isEqualTo("IMPROVING");
    }
}
