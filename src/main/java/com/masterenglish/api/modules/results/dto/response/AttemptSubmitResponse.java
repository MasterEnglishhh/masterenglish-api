package com.masterenglish.api.modules.results.dto.response;

import java.util.UUID;

public record AttemptSubmitResponse(
        UUID attemptId, String status, ResultSummaryResponse result, String resultsUrl) {}
