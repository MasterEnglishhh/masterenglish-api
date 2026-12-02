package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSubmitResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSummaryResponse;
import com.masterenglish.api.modules.results.dto.response.SaveAnswerResponse;
import java.net.URI;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface AttemptService {

    StartResult start(UUID userId, String idempotencyKey, StartAttemptRequest request);

    PageResponse<AttemptSummaryResponse> listAttempts(
            UUID userId, String status, String sourceType, String category, Pageable pageable);

    PageResponse<AttemptSummaryResponse> listAttempts(
            UUID userId,
            com.masterenglish.api.modules.results.dto.request.AttemptHistoryQuery query,
            Pageable pageable);

    boolean existsOwnedAttempt(UUID userId, UUID attemptId);

    ActiveAttemptResponse get(UUID userId, UUID attemptId);

    SaveAnswerResponse saveAnswer(
            UUID userId,
            UUID attemptId,
            UUID snapshotId,
            String idempotencyKey,
            SaveAnswerRequest request);

    AttemptSubmitResponse submit(UUID userId, UUID attemptId);

    AttemptResultResponse results(UUID userId, UUID attemptId);

    URI mediaLocation(UUID userId, UUID attemptId, UUID mediaAssetId);
}
