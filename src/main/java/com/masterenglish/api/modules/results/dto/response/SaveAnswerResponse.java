package com.masterenglish.api.modules.results.dto.response;

import java.time.Instant;
import java.util.UUID;

public record SaveAnswerResponse(
        UUID snapshotId, UUID selectedOptionId, int version, Instant answeredAt) {}
