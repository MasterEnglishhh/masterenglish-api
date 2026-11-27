package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSubmitResponse;
import com.masterenglish.api.modules.results.dto.response.SaveAnswerResponse;
import java.net.URI;
import java.util.UUID;

public interface AttemptService {

    StartResult start(UUID userId, String idempotencyKey, StartAttemptRequest request);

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
