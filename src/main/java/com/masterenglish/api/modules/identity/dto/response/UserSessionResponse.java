package com.masterenglish.api.modules.identity.dto.response;

import java.time.Instant;
import java.util.UUID;

public record UserSessionResponse(
        UUID sessionId,
        String ipAddress,
        String userAgent,
        Instant createdAt,
        Instant lastActiveAt,
        Instant expiresAt,
        boolean current) {}
