package com.masterenglish.api.modules.results.controller;

import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import com.masterenglish.api.modules.results.service.AttemptStatisticsService;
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

    private final AttemptStatisticsService statistics;

    public AttemptStatisticsController(AttemptStatisticsService statistics) {
        this.statistics = statistics;
    }

    @GetMapping("/topics")
    public List<TopicStatisticsResponse> topics(
            @CurrentUser AuthenticatedUser currentUser,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String view) {
        return statistics.topics(currentUser.getId(), category, view);
    }
}
