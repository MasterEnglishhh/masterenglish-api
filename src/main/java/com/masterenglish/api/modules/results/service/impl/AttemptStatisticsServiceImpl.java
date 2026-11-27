package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.modules.results.dto.response.TopicStatisticsResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.service.AttemptStatisticsService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AttemptStatisticsServiceImpl implements AttemptStatisticsService {

    private static final String SUPPORTED_CATEGORY = "GRAMMAR";
    private static final String SUPPORTED_VIEW = "allocation";

    private final AttemptRepository attempts;

    public AttemptStatisticsServiceImpl(AttemptRepository attempts) {
        this.attempts = attempts;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TopicStatisticsResponse> topics(UUID userId, String category, String view) {
        if (!SUPPORTED_CATEGORY.equals(category)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Only GRAMMAR statistics are supported.");
        }
        if (!SUPPORTED_VIEW.equals(view)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Only allocation view is supported.");
        }
        return attempts.topicStatistics(userId).stream()
                .map(
                        row ->
                                new TopicStatisticsResponse(
                                        row.getTopicId(),
                                        row.getAttemptCount(),
                                        row.getQuestionCount(),
                                        row.getCorrectCount(),
                                        row.getQuestionCount() == 0
                                                ? null
                                                : AttemptGradingEngine.percent(
                                                        row.getCorrectCount(),
                                                        row.getQuestionCount()),
                                        SUPPORTED_VIEW))
                .toList();
    }
}
