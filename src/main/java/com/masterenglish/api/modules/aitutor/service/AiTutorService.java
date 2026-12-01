package com.masterenglish.api.modules.aitutor.service;

import com.masterenglish.api.modules.aitutor.dto.request.*;
import com.masterenglish.api.modules.aitutor.dto.response.*;
import java.util.UUID;

public interface AiTutorService {
    TutorStatusResponse status(UUID user);

    TutorResultResponse explain(UUID user, UUID key, ExplainQuestionRequest request);

    TutorResultResponse read(UUID user, UUID id);

    void feedback(UUID user, TutorFeedbackRequest request);
}
