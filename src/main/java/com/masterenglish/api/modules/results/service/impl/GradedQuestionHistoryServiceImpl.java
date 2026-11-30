package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistory;
import com.masterenglish.api.modules.results.repository.GradedQuestionHistoryRepository;
import com.masterenglish.api.modules.results.service.GradedQuestionHistoryService;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GradedQuestionHistoryServiceImpl implements GradedQuestionHistoryService {
    private final GradedQuestionHistoryRepository repository;

    public GradedQuestionHistoryServiceImpl(GradedQuestionHistoryRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GradedQuestionHistory> find(UUID userId, List<UUID> ids) {
        if (ids.size() > 200 || ids.stream().anyMatch(java.util.Objects::isNull))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid question selection.");
        if (ids.isEmpty()) return List.of();
        return repository.findHistory(userId, ids.stream().distinct().toList()).stream()
                .map(
                        r ->
                                new GradedQuestionHistory(
                                        r.getQuestionId(),
                                        r.getAttemptId(),
                                        r.getSnapshotId(),
                                        r.getFinishedAt(),
                                        r.getCategory(),
                                        r.getPartNumber(),
                                        Arrays.asList(r.getTopicIds()),
                                        r.getDisplayNumber(),
                                        r.getPrompt(),
                                        r.getCorrect(),
                                        r.getUnanswered()))
                .toList();
    }
}
