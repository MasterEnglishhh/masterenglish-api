package com.masterenglish.api.modules.practice.service;

import com.masterenglish.api.modules.practice.dto.response.ExerciseSummaryResponse;
import java.util.UUID;

/** Read-only exercise count queries owned by the practice module. */
public interface PracticeService {

    ExerciseSummaryResponse exercises(UUID topicId);
}
