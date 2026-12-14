package com.masterenglish.api.modules.admin.service.impl;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.AuditEntry;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.modules.admin.dto.response.AdminKpiDto;
import com.masterenglish.api.modules.admin.dto.response.AdminOverviewAnalyticsDto;
import com.masterenglish.api.modules.admin.dto.response.RecentActivityDto;
import com.masterenglish.api.modules.admin.dto.response.StorageQuotaDto;
import com.masterenglish.api.modules.admin.service.AdminOverviewService;
import com.masterenglish.api.modules.admin.service.AdminSystemService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminOverviewServiceImpl implements AdminOverviewService {

    private static final String ANALYTICS_TIMEZONE = "Asia/Ho_Chi_Minh";

    private final IdentityEvents identity;
    private final ContentEvents content;
    private final AdminSystemService systemService;
    private final ResultsEvents results;

    public AdminOverviewServiceImpl(
            IdentityEvents identity,
            ContentEvents content,
            AdminSystemService systemService,
            ResultsEvents results) {
        this.identity = Objects.requireNonNull(identity, "identity must not be null");
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.systemService =
                Objects.requireNonNull(systemService, "systemService must not be null");
        this.results = Objects.requireNonNull(results, "results must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdminKpiDto> getKpis() {
        long totalUsers = identity.countTotalUsers();
        long activeUsers = identity.countActiveUsers();

        long totalContent = content.countTotalContentItems();
        long pendingReview = content.countPendingReviewRevisions();

        StorageQuotaDto storage = systemService.getStorageQuota();
        ResultsEvents.AdminPracticeSummary practice = results.getAdminPracticeSummary();
        String practiceSubValue =
                practice.averageAccuracyPercent() != null
                        ? "Độ chính xác TB " + practice.averageAccuracyPercent() + "%"
                        : practice.inProgressAttempts() + " đang làm";

        return List.of(
                new AdminKpiDto(
                        "total-users",
                        "Người dùng đăng ký",
                        String.format("%,d", totalUsers),
                        String.format("%,d hoạt động", activeUsers),
                        null,
                        null,
                        "neutral",
                        "users"),
                new AdminKpiDto(
                        "content-bank",
                        "Ngân hàng nội dung",
                        String.format("%,d", totalContent),
                        String.format("%d chờ duyệt", pendingReview),
                        null,
                        null,
                        "neutral",
                        "book-open"),
                new AdminKpiDto(
                        "practice-attempts",
                        "Lượt luyện tập",
                        String.format("%,d", practice.submittedAttempts()),
                        practiceSubValue,
                        null,
                        null,
                        "neutral",
                        "sparkles"),
                new AdminKpiDto(
                        "storage-r2",
                        "Dung lượng Cloudflare R2",
                        storage.usedFormatted(),
                        "/ " + storage.limitFormatted() + " định mức",
                        storage.percentUsed(),
                        storage.percentUsed() + "% tổng bộ nhớ",
                        "neutral",
                        "database"));
    }

    @Override
    @Transactional(readOnly = true)
    public AdminOverviewAnalyticsDto getAnalytics(int days) {
        int clampedDays = Math.max(7, Math.min(days, 90));
        IdentityEvents.UserAnalytics userStats = identity.getUserAnalytics(clampedDays);
        ContentEvents.ContentAnalytics contentStats = content.getContentAnalytics();
        ResultsEvents.AdminPracticeAnalytics practiceStats =
                results.getAdminPracticeAnalytics(clampedDays);

        return new AdminOverviewAnalyticsDto(
                clampedDays,
                ANALYTICS_TIMEZONE,
                new AdminOverviewAnalyticsDto.UserAnalyticsSection(
                        userStats.newUsersInPeriod(),
                        userStats.statusBreakdown().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        item.key(), item.count()))
                                .toList(),
                        userStats.roleBreakdown().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        item.key(), item.count()))
                                .toList(),
                        userStats.dailyRegistrations().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.DailyCountDto(
                                                        item.date(), item.count()))
                                .toList()),
                new AdminOverviewAnalyticsDto.ContentAnalyticsSection(
                        contentStats.totalActiveItems(),
                        contentStats.publishedItems(),
                        contentStats.inReviewItems(),
                        contentStats.draftItems(),
                        contentStats.archivedItems(),
                        contentStats.typeBreakdown().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        item.key(), item.count()))
                                .toList(),
                        contentStats.statusBreakdown().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.LabelCountDto(
                                                        item.key(), item.count()))
                                .toList()),
                new AdminOverviewAnalyticsDto.PracticeAnalyticsSection(
                        practiceStats.totalAttempts(),
                        practiceStats.submittedAttempts(),
                        practiceStats.inProgressAttempts(),
                        practiceStats.abandonedAttempts(),
                        practiceStats.averageAccuracyPercent(),
                        practiceStats.categoryBreakdown().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.CategoryStatsDto(
                                                        item.category(),
                                                        item.submittedCount(),
                                                        item.accuracyPercent()))
                                .toList(),
                        practiceStats.dailyAttempts().stream()
                                .map(
                                        item ->
                                                new AdminOverviewAnalyticsDto.DailyAttemptDto(
                                                        item.date(),
                                                        item.submittedCount(),
                                                        item.accuracyPercent()))
                                .toList()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecentActivityDto> getRecentActivities(int limit) {
        return getRecentActivities(limit, true);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RecentActivityDto> getRecentActivities(int limit, boolean isSystemAdmin) {
        List<AuditEntry> logs = content.getRecentActivities(limit, !isSystemAdmin);
        List<RecentActivityDto> dtos = new ArrayList<>();
        for (AuditEntry log : logs) {
            String target = log.entityType() != null ? log.entityType() : "Hệ thống";
            String module = "SYSTEM";
            if ("USER".equals(log.entityType())) module = "IDENTITY";
            else if ("WORD".equals(log.entityType())
                    || "DECK".equals(log.entityType())
                    || "CONTENT_REVISION".equals(log.entityType())) module = "CONTENT";

            dtos.add(
                    new RecentActivityDto(
                            log.id().toString(),
                            log.actorEmail(),
                            log.actorName(),
                            log.action(),
                            target,
                            module,
                            log.timestamp(),
                            "SUCCESS"));
        }
        return dtos;
    }
}
