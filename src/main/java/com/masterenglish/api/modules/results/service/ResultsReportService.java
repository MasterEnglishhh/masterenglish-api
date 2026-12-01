package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.modules.results.dto.request.ResultsReportQuery;
import com.masterenglish.api.modules.results.dto.response.*;
import java.util.List;
import java.util.UUID;

public interface ResultsReportService {
    StatisticsOverviewResponse overview(UUID userId, ResultsReportQuery query);

    PartStatisticsResponse parts(UUID userId, ResultsReportQuery query);

    List<TopicStatisticsResponse> topics(UUID userId, ResultsReportQuery query, String view);

    StatisticsTrendsResponse trends(UUID userId, ResultsReportQuery query, String granularity);
}
