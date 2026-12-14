package com.masterenglish.api.common.events;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Synchronous query contracts and domain events owned by the results module (ADR-12). Event
 * payloads carry ids and counts only, never content.
 */
@Component
public class ResultsEvents {

    private final ModuleEvents events;

    ResultsEvents(ModuleEvents events) {
        this.events = events;
    }

    /** True when the practice attempt exists and belongs to the learner. */
    public boolean existsOwnedAttempt(UUID userId, UUID attemptId) {
        return events.request(reply -> new OwnedAttemptRequested(userId, attemptId, reply));
    }

    public List<GradedQuestionHistory> findGradedQuestionHistory(
            UUID userId, List<UUID> questionIds) {
        return events.request(
                reply ->
                        new GradedQuestionHistoryRequested(
                                userId, List.copyOf(questionIds), reply));
    }

    public record GradedQuestionHistoryRequested(
            UUID userId, List<UUID> questionIds, EventReply<List<GradedQuestionHistory>> reply) {}

    public record GradedQuestionHistory(
            UUID questionId,
            UUID attemptId,
            UUID snapshotId,
            Instant effectiveFinishedAt,
            String category,
            Integer partNumber,
            List<UUID> topicIds,
            int displayNumber,
            String prompt,
            boolean correct,
            boolean unanswered) {
        public GradedQuestionHistory {
            topicIds = List.copyOf(topicIds);
        }
    }

    /** Practice summary & topic accuracy statistics consumed by the learner dashboard. */
    public PracticeSummaryView getPracticeSummary(
            UUID userId, Instant weaknessSince, String timezone) {
        return events.request(
                reply -> new PracticeSummaryRequested(userId, weaknessSince, timezone, reply));
    }

    /**
     * Returns a minimized context from sealed snapshots for one submitted question. The provider
     * context deliberately contains no learner, attempt, snapshot, revision, or content ids.
     */
    public TutorQuestionContext getTutorContext(UUID userId, UUID attemptId, UUID snapshotId) {
        return events.request(
                reply -> new TutorContextRequested(userId, attemptId, snapshotId, reply));
    }

    public record OwnedAttemptRequested(UUID userId, UUID attemptId, EventReply<Boolean> reply) {}

    public record AttemptSummaryView(
            UUID id,
            String sourceType,
            int totalCount,
            Integer correctCount,
            Integer score,
            Instant submittedAt,
            String category,
            List<Integer> partNumbers,
            Integer accuracyPercent,
            Instant effectiveFinishedAt) {
        public AttemptSummaryView(
                UUID id,
                String sourceType,
                int totalCount,
                Integer correctCount,
                Integer score,
                Instant submittedAt) {
            this(
                    id,
                    sourceType,
                    totalCount,
                    correctCount,
                    score,
                    submittedAt,
                    "GRAMMAR",
                    List.of(),
                    null,
                    submittedAt);
        }
    }

    public record DashboardCountView(
            String scope,
            long attemptCount,
            long inProgressCount,
            long questionCount,
            long correctCount,
            long wrongCount,
            long unansweredCount,
            Integer accuracyPercent) {}

    public record TopicAccuracyView(
            UUID topicId,
            long attemptCount,
            long questionCount,
            long correctCount,
            Integer accuracyPercent) {}

    public record PracticeSummaryView(
            long submittedAttemptCount,
            long inProgressAttemptCount,
            Integer averageScorePercent,
            List<AttemptSummaryView> recentSubmittedAttempts,
            List<TopicAccuracyView> topicStatsSince,
            Set<LocalDate> activityLocalDays,
            List<DashboardCountView> dashboardCounts) {
        public PracticeSummaryView(
                long submittedAttemptCount,
                long inProgressAttemptCount,
                Integer averageScorePercent,
                List<AttemptSummaryView> recentSubmittedAttempts,
                List<TopicAccuracyView> topicStatsSince,
                Set<LocalDate> activityLocalDays) {
            this(
                    submittedAttemptCount,
                    inProgressAttemptCount,
                    averageScorePercent,
                    recentSubmittedAttempts,
                    topicStatsSince,
                    activityLocalDays,
                    List.of());
        }
    }

    public record PracticeSummaryRequested(
            UUID userId,
            Instant weaknessSince,
            String timezone,
            EventReply<PracticeSummaryView> reply) {}

    public record TutorQuestionContext(
            JsonNode providerContext,
            List<UUID> sourceRevisionIds,
            List<UUID> topicIds,
            List<UUID> wordSenseIds) {
        public TutorQuestionContext {
            providerContext = providerContext.deepCopy();
            sourceRevisionIds = List.copyOf(sourceRevisionIds);
            topicIds = List.copyOf(topicIds);
            wordSenseIds = List.copyOf(wordSenseIds);
        }
    }

    public record TutorContextRequested(
            UUID userId, UUID attemptId, UUID snapshotId, EventReply<TutorQuestionContext> reply) {}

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

    public AdminPracticeAnalytics getAdminPracticeAnalytics(int days) {
        return events.request(reply -> new AdminPracticeAnalyticsRequested(days, reply));
    }

    public AdminPracticeSummary getAdminPracticeSummary() {
        return events.request(AdminPracticeSummaryRequested::new);
    }

    public record AdminPracticeSummary(
            long totalAttempts,
            long submittedAttempts,
            long inProgressAttempts,
            long abandonedAttempts,
            Integer averageAccuracyPercent) {}

    public record AdminPracticeSummaryRequested(EventReply<AdminPracticeSummary> reply) {}

    public record CategoryAttemptStats(
            String category, long submittedCount, Integer accuracyPercent) {}

    public record DailyAttemptStats(String date, long submittedCount, Integer accuracyPercent) {}

    public record AdminPracticeAnalytics(
            long totalAttempts,
            long submittedAttempts,
            long inProgressAttempts,
            long abandonedAttempts,
            Integer averageAccuracyPercent,
            List<CategoryAttemptStats> categoryBreakdown,
            List<DailyAttemptStats> dailyAttempts) {
        public AdminPracticeAnalytics {
            categoryBreakdown = List.copyOf(categoryBreakdown);
            dailyAttempts = List.copyOf(dailyAttempts);
        }
    }

    public record AdminPracticeAnalyticsRequested(
            int days, EventReply<AdminPracticeAnalytics> reply) {}
}
