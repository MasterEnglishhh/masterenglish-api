package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class MistakeProjection {
    private MistakeProjection() {}

    record ProjectedMistake(
            UUID questionId,
            String status,
            int wrongCount,
            int consecutiveCorrectCount,
            GradedQuestionHistory source,
            GradedQuestionHistory last,
            Instant resolvedAt) {}

    static List<ProjectedMistake> fold(List<GradedQuestionHistory> history) {
        Map<UUID, List<GradedQuestionHistory>> grouped = new LinkedHashMap<>();
        history.stream()
                .sorted(
                        Comparator.comparing(GradedQuestionHistory::effectiveFinishedAt)
                                .thenComparing(r -> r.attemptId().toString()))
                .forEach(
                        r ->
                                grouped.computeIfAbsent(r.questionId(), q -> new ArrayList<>())
                                        .add(r));
        List<ProjectedMistake> result = new ArrayList<>();
        grouped.forEach(
                (question, rows) -> {
                    int wrong = 0, streak = 0;
                    Instant resolved = null;
                    GradedQuestionHistory source = null, last = null;
                    for (GradedQuestionHistory row : rows) {
                        last = row;
                        if (!row.correct() || row.unanswered()) {
                            wrong++;
                            streak = 0;
                            source = row;
                            resolved = null;
                        } else if (source != null) {
                            streak++;
                            if (streak == 2) resolved = row.effectiveFinishedAt();
                        }
                    }
                    if (source != null)
                        result.add(
                                new ProjectedMistake(
                                        question,
                                        streak == 0
                                                ? "OPEN"
                                                : streak == 1 ? "IMPROVING" : "RESOLVED",
                                        wrong,
                                        streak,
                                        source,
                                        last,
                                        resolved));
                });
        return List.copyOf(result);
    }
}
