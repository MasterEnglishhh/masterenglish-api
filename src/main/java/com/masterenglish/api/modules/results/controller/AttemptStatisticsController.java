package com.masterenglish.api.modules.results.controller;

import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/attempts/statistics")
@PreAuthorize("hasRole('LEARNER')")
public class AttemptStatisticsController {

    private final com.masterenglish.api.modules.results.service.ResultsReportService reports;

    public AttemptStatisticsController(
            com.masterenglish.api.modules.results.service.ResultsReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/topics")
    public List<TopicStatisticsResponse> topics(
            @CurrentUser AuthenticatedUser currentUser,
            @org.springframework.web.bind.annotation.ModelAttribute
                    com.masterenglish.api.modules.results.dto.request.ResultsReportQuery query,
            @RequestParam(required = false) String view) {
        return reports.topics(currentUser.getId(), query, view);
    }

    @GetMapping("/overview")
    public com.masterenglish.api.modules.results.dto.response.StatisticsOverviewResponse overview(
            @CurrentUser AuthenticatedUser currentUser,
            @org.springframework.web.bind.annotation.ModelAttribute
                    com.masterenglish.api.modules.results.dto.request.ResultsReportQuery query) {
        return reports.overview(currentUser.getId(), query);
    }

    @GetMapping("/parts")
    public com.masterenglish.api.modules.results.dto.response.PartStatisticsResponse parts(
            @CurrentUser AuthenticatedUser currentUser,
            @org.springframework.web.bind.annotation.ModelAttribute
                    com.masterenglish.api.modules.results.dto.request.ResultsReportQuery query) {
        return reports.parts(currentUser.getId(), query);
    }

    @GetMapping("/trends")
    public com.masterenglish.api.modules.results.dto.response.StatisticsTrendsResponse trends(
            @CurrentUser AuthenticatedUser currentUser,
            @org.springframework.web.bind.annotation.ModelAttribute
                    com.masterenglish.api.modules.results.dto.request.ResultsReportQuery query,
            @RequestParam(required = false) String granularity) {
        return reports.trends(currentUser.getId(), query, granularity);
    }
}
