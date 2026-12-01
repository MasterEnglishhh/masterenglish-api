package com.masterenglish.api.modules.learning.service;

import com.masterenglish.api.common.events.LearningEvents.OwnedMistakeSource;
import java.util.List;
import java.util.UUID;

public interface MistakeSourceService {
    List<OwnedMistakeSource> find(UUID userId, List<UUID> ids);

    void record(UUID userId, UUID attemptId, List<UUID> ids);
}
