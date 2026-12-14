package com.masterenglish.api.modules.admin.dto.response;

import java.util.List;

public record AdminOverviewAnalyticsDto(
        int periodDays,
        String timezone,
        UserAnalyticsSection users,
        ContentAnalyticsSection content,
        PracticeAnalyticsSection practice) {

    public record LabelCountDto(String key, long count) {}

    public record DailyCountDto(String date, long count) {}

    public record UserAnalyticsSection(
            long newUsersInPeriod,
            List<LabelCountDto> statusBreakdown,
            List<LabelCountDto> roleBreakdown,
            List<DailyCountDto> dailyRegistrations) {}

    public record ContentAnalyticsSection(
            long totalActiveItems,
            long publishedItems,
            long inReviewItems,
            long draftItems,
            long archivedItems,
            List<LabelCountDto> typeBreakdown,
            List<LabelCountDto> statusBreakdown) {}

    public record CategoryStatsDto(String category, long submittedCount, Integer accuracyPercent) {}

    public record DailyAttemptDto(String date, long submittedCount, Integer accuracyPercent) {}

    public record PracticeAnalyticsSection(
            long totalAttempts,
            long submittedAttempts,
            long inProgressAttempts,
            long abandonedAttempts,
            Integer averageAccuracyPercent,
            List<CategoryStatsDto> categoryBreakdown,
            List<DailyAttemptDto> dailyAttempts) {}
}
