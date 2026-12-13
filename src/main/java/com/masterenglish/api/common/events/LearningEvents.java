package com.masterenglish.api.common.events;

import com.masterenglish.api.common.api.PageResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class LearningEvents {
    private final ModuleEvents events;

    LearningEvents(ModuleEvents events) {
        this.events = events;
    }

    public List<OwnedMistakeSource> findOwnedMistakeSources(UUID userId, List<UUID> ids) {
        return events.request(
                reply -> new OwnedMistakeSourcesRequested(userId, List.copyOf(ids), reply));
    }

    public void recordMistakeAttempt(UUID userId, UUID attemptId, List<UUID> ids) {
        events.<Void>request(
                reply -> new MistakeAttemptRequested(userId, attemptId, List.copyOf(ids), reply));
    }

    public record OwnedMistakeSource(UUID mistakeId, UUID questionId, String category) {}

    public record OwnedMistakeSourcesRequested(
            UUID userId, List<UUID> mistakeIds, EventReply<List<OwnedMistakeSource>> reply) {}

    public record MistakeAttemptRequested(
            UUID userId, UUID attemptId, List<UUID> mistakeIds, EventReply<Void> reply) {}

    /** Due flashcard counts per learner; learners without due cards are absent from the map. */
    public Map<UUID, Long> countDueCards(Set<UUID> userIds, Instant asOf) {
        return events.request(
                reply -> new DueCardsCountRequested(Set.copyOf(userIds), asOf, reply));
    }

    /** Active study seconds summed on each learner's given local day. */
    public Map<UUID, Long> sumDailyStudySeconds(Map<UUID, LocalDate> userLocalDays) {
        return events.request(
                reply -> new DailyStudySecondsRequested(Map.copyOf(userLocalDays), reply));
    }

    /** Active study seconds on {@code localDay} for one learner. */
    public long getDailyStudySeconds(UUID userId, LocalDate localDay) {
        return events.request(reply -> new UserDailyStudySecondsRequested(userId, localDay, reply));
    }

    public VocabularyProgressView getVocabularyProgress(UUID userId) {
        return getVocabularyProgress(userId, null);
    }

    public VocabularyProgressView getVocabularyProgress(UUID userId, Instant asOf) {
        return events.request(reply -> new VocabularyProgressRequested(userId, asOf, reply));
    }

    public LessonProgressSummaryView getLessonProgressSummary(UUID userId) {
        return events.request(reply -> new LessonProgressSummaryRequested(userId, reply));
    }

    public List<DueDeckCountView> countDueCardsByDeck(UUID userId, Instant asOf) {
        return events.request(reply -> new DueDecksCountRequested(userId, asOf, reply));
    }

    public boolean hasStudiedDeck(UUID userId, UUID deckId) {
        return events.request(reply -> new DeckStudyRequested(userId, deckId, reply));
    }

    public Set<LocalDate> findActivityLocalDays(UUID userId, String timezone) {
        return events.request(reply -> new LearningActivityDaysRequested(userId, timezone, reply));
    }

    public record DueCardsCountRequested(
            Set<UUID> userIds, Instant asOf, EventReply<Map<UUID, Long>> reply) {}

    public record DailyStudySecondsRequested(
            Map<UUID, LocalDate> userLocalDays, EventReply<Map<UUID, Long>> reply) {}

    public record UserDailyStudySecondsRequested(
            UUID userId, LocalDate localDay, EventReply<Long> reply) {}

    public record VocabularyProgressView(
            long studiedSenses,
            long masteredSenses,
            long dueNow,
            long savedSenses,
            long totalReviews,
            long reviewsLast7Days) {}

    public record VocabularyProgressRequested(
            UUID userId, Instant asOf, EventReply<VocabularyProgressView> reply) {}

    public record LessonProgressSummaryView(
            long completedCount,
            long inProgressCount,
            Set<UUID> completedLessonIds,
            Set<UUID> inProgressLessonIds) {}

    public record LessonProgressSummaryRequested(
            UUID userId, EventReply<LessonProgressSummaryView> reply) {}

    public record DueDeckCountView(UUID deckId, long dueCount) {}

    public record DueDecksCountRequested(
            UUID userId, Instant asOf, EventReply<List<DueDeckCountView>> reply) {}

    public record DeckStudyRequested(UUID userId, UUID deckId, EventReply<Boolean> reply) {}

    public record LearningActivityDaysRequested(
            UUID userId, String timezone, EventReply<Set<LocalDate>> reply) {}

    public boolean hasDashboardMistakeRetry(UUID userId) {
        return events.request(reply -> new DashboardMistakeRetryRequested(userId, reply));
    }

    public record DashboardMistakeRetryRequested(UUID userId, EventReply<Boolean> reply) {}

    public PageResponse<AdminVoiceSubmissionView> findAdminVoiceSubmissions(
            String status, String query, org.springframework.data.domain.Pageable pageable) {
        return events.request(
                reply -> new AdminVoiceSubmissionsRequested(status, query, pageable, reply));
    }

    public AdminVoiceSubmissionView reviewVoiceSubmission(
            UUID submissionId,
            UUID reviewerId,
            String decision,
            String feedbackNote,
            Instant expectedUpdatedAt) {
        return events.request(
                reply ->
                        new ReviewVoiceSubmissionRequested(
                                submissionId,
                                reviewerId,
                                decision,
                                feedbackNote,
                                expectedUpdatedAt,
                                reply));
    }

    public VoiceAudioContent loadAdminVoiceAudio(UUID submissionId) {
        return events.request(reply -> new AdminVoiceAudioRequested(submissionId, reply));
    }

    public record AdminVoiceSubmissionView(
            UUID id,
            UUID userId,
            String learnerEmail,
            String learnerDisplayName,
            UUID wordId,
            String lemma,
            String ipa,
            String standardAudioUrl,
            String voiceAudioUrl,
            String mimeType,
            long sizeBytes,
            int durationMs,
            String status,
            String feedbackNote,
            UUID reviewedBy,
            String reviewerEmail,
            String reviewerDisplayName,
            Instant reviewedAt,
            Instant createdAt,
            Instant updatedAt) {}

    public record VoiceAudioContent(String mimeType, long sizeBytes, byte[] bytes) {}

    public record AdminVoiceSubmissionsRequested(
            String status,
            String query,
            org.springframework.data.domain.Pageable pageable,
            EventReply<PageResponse<AdminVoiceSubmissionView>> reply) {}

    public record ReviewVoiceSubmissionRequested(
            UUID submissionId,
            UUID reviewerId,
            String decision,
            String feedbackNote,
            Instant expectedUpdatedAt,
            EventReply<AdminVoiceSubmissionView> reply) {}

    public record AdminVoiceAudioRequested(
            UUID submissionId, EventReply<VoiceAudioContent> reply) {}
}
