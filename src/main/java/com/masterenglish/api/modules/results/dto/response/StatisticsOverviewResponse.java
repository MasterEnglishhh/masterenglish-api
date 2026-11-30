package com.masterenglish.api.modules.results.dto.response;

public record StatisticsOverviewResponse(
        StatisticsPeriodResponse period,
        StatisticsFiltersResponse filters,
        String view,
        StatisticsCountsResponse totals,
        StatisticsCountsResponse listening,
        StatisticsCountsResponse reading) {}
