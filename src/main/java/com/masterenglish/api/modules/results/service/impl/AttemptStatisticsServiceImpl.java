package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeAnalytics;
import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeSummary;
import com.masterenglish.api.common.events.ResultsEvents.AttemptSummaryView;
import com.masterenglish.api.common.events.ResultsEvents.CategoryAttemptStats;
import com.masterenglish.api.common.events.ResultsEvents.DailyAttemptStats;
import com.masterenglish.api.common.events.ResultsEvents.DashboardCountView;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryView;
import com.masterenglish.api.common.events.ResultsEvents.TopicAccuracyView;
import com.masterenglish.api.common.time.TimeZones;
import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.ResultsReportRepository;
import com.masterenglish.api.modules.results.service.AttemptStatisticsService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AttemptStatisticsServiceImpl implements AttemptStatisticsService {

    private static final String SUPPORTED_CATEGORY = "GRAMMAR";
    private static final String SUPPORTED_VIEW = "allocation";
    private static final String STATUS_SUBMITTED = "SUBMITTED";
    private static final String STATUS_IN_PROGRESS = "IN_PROGRESS";

    private final AttemptRepository attempts;
    private final ResultsReportRepository dashboardReports;
    private final com.masterenglish.api.modules.results.service.ResultsReportService reports;

    public AttemptStatisticsServiceImpl(
            AttemptRepository attempts,
            ResultsReportRepository dashboardReports,
            com.masterenglish.api.modules.results.service.ResultsReportService reports) {
        this.attempts = attempts;
        this.dashboardReports = dashboardReports;
        this.reports = reports;
    }

    @Override
    public List<TopicStatisticsResponse> topics(UUID userId, String category, String view) {
        if (!SUPPORTED_CATEGORY.equals(category)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Only GRAMMAR statistics are supported.");
        }
        if (!SUPPORTED_VIEW.equals(view)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Only allocation view is supported.");
        }
        return reports.topics(
                userId,
                new com.masterenglish.api.modules.results.dto.request.ResultsReportQuery(
                        category, null, null, null, null, null, null),
                view);
    }

    @Override
    @Transactional(readOnly = true)
    public PracticeSummaryView getPracticeSummary(
            UUID userId, Instant weaknessSince, String timezone) {
        String validZone = validateTimezone(timezone);
        long submittedCount =
                attempts.countByUserIdAndCategoryAndStatus(
                        userId, SUPPORTED_CATEGORY, STATUS_SUBMITTED);
        long inProgressCount =
                attempts.countByUserIdAndCategoryAndStatus(
                        userId, SUPPORTED_CATEGORY, STATUS_IN_PROGRESS);
        Double avgScore = attempts.averageGrammarScorePercentByUserId(userId);
        Integer avgRounded = avgScore == null ? null : (int) Math.round(avgScore);

        List<AttemptSummaryView> recent =
                dashboardReports.dashboardRecentAttempts(userId).stream()
                        .map(
                                a ->
                                        new AttemptSummaryView(
                                                a.getId(),
                                                a.getSourceType(),
                                                a.getTotalCount(),
                                                a.getCorrectCount(),
                                                a.getScore(),
                                                a.getSubmittedAt(),
                                                a.getCategory(),
                                                a.getParts() == null
                                                        ? List.of()
                                                        : Arrays.stream(a.getParts().split(","))
                                                                .map(Integer::valueOf)
                                                                .toList(),
                                                percent(
                                                        a.getCorrectCount() == null
                                                                ? 0
                                                                : a.getCorrectCount(),
                                                        a.getTotalCount()),
                                                a.getEffectiveFinishedAt()))
                        .toList();
        Instant previousSince = weaknessSince.minus(java.time.Duration.ofDays(30));
        List<DashboardCountView> dashboardCounts =
                dashboardReports.dashboardCounts(userId, weaknessSince, previousSince).stream()
                        .map(
                                row ->
                                        new DashboardCountView(
                                                row.getScope(),
                                                row.getAttemptCount(),
                                                row.getInProgressCount(),
                                                row.getQuestionCount(),
                                                row.getCorrectCount(),
                                                row.getWrongCount(),
                                                row.getUnansweredCount(),
                                                percent(
                                                        row.getCorrectCount(),
                                                        row.getQuestionCount())))
                        .toList();

        List<TopicAccuracyView> topicStats =
                attempts.topicStatisticsSince(userId, weaknessSince).stream()
                        .map(
                                s ->
                                        new TopicAccuracyView(
                                                s.getTopicId(),
                                                s.getAttemptCount(),
                                                s.getQuestionCount(),
                                                s.getCorrectCount(),
                                                s.getQuestionCount() == 0
                                                        ? null
                                                        : AttemptGradingEngine.percent(
                                                                s.getCorrectCount(),
                                                                s.getQuestionCount())))
                        .toList();

        Set<LocalDate> localDays = new LinkedHashSet<>();
        for (String day : attempts.findSubmittedLocalDays(userId, validZone)) {
            if (day != null && !day.isBlank()) {
                localDays.add(LocalDate.parse(day));
            }
        }

        return new PracticeSummaryView(
                submittedCount,
                inProgressCount,
                avgRounded,
                recent,
                topicStats,
                Set.copyOf(localDays),
                dashboardCounts);
    }

    @Override
    @Transactional(readOnly = true)
    public AdminPracticeSummary getAdminPracticeSummary() {
        AttemptRepository.AdminAttemptSummaryRow summary = attempts.findAdminAttemptSummary();
        long totalAttempts = summary != null ? summary.getTotalAttempts() : 0L;
        long submittedAttempts = summary != null ? summary.getSubmittedAttempts() : 0L;
        long inProgressAttempts = summary != null ? summary.getInProgressAttempts() : 0L;
        long abandonedAttempts = summary != null ? summary.getAbandonedAttempts() : 0L;
        Integer averageAccuracyPercent =
                summary == null
                        ? null
                        : percent(summary.getTotalCorrect(), summary.getTotalQuestions());
        return new AdminPracticeSummary(
                totalAttempts,
                submittedAttempts,
                inProgressAttempts,
                abandonedAttempts,
                averageAccuracyPercent);
    }

    @Override
    @Transactional(readOnly = true)
    public AdminPracticeAnalytics getAdminPracticeAnalytics(int days) {
        int clampedDays = Math.max(7, Math.min(days, 90));
        ZoneId vnZone = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate today = LocalDate.now(vnZone);
        LocalDate startDay = today.minusDays(clampedDays - 1L);
        Instant since = startDay.atStartOfDay(vnZone).toInstant();

        AttemptRepository.AdminAttemptSummaryRow summary = attempts.findAdminAttemptSummary();
        long totalAttempts = summary != null ? summary.getTotalAttempts() : 0L;
        long submittedAttempts = summary != null ? summary.getSubmittedAttempts() : 0L;
        long inProgressAttempts = summary != null ? summary.getInProgressAttempts() : 0L;
        long abandonedAttempts = summary != null ? summary.getAbandonedAttempts() : 0L;
        Integer averageAccuracyPercent =
                summary == null
                        ? null
                        : percent(summary.getTotalCorrect(), summary.getTotalQuestions());

        List<CategoryAttemptStats> categoryBreakdown =
                attempts.findAdminAttemptsByCategory().stream()
                        .map(
                                row ->
                                        new CategoryAttemptStats(
                                                row.getCategory(),
                                                row.getSubmittedCount(),
                                                percent(
                                                        row.getTotalCorrect(),
                                                        row.getTotalQuestions())))
                        .toList();

        Map<String, AttemptRepository.AdminDailyAttemptRow> byDay = new HashMap<>();
        for (AttemptRepository.AdminDailyAttemptRow row :
                attempts.findAdminDailySubmittedAttempts(since)) {
            if (row.getDayKey() != null) {
                byDay.put(row.getDayKey(), row);
            }
        }

        List<DailyAttemptStats> dailyAttempts = new ArrayList<>(clampedDays);
        for (int i = 0; i < clampedDays; i++) {
            String dateKey = startDay.plusDays(i).toString();
            AttemptRepository.AdminDailyAttemptRow row = byDay.get(dateKey);
            if (row == null) {
                dailyAttempts.add(new DailyAttemptStats(dateKey, 0L, null));
            } else {
                dailyAttempts.add(
                        new DailyAttemptStats(
                                dateKey,
                                row.getSubmittedCount(),
                                percent(row.getTotalCorrect(), row.getTotalQuestions())));
            }
        }

        return new AdminPracticeAnalytics(
                totalAttempts,
                submittedAttempts,
                inProgressAttempts,
                abandonedAttempts,
                averageAccuracyPercent,
                categoryBreakdown,
                dailyAttempts);
    }

    private static Integer percent(long correct, long total) {
        return total == 0 ? null : AttemptGradingEngine.percent(correct, total);
    }

    private static String validateTimezone(String timezone) {
        return TimeZones.resolveCanonical(timezone)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.VALIDATION_ERROR,
                                        "Timezone must be a valid IANA time zone."));
    }
}
