package com.masterenglish.api.modules.dashboard.service.impl;

import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.GrammarEvents.VisibleLessonView;
import com.masterenglish.api.common.events.GrammarEvents.VisibleTopicView;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.IdentityEvents.LearningGoalView;
import com.masterenglish.api.common.events.LearningEvents;
import com.masterenglish.api.common.events.LearningEvents.DueDeckCountView;
import com.masterenglish.api.common.events.LearningEvents.LessonProgressSummaryView;
import com.masterenglish.api.common.events.LearningEvents.VocabularyProgressView;
import com.masterenglish.api.common.events.NotificationEvents;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.common.events.ResultsEvents.DashboardCountView;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryView;
import com.masterenglish.api.common.events.ResultsEvents.TopicAccuracyView;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.common.events.VocabularyEvents.DeckSummaryView;
import com.masterenglish.api.common.time.TimeZones;
import com.masterenglish.api.config.DashboardProperties;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.CategoryPracticeSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.DueDeckItem;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.GoalProgress;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.GrammarLessonProgressSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.GrammarPracticeProgressSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.GrammarWeaknessScopeSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.LearningGoalSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.NotificationSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.OverviewSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.PracticeStatisticsSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.PracticeTrend;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.RecentAttemptItem;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.RecommendationItem;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.StudyGoalSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.StudyPlanSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.StudyScheduleSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.StudySessionSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.TodayReviewSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.ToeicSkillProgressSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.ToeicTargetSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.ToeicWeaknessScopeSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.VocabularyProgressSummary;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.WeakPartItem;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.WeakTopicItem;
import com.masterenglish.api.modules.dashboard.dto.response.DashboardResponse.WeaknessAnalysisSummary;
import com.masterenglish.api.modules.dashboard.service.DashboardService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class DashboardServiceImpl implements DashboardService {

    static final int WEAKNESS_PERIOD_DAYS = 30;
    static final int WEAKNESS_MIN_SAMPLE = 20;
    static final int WEAKNESS_THRESHOLD_PERCENT = 70;
    static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";
    static final String STATUS_UNAVAILABLE_PENDING_MIGRATION = "UNAVAILABLE_PENDING_MIGRATION";
    private static final int MAX_DUE_DECKS = 5;
    private static final int MAX_WEAK_TOPICS = 5;
    private static final List<Integer> TOEIC_LISTENING_PARTS = List.of(1, 2, 3, 4);
    private static final List<Integer> TOEIC_READING_PARTS = List.of(5, 6, 7);

    private final IdentityEvents identity;
    private final LearningEvents learning;
    private final VocabularyEvents vocabulary;
    private final GrammarEvents grammar;
    private final ResultsEvents results;
    private final PracticeEvents practice;
    private final NotificationEvents notifications;
    private final DashboardProperties properties;
    private final Clock clock;

    public DashboardServiceImpl(
            IdentityEvents identity,
            LearningEvents learning,
            VocabularyEvents vocabulary,
            GrammarEvents grammar,
            ResultsEvents results,
            PracticeEvents practice,
            NotificationEvents notifications,
            DashboardProperties properties,
            Clock clock) {
        this.identity = Objects.requireNonNull(identity);
        this.learning = Objects.requireNonNull(learning);
        this.vocabulary = Objects.requireNonNull(vocabulary);
        this.grammar = Objects.requireNonNull(grammar);
        this.results = Objects.requireNonNull(results);
        this.practice = Objects.requireNonNull(practice);
        this.notifications = Objects.requireNonNull(notifications);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Aggregates cross-module dashboard state. Intentionally runs without an outer transaction so
     * optional module failures (such as notification lookup) never abort the transaction or poison
     * core vocabulary, grammar, and practice reads.
     */
    @Override
    public DashboardResponse getLearnerDashboard(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Instant now = clock.instant();
        ZoneId zone = resolveZone(userId);
        String timezone = zone.getId();
        LocalDate todayLocal = now.atZone(zone).toLocalDate();
        Instant weaknessSince = now.minus(Duration.ofDays(WEAKNESS_PERIOD_DAYS));

        VocabularyProgressView vocab = learning.getVocabularyProgress(userId, now);
        LessonProgressSummaryView lessonProgress = learning.getLessonProgressSummary(userId);
        List<DueDeckCountView> rawDueDecks = learning.countDueCardsByDeck(userId, now);
        PracticeSummaryView practiceSummary =
                results.getPracticeSummary(userId, weaknessSince, timezone);
        Optional<LearningGoalView> goal = identity.findLearningGoal(userId);
        NotificationSummary notificationSummary = safeNotificationSummary(userId);

        List<VisibleTopicView> visibleTopics = grammar.listVisibleTopics();
        List<VisibleLessonView> visibleLessons = grammar.listVisibleLessons();

        Set<LocalDate> activityDays =
                new HashSet<>(learning.findActivityLocalDays(userId, timezone));
        activityDays.addAll(practiceSummary.activityLocalDays());
        activityDays.removeIf(day -> day == null || day.isAfter(todayLocal));
        boolean activeToday = activityDays.contains(todayLocal);
        int streakDays = calculateStreak(activityDays, todayLocal);

        List<DueDeckItem> dueDecks = resolveDueDecks(rawDueDecks);
        Map<String, DashboardCountView> counts =
                practiceSummary.dashboardCounts().stream()
                        .collect(Collectors.toMap(DashboardCountView::scope, Function.identity()));
        WeaknessAnalysisSummary weaknessAnalysis =
                buildWeaknessAnalysis(practiceSummary.topicStatsSince(), visibleTopics, counts);
        var weakPartNumbers =
                java.util.stream.Stream.concat(
                                weaknessAnalysis.toeicListening().weakToeicParts().stream(),
                                weaknessAnalysis.toeicReading().weakToeicParts().stream())
                        .sorted(
                                Comparator.comparingInt(WeakPartItem::accuracyPercent)
                                        .thenComparing(
                                                Comparator.comparingLong(
                                                                WeakPartItem::questionCount)
                                                        .reversed())
                                        .thenComparingInt(WeakPartItem::partNumber))
                        .map(WeakPartItem::partNumber)
                        .toList();
        var practiceTargets = safePracticeTargets(userId, weakPartNumbers);
        List<RecommendationItem> recommendations =
                DashboardRecommendationBuilder.build(
                        vocab,
                        dueDecks,
                        weaknessAnalysis.weakTopics(),
                        visibleLessons,
                        lessonProgress,
                        properties.recommendations().grammarDeepLinksEnabled(),
                        practiceTargets,
                        safeMistakeRetry(userId));

        Integer plannedDailyMinutes = goal.map(LearningGoalView::dailyMinutes).orElse(null);
        long todayStudySeconds = learning.getDailyStudySeconds(userId, todayLocal);
        int todayActualMinutes = (int) Math.floorDiv(todayStudySeconds, 60L);
        PracticeStatisticsSummary practiceStatistics =
                buildPracticeStatistics(
                        lessonProgress, visibleLessons.size(), practiceSummary, counts);
        StudyPlanSummary studyPlan =
                buildStudyPlan(
                        goal,
                        plannedDailyMinutes,
                        todayActualMinutes,
                        streakDays,
                        activeToday,
                        goalProgress(
                                goal, todayLocal, activityDays.size(), practiceStatistics, counts));

        return new DashboardResponse(
                new OverviewSummary(
                        todayLocal, timezone, streakDays, activeToday, activityDays.size()),
                new VocabularyProgressSummary(
                        vocab.studiedSenses(),
                        vocab.masteredSenses(),
                        vocab.dueNow(),
                        vocab.savedSenses(),
                        vocab.totalReviews(),
                        vocab.reviewsLast7Days()),
                new TodayReviewSummary(vocab.dueNow(), vocab.savedSenses(), dueDecks),
                new LearningGoalSummary(
                        goal.isPresent(),
                        goal.map(LearningGoalView::targetScore).orElse(null),
                        plannedDailyMinutes,
                        goal.map(LearningGoalView::targetDate).orElse(null),
                        goal.map(LearningGoalView::updatedAt).orElse(null),
                        streakDays,
                        activeToday,
                        todayActualMinutes,
                        true),
                studyPlan,
                practiceStatistics,
                weaknessAnalysis,
                recommendations,
                notificationSummary);
    }

    private ZoneId resolveZone(UUID userId) {
        String rawTimezone;
        try {
            rawTimezone = notifications.findLearnerTimezone(userId);
        } catch (RuntimeException exception) {
            log.warn(
                    "Falling back to default timezone {} after notification lookup error: {}",
                    DEFAULT_TIMEZONE,
                    exception.getClass().getSimpleName());
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        if (rawTimezone == null || rawTimezone.isBlank()) {
            return ZoneId.of(DEFAULT_TIMEZONE);
        }
        return TimeZones.resolveCanonicalZone(rawTimezone)
                .orElseGet(
                        () -> {
                            log.warn(
                                    "Invalid learner timezone encountered on dashboard; falling back to {}",
                                    DEFAULT_TIMEZONE);
                            return ZoneId.of(DEFAULT_TIMEZONE);
                        });
    }

    private PracticeEvents.DashboardPracticeTargets safePracticeTargets(
            UUID userId, List<Integer> parts) {
        try {
            return practice.dashboardPracticeTargets(userId, parts);
        } catch (RuntimeException exception) {
            log.warn(
                    "Practice recommendations unavailable: {}",
                    exception.getClass().getSimpleName());
            return new PracticeEvents.DashboardPracticeTargets(null, false);
        }
    }

    private boolean safeMistakeRetry(UUID userId) {
        try {
            return learning.hasDashboardMistakeRetry(userId);
        } catch (RuntimeException exception) {
            log.warn(
                    "Mistake recommendation unavailable: {}", exception.getClass().getSimpleName());
            return false;
        }
    }

    private NotificationSummary safeNotificationSummary(UUID userId) {
        try {
            return new NotificationSummary(notifications.countUnreadInFeed(userId), true, "READY");
        } catch (RuntimeException exception) {
            log.warn(
                    "Notification unread count unavailable for dashboard: {}",
                    exception.getClass().getSimpleName());
            return new NotificationSummary(0L, false, "UNAVAILABLE");
        }
    }

    private static StudyPlanSummary buildStudyPlan(
            Optional<LearningGoalView> goal,
            Integer plannedDailyMinutes,
            int todayActualMinutes,
            int streakDays,
            boolean activeToday,
            GoalProgress goalProgress) {
        StudyGoalSummary studyGoal =
                new StudyGoalSummary(
                        goal.isPresent(),
                        plannedDailyMinutes,
                        goal.map(LearningGoalView::updatedAt).orElse(null));
        ToeicTargetSummary toeicTarget =
                new ToeicTargetSummary(
                        goal.isPresent(),
                        null,
                        goal.map(LearningGoalView::targetScore).orElse(null),
                        goal.map(LearningGoalView::targetDate).orElse(null),
                        null,
                        null,
                        goal.isPresent() ? "TARGET_ONLY_BASELINE_UNAVAILABLE" : "NOT_CONFIGURED");
        StudyScheduleSummary studySchedule =
                new StudyScheduleSummary(
                        false,
                        STATUS_UNAVAILABLE_PENDING_MIGRATION,
                        List.of("MANUAL", "TOEIC_GOAL_PROPOSED"),
                        null,
                        0);
        Boolean dailyGoalCompleted =
                plannedDailyMinutes == null ? null : todayActualMinutes >= plannedDailyMinutes;
        StudySessionSummary studySession =
                new StudySessionSummary(
                        true,
                        todayActualMinutes > 0 ? "READY" : "NO_DATA",
                        todayActualMinutes,
                        plannedDailyMinutes,
                        dailyGoalCompleted,
                        streakDays,
                        activeToday);
        return new StudyPlanSummary(
                studyGoal, toeicTarget, studySchedule, studySession, goalProgress);
    }

    private static PracticeStatisticsSummary buildPracticeStatistics(
            LessonProgressSummaryView lessonProgress,
            int totalVisibleLessons,
            PracticeSummaryView practiceSummary,
            Map<String, DashboardCountView> counts) {
        String lessonStatus =
                (lessonProgress.completedCount() == 0 && lessonProgress.inProgressCount() == 0)
                        ? "NO_DATA"
                        : "READY";
        String grammarPracticeStatus =
                (practiceSummary.submittedAttemptCount() == 0
                                && practiceSummary.inProgressAttemptCount() == 0)
                        ? "NO_DATA"
                        : "READY";
        List<RecentAttemptItem> recentItems =
                practiceSummary.recentSubmittedAttempts().stream()
                        .map(
                                a ->
                                        new RecentAttemptItem(
                                                a.id(),
                                                a.sourceType(),
                                                a.totalCount(),
                                                a.correctCount(),
                                                a.score(),
                                                a.submittedAt(),
                                                a.category(),
                                                a.partNumbers(),
                                                a.accuracyPercent(),
                                                a.effectiveFinishedAt()))
                        .toList();
        return new PracticeStatisticsSummary(
                lessonProgress.completedCount(),
                lessonProgress.inProgressCount(),
                totalVisibleLessons,
                practiceSummary.submittedAttemptCount(),
                practiceSummary.inProgressAttemptCount(),
                practiceSummary.averageScorePercent(),
                true,
                new GrammarLessonProgressSummary(
                        true,
                        lessonStatus,
                        lessonProgress.completedCount(),
                        lessonProgress.inProgressCount(),
                        totalVisibleLessons),
                new GrammarPracticeProgressSummary(
                        true,
                        grammarPracticeStatus,
                        practiceSummary.submittedAttemptCount(),
                        practiceSummary.inProgressAttemptCount(),
                        practiceSummary.averageScorePercent()),
                skill(counts, "LISTENING", TOEIC_LISTENING_PARTS),
                skill(counts, "READING", TOEIC_READING_PARTS),
                recentItems.stream().limit(5).toList(),
                List.of("VOCABULARY", "GRAMMAR", "TOEIC").stream()
                        .map(
                                category -> {
                                    var count = count(counts, category);
                                    return new CategoryPracticeSummary(
                                            category,
                                            count.attemptCount(),
                                            count.inProgressCount(),
                                            count.questionCount(),
                                            count.correctCount(),
                                            count.wrongCount(),
                                            count.unansweredCount(),
                                            count.accuracyPercent(),
                                            count.questionCount(),
                                            count.questionCount() > 0 || count.inProgressCount() > 0
                                                    ? "READY"
                                                    : "NO_DATA",
                                            recentItems.stream()
                                                    .filter(a -> category.equals(a.category()))
                                                    .toList());
                                })
                        .toList());
    }

    private static GoalProgress goalProgress(
            Optional<LearningGoalView> goal,
            LocalDate today,
            long activityDays,
            PracticeStatisticsSummary practice,
            Map<String, DashboardCountView> counts) {
        var current = count(counts, "CURRENT_PERIOD");
        var previous = count(counts, "PREVIOUS_PERIOD");
        Integer cur = current.accuracyPercent(), prev = previous.accuracyPercent();
        Long days =
                goal.map(LearningGoalView::targetDate)
                        .map(
                                date ->
                                        Math.max(
                                                0,
                                                java.time.temporal.ChronoUnit.DAYS.between(
                                                        today, date)))
                        .orElse(null);
        return new GoalProgress(
                activityDays,
                days,
                practice.categories().stream()
                        .mapToLong(CategoryPracticeSummary::submittedAttempts)
                        .sum(),
                practice.toeicListening().accuracyPercent(),
                practice.toeicReading().accuracyPercent(),
                new PracticeTrend(
                        WEAKNESS_PERIOD_DAYS,
                        current.questionCount(),
                        previous.questionCount(),
                        cur,
                        prev,
                        cur == null || prev == null ? null : cur - prev));
    }

    private static DashboardCountView count(Map<String, DashboardCountView> counts, String scope) {
        return counts.getOrDefault(scope, new DashboardCountView(scope, 0, 0, 0, 0, 0, 0, null));
    }

    private static ToeicSkillProgressSummary skill(
            Map<String, DashboardCountView> counts, String scope, List<Integer> parts) {
        var count = count(counts, scope);
        long size = count.questionCount();
        String status =
                size == 0 ? "NO_DATA" : size < WEAKNESS_MIN_SAMPLE ? "INSUFFICIENT_DATA" : "READY";
        return new ToeicSkillProgressSummary(
                true,
                status,
                parts,
                count.attemptCount(),
                count.accuracyPercent(),
                size,
                count.correctCount(),
                count.wrongCount(),
                count.unansweredCount(),
                count.accuracyPercent(),
                size,
                size > 0 && size < WEAKNESS_MIN_SAMPLE);
    }

    private static ToeicWeaknessScopeSummary weakParts(
            Map<String, DashboardCountView> counts, List<Integer> parts) {
        var evaluated = parts.stream().map(part -> count(counts, "PART_" + part)).toList();
        var weak =
                parts.stream()
                        .filter(
                                part -> {
                                    var stat = count(counts, "PART_" + part);
                                    return stat.questionCount() >= WEAKNESS_MIN_SAMPLE
                                            && stat.correctCount() * 100
                                                    < stat.questionCount()
                                                            * WEAKNESS_THRESHOLD_PERCENT;
                                })
                        .map(
                                part -> {
                                    var stat = count(counts, "PART_" + part);
                                    return new WeakPartItem(
                                            part,
                                            stat.questionCount(),
                                            stat.correctCount(),
                                            stat.accuracyPercent(),
                                            WEAKNESS_PERIOD_DAYS);
                                })
                        .sorted(
                                Comparator.comparingInt(WeakPartItem::accuracyPercent)
                                        .thenComparing(
                                                Comparator.comparingLong(
                                                                WeakPartItem::questionCount)
                                                        .reversed())
                                        .thenComparingInt(WeakPartItem::partNumber))
                        .toList();
        String status =
                !weak.isEmpty()
                        ? "READY"
                        : evaluated.stream()
                                        .anyMatch(
                                                stat -> stat.questionCount() >= WEAKNESS_MIN_SAMPLE)
                                ? "NO_WEAKNESS_DETECTED"
                                : evaluated.stream().anyMatch(stat -> stat.questionCount() > 0)
                                        ? "INSUFFICIENT_DATA"
                                        : "NO_DATA";
        return new ToeicWeaknessScopeSummary(true, status, parts, List.of(), weak);
    }

    private List<DueDeckItem> resolveDueDecks(List<DueDeckCountView> rawDueDecks) {
        if (rawDueDecks.isEmpty()) {
            return List.of();
        }
        Set<UUID> deckIds =
                rawDueDecks.stream().map(DueDeckCountView::deckId).collect(Collectors.toSet());
        Map<UUID, DeckSummaryView> deckMap =
                vocabulary.findActiveDecksByIds(deckIds).stream()
                        .collect(Collectors.toMap(DeckSummaryView::id, Function.identity()));
        return rawDueDecks.stream()
                .filter(d -> deckMap.containsKey(d.deckId()))
                .limit(MAX_DUE_DECKS)
                .map(
                        d -> {
                            DeckSummaryView meta = deckMap.get(d.deckId());
                            return new DueDeckItem(
                                    meta.id(), meta.title(), meta.level(), d.dueCount());
                        })
                .toList();
    }

    private static WeaknessAnalysisSummary buildWeaknessAnalysis(
            List<TopicAccuracyView> stats,
            List<VisibleTopicView> visibleTopics,
            Map<String, DashboardCountView> counts) {
        Map<UUID, VisibleTopicView> topicById =
                visibleTopics.stream()
                        .collect(Collectors.toMap(VisibleTopicView::id, Function.identity()));

        long totalQuestions = 0;
        long evaluatedTopics = 0;
        long eligibleTopics = 0;
        List<WeakTopicItem> weakTopics = new java.util.ArrayList<>();

        for (TopicAccuracyView stat : stats) {
            VisibleTopicView topic = topicById.get(stat.topicId());
            if (topic == null) {
                continue;
            }
            if (stat.questionCount() > 0) {
                evaluatedTopics++;
            }
            totalQuestions += stat.questionCount();
            if (stat.questionCount() >= WEAKNESS_MIN_SAMPLE) {
                eligibleTopics++;
                if (stat.accuracyPercent() != null
                        && stat.accuracyPercent() < WEAKNESS_THRESHOLD_PERCENT) {
                    weakTopics.add(
                            new WeakTopicItem(
                                    topic.id(),
                                    topic.name(),
                                    topic.slug(),
                                    stat.attemptCount(),
                                    stat.questionCount(),
                                    stat.correctCount(),
                                    stat.accuracyPercent(),
                                    WEAKNESS_PERIOD_DAYS));
                }
            }
        }

        weakTopics.sort(
                Comparator.comparingInt(WeakTopicItem::accuracyPercent)
                        .thenComparing(
                                Comparator.comparingLong(WeakTopicItem::questionCount).reversed())
                        .thenComparing(WeakTopicItem::topicId));
        if (weakTopics.size() > MAX_WEAK_TOPICS) {
            weakTopics = List.copyOf(weakTopics.subList(0, MAX_WEAK_TOPICS));
        } else {
            weakTopics = List.copyOf(weakTopics);
        }

        String status;
        if (!weakTopics.isEmpty()) {
            status = "READY";
        } else if (eligibleTopics > 0) {
            status = "NO_WEAKNESS_DETECTED";
        } else if (totalQuestions > 0) {
            status = "INSUFFICIENT_DATA";
        } else {
            status = "NO_DATA";
        }

        return new WeaknessAnalysisSummary(
                status,
                WEAKNESS_PERIOD_DAYS,
                WEAKNESS_MIN_SAMPLE,
                WEAKNESS_THRESHOLD_PERCENT,
                totalQuestions,
                true,
                new GrammarWeaknessScopeSummary(
                        true, status, evaluatedTopics, eligibleTopics, totalQuestions),
                weakParts(counts, TOEIC_LISTENING_PARTS),
                weakParts(counts, TOEIC_READING_PARTS),
                weakTopics);
    }

    /**
     * Counts consecutive local activity days ending today (or yesterday when today has no activity
     * yet so an ongoing streak is preserved until the end of the local day).
     */
    static int calculateStreak(Set<LocalDate> activityDays, LocalDate todayLocal) {
        if (activityDays.isEmpty()) {
            return 0;
        }
        LocalDate cursor = activityDays.contains(todayLocal) ? todayLocal : todayLocal.minusDays(1);
        if (!activityDays.contains(cursor)) {
            return 0;
        }
        int streak = 0;
        while (activityDays.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }
}
