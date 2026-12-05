package com.masterenglish.api.modules.vocabulary.service;

import com.masterenglish.api.modules.vocabulary.dto.request.CompleteTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.request.StartTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingCompleteResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingStartResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingSummaryResponse;
import java.util.UUID;

public interface TypingSessionService {

    TypingStartResponse startSession(UUID userId, StartTypingSessionRequest request);

    TypingCompleteResponse completeSession(
            UUID userId, UUID sessionId, CompleteTypingSessionRequest request);

    TypingSummaryResponse getSummary(UUID userId);
}
