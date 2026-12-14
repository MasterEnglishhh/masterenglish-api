package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeAnalytics;
import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeSummary;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryView;
import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AttemptStatisticsService {

    List<TopicStatisticsResponse> topics(UUID userId, String category, String view);

    PracticeSummaryView getPracticeSummary(UUID userId, Instant weaknessSince, String timezone);

    AdminPracticeAnalytics getAdminPracticeAnalytics(int days);

    AdminPracticeSummary getAdminPracticeSummary();
}
