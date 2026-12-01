package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistory;
import java.util.List;
import java.util.UUID;

public interface GradedQuestionHistoryService {
    List<GradedQuestionHistory> find(UUID userId, List<UUID> questionIds);
}
