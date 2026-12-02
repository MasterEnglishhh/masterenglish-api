package com.masterenglish.api.modules.practice.service;

import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetAvailabilityResponse;
import java.util.UUID;

public interface QuestionSelectionService {
    java.util.Map<
                    java.util.UUID,
                    com.masterenglish.api.common.events.PracticeEvents.MistakeAvailability>
            assessMistakeSources(
                    java.util.List<
                                    com.masterenglish.api.common.events.PracticeEvents
                                            .MistakeQuestionRef>
                            questions);

    com.masterenglish.api.common.events.PracticeEvents.MistakeSealResult prepareMistakeSeal(
            java.util.UUID requestId, String category, java.util.List<java.util.UUID> questionIds);

    SealSource prepareSeal(UUID requestId, SealRequest request);

    PracticeSetAvailabilityResponse getAvailability(UUID userId, UUID practiceSetId);
}
