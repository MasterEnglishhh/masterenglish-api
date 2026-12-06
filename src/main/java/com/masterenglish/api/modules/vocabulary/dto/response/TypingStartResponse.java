package com.masterenglish.api.modules.vocabulary.dto.response;

import java.time.Instant;
import java.util.UUID;

public record TypingStartResponse(UUID sessionId, Instant startedAt) {}
