package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import java.util.List;
import java.util.UUID;

public interface AttemptStatisticsService {

    List<TopicStatisticsResponse> topics(UUID userId, String category, String view);
}
